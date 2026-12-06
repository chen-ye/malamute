"""Vector MBTiles builder using tippecanoe, tile-join, and optional Protomaps pmtiles extract."""

from __future__ import annotations

import json
import subprocess
from pathlib import Path


def build_vector_mbtiles(
    bbox: tuple[float, float, float, float],
    ski_features: list[dict],
    contours_geojson: dict,
    work_dir: Path,
    out_mbtiles: Path,
    pmtiles_source: str | None = None,
) -> Path:
    work_dir.mkdir(parents=True, exist_ok=True)
    if out_mbtiles.exists():
        out_mbtiles.unlink()

    # Split ski_features by layer_type
    by_layer: dict[str, list[dict]] = {
        "runs": [],
        "lifts": [],
        "pois": [],
        "bowls": [],
        "trees": [],
        "landcover": [],
        "cliffs": [],
    }
    for feat in ski_features:
        lt = feat.get("properties", {}).get("layer_type", "runs")
        by_layer.setdefault(lt, []).append(feat)

    layer_mbtiles: list[Path] = []
    for layer_name, feats in by_layer.items():
        if not feats:
            continue
        gj_path = work_dir / f"{layer_name}.geojson"
        gj_path.write_text(json.dumps({"type": "FeatureCollection", "features": feats}), encoding="utf-8")
        mb_path = work_dir / f"{layer_name}.mbtiles"
        cmd = [
            "tippecanoe",
            "-o",
            str(mb_path),
            "-f",
            "-Z8",
            "-z14",
            "-l",
            layer_name,
        ]
        if layer_name == "trees":
            cmd.extend(["--detect-shared-borders", "--coalesce-densest-as-needed"])
        elif layer_name == "landcover":
            cmd.extend(["--detect-shared-borders", "--no-feature-limit", "--no-tile-size-limit"])
        else:
            cmd.extend(["--no-feature-limit", "--no-tile-size-limit"])
        cmd.append(str(gj_path))
        subprocess.run(
            cmd,
            check=True,
            capture_output=True,
            text=True,
        )
        layer_mbtiles.append(mb_path)

    if contours_geojson.get("features"):
        c_gj = work_dir / "contours.geojson"
        c_gj.write_text(json.dumps(contours_geojson), encoding="utf-8")
        c_mb = work_dir / "contours.mbtiles"
        subprocess.run(
            [
                "tippecanoe",
                "-o",
                str(c_mb),
                "-f",
                "-Z12",
                "-z14",
                "-l",
                "contours",
                "--drop-densest-as-needed",
                str(c_gj),
            ],
            check=True,
            capture_output=True,
            text=True,
        )
        layer_mbtiles.append(c_mb)

    # Optional Protomaps pmtiles extract -> basemap.mbtiles
    if pmtiles_source:
        min_lon, min_lat, max_lon, max_lat = bbox
        pm_out = work_dir / "basemap.pmtiles"
        subprocess.run(
            [
                "pmtiles",
                "extract",
                pmtiles_source,
                str(pm_out),
                f"--bbox={min_lon},{min_lat},{max_lon},{max_lat}",
                "--maxzoom=14",
            ],
            check=True,
            capture_output=True,
            text=True,
        )
        layer_mbtiles.append(pm_out)

    if len(layer_mbtiles) == 1 and layer_mbtiles[0].suffix == ".mbtiles":
        layer_mbtiles[0].replace(out_mbtiles)
    elif len(layer_mbtiles) >= 1:
        subprocess.run(
            ["tile-join", "-o", str(out_mbtiles), "-f", *[str(p) for p in layer_mbtiles]],
            check=True,
            capture_output=True,
            text=True,
        )
    else:
        raise RuntimeError("No vector layers produced for vector.mbtiles")

    return out_mbtiles
