"""AWS Terrarium DEM tile fetching, sampling, MBTiles packaging, and contourpy extraction."""

from __future__ import annotations

from concurrent.futures import ThreadPoolExecutor, as_completed
import io
import math
import sqlite3
import threading
import time
from pathlib import Path

import contourpy
import httpx
import numpy as np
from PIL import Image
from shapely.geometry import LineString
from shapely.ops import unary_union
from shapely.prepared import prep

TERRARIUM_URL = "https://s3.amazonaws.com/elevation-tiles-prod/terrarium/{z}/{x}/{y}.png"


def _haversine_m(lat1: float, lon1: float, lat2: float, lon2: float) -> float:
    r = 6371000.0
    p1, p2 = math.radians(lat1), math.radians(lat2)
    dp = math.radians(lat2 - lat1)
    dl = math.radians(lon2 - lon1)
    a = math.sin(dp / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl / 2) ** 2
    return 2 * r * math.atan2(math.sqrt(a), math.sqrt(max(0.0, 1.0 - a)))


def resample_segment_elevations(
    lat0: float,
    lon0: float,
    ele0: float,
    lat1: float,
    lon1: float,
    ele1: float,
    sampler: "ElevationSampler",
    interval_m: float = 25.0,
) -> list[tuple[float, float]]:
    """Resample a segment at <= interval_m steps, returning [(sub_len_m, sub_ele_delta_m), ...]."""
    seg_len = _haversine_m(lat0, lon0, lat1, lon1)
    if seg_len <= interval_m or seg_len < 1.0:
        return [(max(seg_len, 0.5), ele1 - ele0)]
    n_steps = max(2, int(math.ceil(seg_len / interval_m)))
    sub_len = seg_len / n_steps
    eles = [ele0]
    for k in range(1, n_steps):
        frac = k / n_steps
        lat_k = lat0 + frac * (lat1 - lat0)
        lon_k = lon0 + frac * (lon1 - lon0)
        eles.append(round(sampler.sample(lat_k, lon_k), 2))
    eles.append(ele1)
    return [(sub_len, eles[k + 1] - eles[k]) for k in range(n_steps)]


def deg2num(lat_deg: float, lon_deg: float, zoom: int) -> tuple[int, int]:
    lat_rad = math.radians(lat_deg)
    n = 1 << zoom
    xtile = int((lon_deg + 180.0) / 360.0 * n)
    ytile = int((1.0 - math.asinh(math.tan(lat_rad)) / math.pi) / 2.0 * n)
    return xtile, ytile


def deg2num_frac(lat_deg: float, lon_deg: float, zoom: int) -> tuple[float, float]:
    lat_rad = math.radians(lat_deg)
    n = 1 << zoom
    x = (lon_deg + 180.0) / 360.0 * n
    y = (1.0 - math.asinh(math.tan(lat_rad)) / math.pi) / 2.0 * n
    return x, y


def num2deg(xtile: float, ytile: float, zoom: int) -> tuple[float, float]:
    n = 1 << zoom
    lon_deg = xtile / n * 360.0 - 180.0
    lat_rad = math.atan(math.sinh(math.pi * (1.0 - 2.0 * ytile / n)))
    lat_deg = math.degrees(lat_rad)
    return lat_deg, lon_deg


def tiles_for_bbox(bbox: tuple[float, float, float, float], zoom: int) -> list[tuple[int, int, int]]:
    min_lon, min_lat, max_lon, max_lat = bbox
    x0, y1 = deg2num(min_lat, min_lon, zoom)
    x1, y0 = deg2num(max_lat, max_lon, zoom)
    tiles = []
    for x in range(min(x0, x1), max(x0, x1) + 1):
        for y in range(min(y0, y1), max(y0, y1) + 1):
            tiles.append((zoom, x, y))
    return tiles


def decode_terrarium_array(rgb: np.ndarray) -> np.ndarray:
    r = rgb[:, :, 0].astype(np.float64)
    g = rgb[:, :, 1].astype(np.float64)
    b = rgb[:, :, 2].astype(np.float64)
    return (r * 256.0 + g + b / 256.0) - 32768.0


