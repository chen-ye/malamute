"""Archive & topology validator for .skipack bundles."""

from __future__ import annotations

import hashlib
import json
import math
import sqlite3
import tempfile
import zipfile
from pathlib import Path

import rustworkx as rx
from shapely import wkb
from shapely.geometry import LineString

from .graph_builder import CANONICAL_POI_CATEGORY_SET
from .resorts import RESORTS
from .styles import EXPECTED_LAYER_IDS, build_aerial_style

REQUIRED_FILES = {
    "manifest.json",
    "graph.sqlite",
    "vector.mbtiles",
    "terrain_dem.mbtiles",
    "style_daylight.json",
    "style_flatlight.json",
}


class ValidationError(RuntimeError):
    """Raised when a .skipack fails structural or topological validation."""


def _assert_no_remote_urls(val, style_name: str, path: str) -> None:
    if isinstance(val, str):
        lower = val.strip().lower()
        if "http://" in lower or "https://" in lower:
            raise ValidationError(f"{style_name} contains disallowed remote URL at {path}: {val}")
    elif isinstance(val, dict):
        for k, v in val.items():
            _assert_no_remote_urls(v, style_name, f"{path}.{k}")
    elif isinstance(val, list):
        for idx, item in enumerate(val):
            _assert_no_remote_urls(item, style_name, f"{path}[{idx}]")


def validate_style_doc(style: dict, s_name: str) -> None:
    _assert_no_remote_urls(style.get("sources"), s_name, "sources")
    _assert_no_remote_urls(style.get("glyphs"), s_name, "glyphs")
    _assert_no_remote_urls(style.get("sprite"), s_name, "sprite")

    dem_src = style["sources"]["terrain-dem"]
    if not str(dem_src.get("url", "")).startswith("mbtiles:///"):
        raise ValidationError(f"{s_name} terrain-dem url must start with mbtiles:///")
    if dem_src.get("encoding") != "terrarium" or dem_src.get("tileSize") != 256:
        raise ValidationError(f"{s_name} terrain-dem must use terrarium encoding & tileSize=256")
    dem_min = dem_src.get("minzoom")
    if (
        not isinstance(dem_min, (int, float))
        or isinstance(dem_min, bool)
        or dem_min > 8
        or dem_src.get("maxzoom") != 13
    ):
        raise ValidationError(f"{s_name} terrain-dem must have minzoom<=8, maxzoom=13")
    vec_src = style["sources"]["ski-vector"]
    if not str(vec_src.get("url", "")).startswith("mbtiles:///"):
        raise ValidationError(f"{s_name} ski-vector url must start with mbtiles:///")
    if style.get("glyphs") != "asset://glyphs/{fontstack}/{range}.pbf":
        raise ValidationError(f"{s_name} must declare offline glyphs URL")

    layers_by_id = {lyr["id"]: lyr for lyr in style.get("layers", [])}
    layer_ids = [lyr["id"] for lyr in style.get("layers", [])]
    if layer_ids != EXPECTED_LAYER_IDS:
        raise ValidationError(f"{s_name} layer order mismatch: {layer_ids}")

    required_labels = (
        "contours-labels",
        "bowls-labels",
        "runs-labels",
        "lifts-labels",
        "pois-secondary-labels",
        "peaks-labels",
        "pois-labels",
    )
    for lid in required_labels:
        if lid not in layers_by_id:
            raise ValidationError(f"{s_name} missing symbol layer '{lid}'")
        lyr = layers_by_id[lid]
        if lyr.get("type") != "symbol":
            raise ValidationError(f"{s_name} layer '{lid}' must have type 'symbol'")
        font = lyr.get("layout", {}).get("text-font", [])
        if not isinstance(font, list) or len(font) != 1:
            raise ValidationError(f"{s_name} layer '{lid}' must use single-element text-font")

    if not (layer_ids.index("contours") < layer_ids.index("contours-labels") < layer_ids.index("runs-halo")):
        raise ValidationError(f"{s_name} contours-labels must sit between contours and runs-halo")
    if not (layer_ids.index("runs-lit-glow") < layer_ids.index("runs-halo")):
        raise ValidationError(f"{s_name} runs-lit-glow must sit below runs-halo")
    for micro_id in ("runs-gladed-icons", "runs-moguls-icons", "runs-lit-icons"):
        if not (
            layer_ids.index(micro_id) < layer_ids.index("runs-badges")
            and layer_ids.index(micro_id) < layer_ids.index("runs-labels")
        ):
            raise ValidationError(f"{s_name} {micro_id} must sit below runs-badges and runs-labels")
    for lbl_id in ("bowls-labels", "runs-labels", "lifts-labels"):
        if not (layer_ids.index("pois-utility-icons") < layer_ids.index(lbl_id)):
            raise ValidationError(f"{s_name} pois-utility-icons must sit below {lbl_id}")

    for poi_lid in ("pois-utility-icons", "pois-secondary-labels", "pois-labels"):
        icon_expr = layers_by_id[poi_lid].get("layout", {}).get("icon-image")
        if not (
            isinstance(icon_expr, list)
            and len(icon_expr) >= 4
            and icon_expr[0] == "match"
            and icon_expr[1] == ["get", "category"]
        ):
            raise ValidationError(f"{s_name} {poi_lid} must match icon-image on ['get', 'category']")
    if "text-field" in layers_by_id["pois-utility-icons"].get("layout", {}):
        raise ValidationError(f"{s_name} pois-utility-icons must be icon-only")