def encode_terrarium_rgb(ele_m: np.ndarray) -> np.ndarray:
    val = np.clip(ele_m + 32768.0, 0.0, 65535.996)
    r = np.floor(val / 256.0).astype(np.uint8)
    rem = val - r.astype(np.float64) * 256.0
    g = np.floor(rem).astype(np.uint8)
    b = np.clip(np.round((rem - g.astype(np.float64)) * 256.0), 0, 255).astype(np.uint8)
    return np.stack([r, g, b], axis=-1)


def fetch_terrarium_tiles(
    bbox: tuple[float, float, float, float],
    zooms: list[int],
    cache_dir: Path,
    timeout_s: float = 30.0,
    max_workers: int = 8,
) -> list[Path]:
    cache_dir.mkdir(parents=True, exist_ok=True)
    all_paths: list[Path] = []
    missing_tasks: list[tuple[int, int, int, Path]] = []
    seen_tiles: set[tuple[int, int, int]] = set()
    for z in zooms:
        for _, x, y in tiles_for_bbox(bbox, z):
            tile_path = cache_dir / str(z) / str(x) / f"{y}.png"
            all_paths.append(tile_path)
            key = (z, x, y)
            if key in seen_tiles:
                continue
            seen_tiles.add(key)
            if not (tile_path.exists() and tile_path.stat().st_size > 0):
                missing_tasks.append((z, x, y, tile_path))

    if not missing_tasks:
        return all_paths

    for parent in {tile_path.parent for _, _, _, tile_path in missing_tasks}:
        parent.mkdir(parents=True, exist_ok=True)

    total_missing = len(missing_tasks)
    completed = 0
    progress_lock = threading.Lock()

    def _download_one(client: httpx.Client, task: tuple[int, int, int, Path]) -> None:
        nonlocal completed
        z, x, y, tile_path = task
        url = TERRARIUM_URL.format(z=z, x=x, y=y)
        last_err: Exception | None = None
        for attempt in range(3):
            try:
                resp = client.get(url)
                if resp.status_code in (429, 500, 502, 503, 504):
                    last_err = httpx.HTTPStatusError(
                        f"Terrarium tile {url} returned HTTP {resp.status_code}",
                        request=resp.request,
                        response=resp,
                    )
                    if attempt < 2:
                        time.sleep(1.5 * (attempt + 1))
                    continue
                resp.raise_for_status()
                tmp_path = tile_path.with_name(f".{tile_path.name}.{threading.get_ident()}.tmp")
                try:
                    tmp_path.write_bytes(resp.content)
                    tmp_path.replace(tile_path)
                except BaseException:
                    tmp_path.unlink(missing_ok=True)
                    raise
                last_err = None
                break
            except httpx.HTTPStatusError as exc:
                raise exc
            except httpx.HTTPError as exc:
                last_err = exc
                if attempt < 2:
                    time.sleep(1.5 * (attempt + 1))
        if last_err is not None:
            raise last_err
        with progress_lock:
            completed += 1
            if completed == total_missing or completed % 25 == 0:
                print(f"  DEM tiles: {completed}/{total_missing} downloaded", flush=True)

    workers = max(1, min(max_workers, total_missing))
    with httpx.Client(timeout=timeout_s, follow_redirects=True) as client:
        with ThreadPoolExecutor(max_workers=workers) as pool:
            futures = [pool.submit(_download_one, client, task) for task in missing_tasks]
            try:
                for fut in as_completed(futures):
                    fut.result()
            except BaseException:
                for fut in futures:
                    fut.cancel()
                raise

    return all_paths