def validate_skipack(skipack_path: Path, cliff_geoms: list | None = None) -> dict:
    if not skipack_path.exists():
        raise ValidationError(f"Missing skipack: {skipack_path}")

    size_bytes = skipack_path.stat().st_size
    if size_bytes > 12 * 1024 * 1024:
        raise ValidationError(f"{skipack_path.name} exceeds 12 MB hard cap: {size_bytes} bytes")

    with tempfile.TemporaryDirectory() as tmp:
        tmp_dir = Path(tmp)
        with zipfile.ZipFile(skipack_path, "r") as zf:
            names = set(zf.namelist())
            missing = REQUIRED_FILES - names
            if missing:
                raise ValidationError(f"Missing required archive entries: {sorted(missing)}")
            zf.extractall(tmp_dir)

        manifest = json.loads((tmp_dir / "manifest.json").read_text(encoding="utf-8"))
        resort_id = manifest["resort_id"]
        if resort_id in RESORTS:
            cap = RESORTS[resort_id].max_pack_bytes
            if size_bytes > cap:
                raise ValidationError(
                    f"{resort_id} pack exceeds {cap} bytes cap: {size_bytes} bytes"
                )

        if manifest.get("dem_tile_size") != 256:
            raise ValidationError("manifest.dem_tile_size must be 256")
        if manifest.get("grading_system") not in ("NA", "EU"):
            raise ValidationError(f"Invalid grading_system: {manifest.get('grading_system')}")
        if "viewport_hint" in manifest and manifest["viewport_hint"] is not None:
            vh = manifest["viewport_hint"]
            if not isinstance(vh, dict):
                raise ValidationError("manifest.viewport_hint must be a JSON object")

            def _finite_num(val, label: str) -> float:
                if not isinstance(val, (int, float)) or isinstance(val, bool) or not math.isfinite(float(val)):
                    raise ValidationError(f"manifest.viewport_hint.{label} must be a finite number: {val!r}")
                return float(val)

            c_lat = _finite_num(vh.get("center_lat"), "center_lat")
            c_lon = _finite_num(vh.get("center_lon"), "center_lon")
            _finite_num(vh.get("bearing_deg"), "bearing_deg")
            w_m = _finite_num(vh.get("width_m"), "width_m")
            h_m = _finite_num(vh.get("height_m"), "height_m")
            if not (-90.0 <= c_lat <= 90.0) or not (-180.0 <= c_lon <= 180.0):
                raise ValidationError(f"manifest.viewport_hint center out of range: ({c_lat}, {c_lon})")
            if w_m < 0.0 or h_m < 0.0:
                raise ValidationError(f"manifest.viewport_hint negative extent: width_m={w_m}, height_m={h_m}")
            corners = vh.get("corners")
            if not isinstance(corners, list) or len(corners) != 4:
                raise ValidationError("manifest.viewport_hint.corners must contain 4 [lat, lon] points")
            for idx, pt in enumerate(corners):
                if not isinstance(pt, (list, tuple)) or len(pt) != 2:
                    raise ValidationError(f"manifest.viewport_hint.corners[{idx}] invalid: {pt!r}")
                p_lat = _finite_num(pt[0], f"corners[{idx}][0]")
                p_lon = _finite_num(pt[1], f"corners[{idx}][1]")
                if not (-90.0 <= p_lat <= 90.0) or not (-180.0 <= p_lon <= 180.0):
                    raise ValidationError(f"manifest.viewport_hint.corners[{idx}] out of range: ({p_lat}, {p_lon})")
        h = hashlib.sha256()
        for payload in (
            "graph.sqlite",
            "vector.mbtiles",
            "terrain_dem.mbtiles",
            "style_daylight.json",
            "style_flatlight.json",
        ):
            h.update((tmp_dir / payload).read_bytes())
        expected_pack_hash = h.hexdigest()[:12]
        if manifest.get("pack_hash") != expected_pack_hash:
            raise ValidationError(
                f"manifest.pack_hash mismatch: {manifest.get('pack_hash')} != {expected_pack_hash}"
            )

        # Validate styles (daylight, flatlight, plus aerial style contract)
        for s_name in ("style_daylight.json", "style_flatlight.json"):
            style = json.loads((tmp_dir / s_name).read_text(encoding="utf-8"))
            validate_style_doc(style, s_name)
        aerial_path = tmp_dir / "style_aerial.json"
        if aerial_path.exists():
            validate_style_doc(json.loads(aerial_path.read_text(encoding="utf-8")), "style_aerial.json")
        else:
            validate_style_doc(
                build_aerial_style(str(manifest.get("grading_system", "NA"))),
                "style_aerial.json",
            )

        # Validate MBTiles zoom floors (minzoom <= 8)
        for mb_name in ("vector.mbtiles", "terrain_dem.mbtiles"):
            mb_conn = sqlite3.connect(tmp_dir / mb_name)
            try:
                mb_meta = dict(mb_conn.execute("SELECT name, value FROM metadata").fetchall())
                raw_minzoom = mb_meta.get("minzoom")
                if raw_minzoom is None:
                    raise ValidationError(f"{mb_name} metadata missing minzoom")
                try:
                    meta_minzoom = float(raw_minzoom)
                except ValueError as exc:
                    raise ValidationError(f"{mb_name} metadata invalid minzoom: {raw_minzoom}") from exc
                if meta_minzoom > 8:
                    raise ValidationError(f"{mb_name} metadata minzoom {meta_minzoom} > 8")
                tile_minzoom = mb_conn.execute("SELECT MIN(zoom_level) FROM tiles").fetchone()[0]
                if tile_minzoom is None or tile_minzoom > 8:
                    raise ValidationError(f"{mb_name} tiles min zoom {tile_minzoom} > 8")
            finally:
                mb_conn.close()

        # Validate graph.sqlite
        conn = sqlite3.connect(tmp_dir / "graph.sqlite")
        try:
            nodes = conn.execute("SELECT node_id, lat, lon, ele_m, node_kind FROM nodes").fetchall()
            edges = conn.execute(
                "SELECT edge_id, from_node, to_node, logical_entity_id, edge_kind, ele_delta_m, allow_download, geom_wkb FROM edges"
            ).fetchall()

            if not nodes or not edges:
                raise ValidationError("graph.sqlite has empty nodes or edges")

            g = rx.PyDiGraph()
            nid_to_idx: dict[int, int] = {}
            ele_by_idx: dict[int, float] = {}
            for nid, _lat, _lon, ele_m, _kind in nodes:
                idx = g.add_node(nid)
                nid_to_idx[nid] = idx
                ele_by_idx[idx] = ele_m

            uphill_only_lift_net_ele: dict[str, float] = {}
            for eid, u, v, lid, kind, ele_delta, allow_dl, geom_bytes in edges:
                if kind == "LIFT_RIDE" and allow_dl == 0:
                    uphill_only_lift_net_ele[lid] = uphill_only_lift_net_ele.get(lid, 0.0) + ele_delta
                if kind in ("BOWL_EDGE", "WALK_CONNECTOR") and cliff_geoms:
                    line = wkb.loads(geom_bytes)
                    for cg in cliff_geoms:
                        if isinstance(line, LineString) and line.intersects(cg):
                            raise ValidationError(f"{kind} {eid} crosses natural=cliff")
                g.add_edge(nid_to_idx[u], nid_to_idx[v], eid)

            for lid, net_ele in uphill_only_lift_net_ele.items():
                if net_ele < -5.0:
                    raise ValidationError(
                        f"Downhill LIFT_RIDE lift {lid} emitted on uphill-only lift (net_ele_delta={net_ele:.2f})"
                    )

            # Summit <-> Base reachability check
            sccs = rx.strongly_connected_components(g)
            main_comp = set(max(sccs, key=len))
            routable_nodes = [
                (nid_to_idx[nid], ele_m)
                for nid, _lat, _lon, ele_m, kind in nodes
                if kind != "POI"
            ]
            sorted_nodes = sorted(routable_nodes, key=lambda kv: kv[1])
            base_idx, base_ele = sorted_nodes[0]
            summit_idx, summit_ele = sorted_nodes[-1]
            scc_ratio = len(main_comp) / max(len(nodes), 1)
            if scc_ratio < 0.50:
                raise ValidationError(
                    f"Main SCC covers only {scc_ratio:.1%} ({len(main_comp)}/{len(nodes)}) of graph"
                )
            if not rx.has_path(g, base_idx, summit_idx) or not rx.has_path(g, summit_idx, base_idx):
                # Fallback to main_comp endpoints if global extrema are isolated backcountry nodes
                comp_nodes = [
                    (nid_to_idx[nid], ele_m)
                    for nid, _lat, _lon, ele_m, kind in nodes
                    if kind != "POI" and nid_to_idx[nid] in main_comp
                ]
                comp_sorted = sorted(comp_nodes, key=lambda kv: kv[1])
                base_idx, base_ele = comp_sorted[0]
                summit_idx, summit_ele = comp_sorted[-1]
                global_drop = max(sorted_nodes[-1][1] - sorted_nodes[0][1], 1.0)
                if (summit_ele - base_ele) / global_drop < 0.60:
                    raise ValidationError(
                        f"Main SCC vertical drop {summit_ele - base_ele:.1f}m < 60% of global {global_drop:.1f}m"
                    )

            # Assert 100% of POIs have canonical category, anchor_node_id in main_comp, and valid parent_poi_id
            poi_cols = {r[1] for r in conn.execute("PRAGMA table_info(pois)").fetchall()}
            has_parent_col = "parent_poi_id" in poi_cols
            poi_select = (
                "SELECT poi_id, name, category, anchor_node_id, parent_poi_id FROM pois"
                if has_parent_col
                else "SELECT poi_id, name, category, anchor_node_id, NULL FROM pois"
            )
            pois = conn.execute(poi_select).fetchall()
            poi_parent_by_id: dict[int, int | None] = {}
            for poi_id, poi_name, poi_cat, anchor_nid, parent_poi_id in pois:
                if poi_cat not in CANONICAL_POI_CATEGORY_SET:
                    raise ValidationError(
                        f"POI {poi_id} ({poi_name}) has non-canonical category={poi_cat!r}"
                    )
                if anchor_nid not in nid_to_idx or nid_to_idx[anchor_nid] not in main_comp:
                    raise ValidationError(
                        f"POI {poi_id} ({poi_name}) anchor_node_id={anchor_nid} is not in main_scc"
                    )
                poi_parent_by_id[poi_id] = parent_poi_id
            for poi_id, poi_name, _poi_cat, _anchor_nid, parent_poi_id in pois:
                if parent_poi_id is None:
                    continue
                if parent_poi_id == poi_id:
                    raise ValidationError(
                        f"POI {poi_id} ({poi_name}) has self-referential parent_poi_id"
                    )
                if parent_poi_id not in poi_parent_by_id:
                    raise ValidationError(
                        f"POI {poi_id} ({poi_name}) references missing parent_poi_id={parent_poi_id}"
                    )
                seen_ancestors = {poi_id}
                cur_parent: int | None = parent_poi_id
                while cur_parent is not None:
                    if cur_parent in seen_ancestors:
                        raise ValidationError(
                            f"POI {poi_id} ({poi_name}) has cyclic parent_poi_id chain"
                        )
                    seen_ancestors.add(cur_parent)
                    cur_parent = poi_parent_by_id.get(cur_parent)
            if not rx.has_path(g, base_idx, summit_idx) or not rx.has_path(g, summit_idx, base_idx):
                raise ValidationError("No directed path between base and summit")
        finally:
            conn.close()

    return {
        "resort_id": resort_id,
        "size_bytes": size_bytes,
        "stats": manifest.get("stats", {}),
        "main_scc_nodes": len(main_comp),
        "base_ele_m": base_ele,
        "summit_ele_m": summit_ele,
        "status": "VALID",
    }