class ElevationSampler:
    """Samples elevation in meters from cached Terrarium PNG tiles (prefers z14, falls back to z13..z8)."""

    def __init__(self, cache_dir: Path, fallback_ele_fn=None) -> None:
        self.cache_dir = cache_dir
        self.fallback_ele_fn = fallback_ele_fn
        self._tile_cache: dict[tuple[int, int, int], np.ndarray] = {}

    def _load_tile(self, z: int, x: int, y: int) -> np.ndarray | None:
        key = (z, x, y)
        if key in self._tile_cache:
            return self._tile_cache[key]
        path = self.cache_dir / str(z) / str(x) / f"{y}.png"
        if not path.exists():
            return None
        with Image.open(path) as img:
            rgb = np.array(img.convert("RGB"))
        ele = decode_terrarium_array(rgb)
        self._tile_cache[key] = ele
        return ele

    def sample(self, lat: float, lon: float) -> float:
        for z in (14, 13, 12, 11, 10, 9, 8):
            fx, fy = deg2num_frac(lat, lon, z)
            tx, ty = int(math.floor(fx)), int(math.floor(fy))
            ele = self._load_tile(z, tx, ty)
            if ele is None:
                continue
            px = min(max((fx - tx) * 256.0, 0.0), 255.0)
            py = min(max((fy - ty) * 256.0, 0.0), 255.0)
            x0, y0 = int(math.floor(px)), int(math.floor(py))
            x1, y1 = min(x0 + 1, 255), min(y0 + 1, 255)
            dx, dy = px - x0, py - y0
            v00 = ele[y0, x0]
            v10 = ele[y0, x1]
            v01 = ele[y1, x0]
            v11 = ele[y1, x1]
            return float(
                v00 * (1 - dx) * (1 - dy)
                + v10 * dx * (1 - dy)
                + v01 * (1 - dx) * dy
                + v11 * dx * dy
            )
        if self.fallback_ele_fn is not None:
            return float(self.fallback_ele_fn(lat, lon))
        return 2000.0


def build_terrain_dem_mbtiles(
    bbox: tuple[float, float, float, float],
    cache_dir: Path,
    out_mbtiles: Path,
    zooms: tuple[int, ...] = (8, 9, 10, 11, 12, 13),
    fallback_ele_fn=None,
) -> Path:
    """Package z8..z13 Terrarium PNG tiles (tileSize=256) into terrain_dem.mbtiles."""
    if out_mbtiles.exists():
        out_mbtiles.unlink()
    out_mbtiles.parent.mkdir(parents=True, exist_ok=True)

    conn = sqlite3.connect(out_mbtiles)
    try:
        conn.execute("CREATE TABLE metadata (name TEXT, value TEXT)")
        conn.execute(
            "CREATE TABLE tiles (zoom_level INTEGER, tile_column INTEGER, tile_row INTEGER, tile_data BLOB)"
        )
        conn.execute(
            "CREATE UNIQUE INDEX tile_index ON tiles (zoom_level, tile_column, tile_row)"
        )
        min_lon, min_lat, max_lon, max_lat = bbox
        meta = [
            ("name", "terrain_dem"),
            ("format", "png"),
            ("bounds", f"{min_lon},{min_lat},{max_lon},{max_lat}"),
            ("minzoom", str(min(zooms))),
            ("maxzoom", str(max(zooms))),
            ("type", "baselayer"),
            ("encoding", "terrarium"),
            ("tileSize", "256"),
        ]
        conn.executemany("INSERT INTO metadata (name, value) VALUES (?, ?)", meta)

        rows = []
        for z in zooms:
            n = 1 << z
            for _, x, y in tiles_for_bbox(bbox, z):
                tile_path = cache_dir / str(z) / str(x) / f"{y}.png"
                if tile_path.exists():
                    data = tile_path.read_bytes()
                else:
                    # Synthesize 256x256 Terrarium tile from fallback_ele_fn if offline/fixture
                    xs = np.linspace(x, x + 1, 256, endpoint=False) + 0.5 / 256.0
                    ys = np.linspace(y, y + 1, 256, endpoint=False) + 0.5 / 256.0
                    ele_grid = np.zeros((256, 256), dtype=np.float64)
                    for r_idx, yy in enumerate(ys):
                        lat, _ = num2deg(x, yy, z)
                        for c_idx, xx in enumerate(xs):
                            _, lon = num2deg(xx, y, z)
                            ele_grid[r_idx, c_idx] = (
                                fallback_ele_fn(lat, lon) if fallback_ele_fn else 2000.0
                            )
                    rgb = encode_terrarium_rgb(ele_grid)
                    buf = io.BytesIO()
                    Image.fromarray(rgb, mode="RGB").save(buf, format="PNG", optimize=True)
                    data = buf.getvalue()

                tms_y = (n - 1) - y
                rows.append((z, x, tms_y, data))

        conn.executemany(
            "INSERT INTO tiles (zoom_level, tile_column, tile_row, tile_data) VALUES (?, ?, ?, ?)",
            rows,
        )
        conn.commit()
    finally:
        conn.close()
    return out_mbtiles


def _iter_linestrings(geom) -> list[LineString]:
    if geom is None or geom.is_empty:
        return []
    if isinstance(geom, LineString):
        return [geom] if len(geom.coords) >= 2 and geom.length > 0 else []
    out: list[LineString] = []
    if hasattr(geom, "geoms"):
        for g in geom.geoms:
            out.extend(_iter_linestrings(g))
    return out


def extract_contours_geojson(
    bbox: tuple[float, float, float, float],
    sampler: ElevationSampler,
    interval_m: float = 10.0,
    grid_size: int | None = None,
    glacier_polys: list | None = None,
) -> dict:
    """Extract z14-derived elevation contours using contourpy with nth_line & glacier splitting."""
    min_lon, min_lat, max_lon, max_lat = bbox
    if grid_size is None:
        mid_lat = (min_lat + max_lat) / 2.0
        w_m = abs(max_lon - min_lon) * 111320.0 * math.cos(math.radians(mid_lat))
        h_m = abs(max_lat - min_lat) * 110540.0
        nx = max(160, min(480, int(w_m / 20.0)))
        ny = max(160, min(480, int(h_m / 20.0)))
    else:
        nx = ny = grid_size
    lons = np.linspace(min_lon, max_lon, nx)
    lats = np.linspace(min_lat, max_lat, ny)
    z_grid = np.zeros((ny, nx), dtype=np.float64)
    for i, lat in enumerate(lats):
        for j, lon in enumerate(lons):
            z_grid[i, j] = sampler.sample(float(lat), float(lon))

    z_min = math.floor(float(np.min(z_grid)) / interval_m) * interval_m
    z_max = math.ceil(float(np.max(z_grid)) / interval_m) * interval_m
    if z_max <= z_min:
        return {"type": "FeatureCollection", "features": []}

    glacier_union = unary_union(glacier_polys) if glacier_polys else None
    if glacier_union is not None and glacier_union.is_empty:
        glacier_union = None
    glacier_prep = prep(glacier_union) if glacier_union is not None else None

    cg = contourpy.contour_generator(x=lons, y=lats, z=z_grid)
    features = []
    level = z_min
    while level <= z_max:
        lines = cg.lines(level)
        ele_int = int(round(level))
        is_major = ele_int % 50 == 0
        nth_line = 10 if ele_int % 100 == 0 else (5 if ele_int % 50 == 0 else 1)
        for line in lines:
            if len(line) < 2:
                continue
            coords = [[round(float(pt[0]), 6), round(float(pt[1]), 6)] for pt in line]
            if glacier_union is None or glacier_prep is None:
                features.append(
                    {
                        "type": "Feature",
                        "properties": {
                            "ele": ele_int,
                            "is_major": is_major,
                            "nth_line": nth_line,
                            "is_glacier": False,
                        },
                        "geometry": {
                            "type": "LineString",
                            "coordinates": coords,
                        },
                    }
                )
                continue

            ls = LineString(coords)
            if not glacier_prep.intersects(ls):
                features.append(
                    {
                        "type": "Feature",
                        "properties": {
                            "ele": ele_int,
                            "is_major": is_major,
                            "nth_line": nth_line,
                            "is_glacier": False,
                        },
                        "geometry": {
                            "type": "LineString",
                            "coordinates": coords,
                        },
                    }
                )
                continue

            inside_parts = _iter_linestrings(ls.intersection(glacier_union))
            outside_parts = _iter_linestrings(ls.difference(glacier_union))
            for is_glac, parts in ((True, inside_parts), (False, outside_parts)):
                for part in parts:
                    p_coords = [[round(float(pt[0]), 6), round(float(pt[1]), 6)] for pt in part.coords]
                    if len(p_coords) < 2:
                        continue
                    features.append(
                        {
                            "type": "Feature",
                            "properties": {
                                "ele": ele_int,
                                "is_major": is_major,
                                "nth_line": nth_line,
                                "is_glacier": is_glac,
                            },
                            "geometry": {
                                "type": "LineString",
                                "coordinates": p_coords,
                            },
                        }
                    )
        level += interval_m
    return {"type": "FeatureCollection", "features": features}
