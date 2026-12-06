"""SQLite routing graph builder with station gadgets, non-planar bridges, and bowl CDT."""

from __future__ import annotations

import heapq
import math
import re
import sqlite3
from dataclasses import dataclass
from pathlib import Path

import rustworkx as rx
from shapely import STRtree, constrained_delaunay_triangles, wkb
from shapely.geometry import LineString, MultiPolygon, Point, Polygon, box, mapping
from shapely.ops import nearest_points, polygonize, unary_union
from shapely.validation import make_valid

from .dem import ElevationSampler
from .osm import OsmData, OsmWay
from .patches import CurationPatch, haversine_m

GENERIC_POI_NAMES = {
    "",
    "station",
    "information",
    "parking",
    "toilets",
    "restaurant",
    "cafe",
    "lift station",
    "shelter",
}

LODGE_KEYWORD_RE = re.compile(
    r"(lodge|station|mill|summit|roundhouse|camp|base|top of|\bhouse\b|rendezvous|chalet)",
    re.IGNORECASE,
)

LODGE_BASE_RE = re.compile(r"\b(lodge|chalet|daylodge)\b", re.IGNORECASE)
UNNAMED_RUN_RE = re.compile(r"^Run \d+$")
UNNAMED_LIFT_RE = re.compile(r"^Lift \d+$")
SYNTHETIC_ENTITY_PREFIXES = ("snap:", "walk:", "footway:", "plaza:", "poi_walk:")
GENERIC_CONNECTOR_NAMES = {"Connector", "Lift Plaza", "Plaza", "Footway", "Mid-Station"}


def is_synthetic_entity_id(logical_entity_id: str | None) -> bool:
    lid = (logical_entity_id or "").strip()
    return lid.startswith(SYNTHETIC_ENTITY_PREFIXES)


def is_unnamed_entity_name(name: str | None) -> bool:
    s = (name or "").strip()
    if not s:
        return True
    if UNNAMED_RUN_RE.match(s) or UNNAMED_LIFT_RE.match(s):
        return True
    return s in GENERIC_CONNECTOR_NAMES


def is_named_skier_run(logical_entity_id: str | None, edge_kind: str | None, name: str | None) -> bool:
    return (
        edge_kind == "RUN"
        and not is_synthetic_entity_id(logical_entity_id)
        and not is_unnamed_entity_name(name)
    )


def is_named_lift(logical_entity_id: str | None, edge_kind: str | None, name: str | None) -> bool:
    lid = (logical_entity_id or "").strip()
    return (
        edge_kind in ("LIFT_RIDE", "LIFT_BOARD")
        and lid.startswith("lift:")
        and not is_unnamed_entity_name(name)
    )

LANDCOVER_KINDS = {"glacier", "scree", "bare_rock"}

NA_DIFFICULTY_MAP = {
    "novice": "green",
    "easy": "green",
    "intermediate": "red",
    "advanced": "black",
    "expert": "double_black",
    "freeride": "double_black",
    "extreme": "double_black",
}

EU_DIFFICULTY_MAP = {
    "novice": "green",
    "easy": "blue",
    "intermediate": "red",
    "advanced": "black",
    "expert": "double_black",
    "freeride": "double_black",
    "extreme": "double_black",
}

DIFFICULTY_MAP = NA_DIFFICULTY_MAP

DIFFICULTY_SEVERITY_RANK = {
    "walk": 0,
    "lift": 0,
    "green": 1,
    "blue": 2,
    "snow_park": 2,
    "red": 3,
    "black": 4,
    "double_black": 5,
}


def _harder_difficulty(diff_a: str, diff_b: str) -> str:
    ra = DIFFICULTY_SEVERITY_RANK.get((diff_a or "").strip().lower(), 2)
    rb = DIFFICULTY_SEVERITY_RANK.get((diff_b or "").strip().lower(), 2)
    return diff_a if ra >= rb else diff_b


def _parse_piste_types(raw: str | None) -> set[str]:
    return {t.strip().lower() for t in (raw or "").split(";") if t.strip()}


def resolve_difficulty(
    raw_diff: str | None,
    piste_type: str | None,
    grading_system: str = "NA",
) -> str:
    pt_tokens = _parse_piste_types(piste_type)
    rd = (raw_diff or "").strip().lower()
    if "snow_park" in pt_tokens or rd == "freestyle":
        return "snow_park"
    is_eu = (grading_system or "NA").strip().upper() == "EU"
    diff_map = EU_DIFFICULTY_MAP if is_eu else NA_DIFFICULTY_MAP
    if not rd:
        return "red"
    return diff_map.get(rd, "blue" if is_eu else "red")


def db_poi_category(eff_cat: str, raw_name: str) -> str:
    cat = (eff_cat or "").strip().lower()
    if cat in ("lodge", "alpine_hut", "chalet"):
        return "lodge"
    if cat in ("building", "hotel", "restaurant", "cafe", "station") and LODGE_BASE_RE.search(raw_name or ""):
        return "lodge"
    return cat


def compute_coalesced_run_lift_counts(conn: sqlite3.Connection) -> tuple[int, int]:
    """Count coalesced topological components (<= 50m) for named runs and lifts."""
    nodes = {
        int(r[0]): (float(r[1]), float(r[2]))
        for r in conn.execute("SELECT node_id, lat, lon FROM nodes")
    }
    run_groups: dict[tuple[str, str], list[tuple[int, int, str]]] = {}
    lift_groups: dict[str, list[tuple[int, int, str]]] = {}
    for row in conn.execute(
        """SELECT from_node, to_node, logical_entity_id, edge_kind, name, difficulty
           FROM edges
           WHERE edge_kind IN ('RUN', 'LIFT_RIDE', 'LIFT_BOARD')"""
    ):
        u = int(row[0])
        v = int(row[1])
        lid = str(row[2] or "")
        ekind = str(row[3] or "")
        nm = str(row[4] or "").strip()
        diff = str(row[5] or "").strip().lower()
        if is_named_skier_run(lid, ekind, nm):
            run_groups.setdefault((nm.lower(), diff), []).append((u, v, lid))
        elif is_named_lift(lid, ekind, nm):
            lift_groups.setdefault(nm.lower(), []).append((u, v, lid))

    def _count_components(groups) -> int:
        total = 0
        for edge_list in groups.values():
            parent: dict[int, int] = {}

            def _find(x: int) -> int:
                while parent[x] != x:
                    parent[x] = parent[parent[x]]
                    x = parent[x]
                return x

            def _union(a: int, b: int) -> None:
                ra, rb = _find(a), _find(b)
                if ra != rb:
                    parent[rb] = ra

            grp_nodes: list[int] = []
            seen_nodes: set[int] = set()
            first_by_lid: dict[str, int] = {}
            for u, v, lid in edge_list:
                if u not in seen_nodes:
                    seen_nodes.add(u)
                    parent[u] = u
                    grp_nodes.append(u)
                if v not in seen_nodes:
                    seen_nodes.add(v)
                    parent[v] = v
                    grp_nodes.append(v)
                _union(u, v)
                if lid in first_by_lid:
                    _union(first_by_lid[lid], u)
                else:
                    first_by_lid[lid] = u

            for i in range(len(grp_nodes)):
                ui = grp_nodes[i]
                coord_u = nodes.get(ui)
                if coord_u is None:
                    continue
                for j in range(i + 1, len(grp_nodes)):
                    vj = grp_nodes[j]
                    if _find(ui) == _find(vj):
                        continue
                    coord_v = nodes.get(vj)
                    if coord_v is None:
                        continue
                    if haversine_m(coord_u[0], coord_u[1], coord_v[0], coord_v[1]) <= 50.0:
                        _union(ui, vj)

            total += len({_find(nid) for nid in grp_nodes})
        return total

    return _count_components(run_groups), _count_components(lift_groups)

LIFT_SPEED_MPS = {
    "gondola": 6.0,
    "cable_car": 8.0,
    "chair_lift": 4.5,
    "detachable": 5.0,
    "mixed_lift": 5.0,
    "t-bar": 3.0,
    "j-bar": 2.8,
    "platter": 2.8,
    "rope_tow": 2.0,
    "magic_carpet": 1.2,
}

SURFACE_LIFT_TYPES = {"t-bar", "j-bar", "platter", "rope_tow", "magic_carpet", "drag_lift"}


@dataclass
class NodeRec:
    node_id: int
    lat: float
    lon: float
    ele_m: float
    node_kind: str


@dataclass
class EdgeRec:
    edge_id: int
    from_node: int
    to_node: int
    logical_entity_id: str
    edge_kind: str
    name: str
    piste_ref: str
    difficulty: str
    base_duration_s: float
    length_m: float
    ele_delta_m: float
    avg_grade: float
    is_catwalk: int
    is_surface_lift: int
    allow_download: int
    geom_wkb: bytes
    is_mogul: int = 0
    is_gladed: int = 0


def _parse_grooming_tokens(raw: str | None) -> set[str]:
    return {t.strip().lower() for t in (raw or "").split(";") if t.strip()}


def _resolve_mogul_and_gladed(tags: dict[str, str]) -> tuple[bool, bool, bool]:
    groom_tokens = _parse_grooming_tokens(tags.get("piste:grooming"))
    is_mogul = "mogul" in groom_tokens
    gladed_raw = (tags.get("gladed") or "").strip().lower()
    if gladed_raw == "no":
        is_gladed = False
    else:
        is_gladed = (gladed_raw == "yes") or ("gladed" in groom_tokens)
    allows_wood_hop = is_gladed or ("backcountry" in groom_tokens and gladed_raw != "no")
    return is_mogul, is_gladed, allows_wood_hop


def effective_layer(tags: dict[str, str]) -> int:
    if "layer" in tags:
        try:
            return int(tags["layer"])
        except ValueError:
            pass
    if tags.get("bridge") == "yes":
        return 1
    if tags.get("tunnel") == "yes":
        return -1
    return 0


def is_isolated_non_planar(tags: dict[str, str]) -> bool:
    return tags.get("bridge") == "yes" or tags.get("tunnel") == "yes"


def _piste_speed_mps(difficulty: str, is_catwalk: bool) -> float:
    if is_catwalk:
        return 4.5
    return {
        "green": 6.5,
        "blue": 9.0,
        "red": 10.5,
        "black": 11.5,
        "double_black": 10.0,
    }.get(difficulty, 8.5)


def _parse_duration_s(raw: str) -> float | None:
    s = raw.strip()
    if ":" in s:
        parts = s.split(":")
        try:
            nums = [float(p) for p in parts]
        except ValueError:
            return None
        if len(nums) == 2:
            return nums[0] * 60.0 + nums[1]
        if len(nums) == 3:
            return nums[0] * 3600.0 + nums[1] * 60.0 + nums[2]
        return None
    try:
        return float(s) * 60.0
    except ValueError:
        return None


def _lift_family_prefix(name: str) -> str:
    cleaned = re.sub(r"\b(lower|upper|mid|stage\s*\d+|leg\s*\d+|section\s*\d+)\b", "", name.lower())
    return re.sub(r"\s+", " ", cleaned).strip()


def _parse_ele_m(
    raw_ele: str | None, sampler: ElevationSampler, lat: float, lon: float
) -> int:
    if raw_ele:
        first = raw_ele.split(";")[0].strip().replace(",", "")
        m = re.match(r"^([-+]?\d+(?:\.\d+)?)\s*(ft|feet|'|m|meters)?", first, re.IGNORECASE)
        if m:
            val = float(m.group(1))
            unit = (m.group(2) or "").lower()
            if unit in ("ft", "feet", "'"):
                val *= 0.3048
            return int(round(val))
    return int(round(sampler.sample(lat, lon)))


def _poly_area_m2(pts: list[tuple[float, float]]) -> float:
    if len(pts) < 4:
        return 0.0
    lon0, lat0 = pts[0]
    cos_lat = max(math.cos(math.radians(lat0)), 0.1)
    proj = [((lon - lon0) * 111320.0 * cos_lat, (lat - lat0) * 110540.0) for lon, lat in pts]
    poly = Polygon(proj)
    if not poly.is_valid:
        poly = poly.buffer(0)
    return float(poly.area)


def _extract_polygons(geom) -> list[Polygon]:
    out: list[Polygon] = []
    if geom is None or geom.is_empty:
        return out
    if isinstance(geom, Polygon):
        if geom.area > 0:
            out.append(geom)
    elif hasattr(geom, "geoms"):
        for g in geom.geoms:
            out.extend(_extract_polygons(g))
    return out


def _classify_landcover(tags: dict[str, str]) -> tuple[str, str | None] | None:
    nat = tags.get("natural")
    if nat == "wood" or tags.get("landuse") == "forest":
        return ("trees", None)
    if nat in LANDCOVER_KINDS:
        return ("landcover", nat)
    return None


def _classify_poi(
    cat: str,
    raw_name: str,
    *,
    is_peak: bool = False,
    is_lodge_candidate: bool = False,
    area_m2: float = 0.0,
) -> tuple[int, str]:
    if is_peak:
        return (1, "peak")
    norm = raw_name.strip().lower()
    if norm in GENERIC_POI_NAMES:
        return (3, cat)
    if cat in ("alpine_hut", "chalet", "station"):
        return (1, "lodge")
    if is_lodge_candidate and LODGE_KEYWORD_RE.search(raw_name):
        return (1, "lodge")
    if area_m2 >= 250.0 and cat in ("restaurant", "cafe", "station"):
        return (1, "lodge")
    if cat in ("restaurant", "cafe", "parking", "information"):
        return (2, cat)
    return (3, cat)


def build_graph_sqlite(
    osm_data: OsmData,
    sampler: ElevationSampler,
    out_sqlite: Path,
    patches: list[CurationPatch] | None = None,
    bbox: tuple[float, float, float, float] | None = None,
    grading_system: str = "NA",
) -> dict:
    """Build graph.sqlite and return GeoJSON feature collections for vector.mbtiles."""
    if out_sqlite.exists():
        out_sqlite.unlink()
    out_sqlite.parent.mkdir(parents=True, exist_ok=True)

    patch_deltas: dict[tuple[str, int], dict[str, str]] = {}
    patch_allow_dl: dict[int, bool] = {}
    for p in patches or []:
        patch_deltas.setdefault((p.osm_type, p.osm_id), {}).update(p.tag_deltas)
        if p.osm_type == "way" and p.allow_download:
            patch_allow_dl[p.osm_id] = True

    node_tags_by_id: dict[int, dict[str, str]] = {}
    for nid, onode in osm_data.nodes.items():
        t = dict(onode.tags)
        if ("node", nid) in patch_deltas:
            t.update(patch_deltas[("node", nid)])
        node_tags_by_id[nid] = t

    way_tags_by_id: dict[int, dict[str, str]] = {}
    for wid, way in osm_data.ways.items():
        t = dict(way.tags)
        if ("way", wid) in patch_deltas:
            t.update(patch_deltas[("way", wid)])
        way_tags_by_id[wid] = t

    relation_tags_by_id: dict[int, dict[str, str]] = {}
    for rid, rel in osm_data.relations.items():
        t = dict(rel.tags)
        if ("relation", rid) in patch_deltas:
            t.update(patch_deltas[("relation", rid)])
        relation_tags_by_id[rid] = t

    nodes: list[NodeRec] = []
    edges: list[EdgeRec] = []
    bowls_rows: list[tuple[int, str, str, str, bytes, int, int]] = []
    pois_rows: list[tuple[int, str, str, float, float, int]] = []

    next_node_id = 1
    next_edge_id = 1
    next_bowl_id = 1
    next_poi_id = 1

    def add_node(lat: float, lon: float, node_kind: str) -> int:
        nonlocal next_node_id
        nid = next_node_id
        next_node_id += 1
        ele = round(sampler.sample(lat, lon), 2)
        nodes.append(NodeRec(nid, lat, lon, ele, node_kind))
        return nid

    def add_edge(
        from_node: int,
        to_node: int,
        logical_entity_id: str,
        edge_kind: str,
        name: str,
        piste_ref: str,
        difficulty: str,
        base_duration_s: float,
        coords: list[tuple[float, float]],  # [(lon, lat), ...]
        is_catwalk: bool = False,
        is_surface_lift: bool = False,
        allow_download: bool = False,
        is_mogul: bool = False,
        is_gladed: bool = False,
    ) -> int:
        nonlocal next_edge_id
        eid = next_edge_id
        next_edge_id += 1
        n_from = nodes[from_node - 1]
        n_to = nodes[to_node - 1]
        length_m = 0.0
        for i in range(len(coords) - 1):
            length_m += haversine_m(coords[i][1], coords[i][0], coords[i + 1][1], coords[i + 1][0])
        if length_m < 0.5:
            length_m = max(0.5, haversine_m(n_from.lat, n_from.lon, n_to.lat, n_to.lon))
        ele_delta = round(n_to.ele_m - n_from.ele_m, 2)
        avg_grade = round(ele_delta / max(length_m, 1.0), 4)
        geom = LineString(coords if len(coords) >= 2 else [(n_from.lon, n_from.lat), (n_to.lon, n_to.lat)])
        edges.append(
            EdgeRec(
                edge_id=eid,
                from_node=from_node,
                to_node=to_node,
                logical_entity_id=logical_entity_id,
                edge_kind=edge_kind,
                name=name,
                piste_ref=piste_ref,
                difficulty=difficulty,
                base_duration_s=round(max(0.05, base_duration_s), 2),
                length_m=round(length_m, 2),
                ele_delta_m=ele_delta,
                avg_grade=avg_grade,
                is_catwalk=1 if is_catwalk else 0,
                is_surface_lift=1 if is_surface_lift else 0,
                allow_download=1 if allow_download else 0,
                geom_wkb=wkb.dumps(geom),
                is_mogul=1 if is_mogul else 0,
                is_gladed=1 if is_gladed else 0,
            )
        )
        return eid

    ski_features: list[dict] = []
    piste_osm_node_to_graph_node: dict[int, int] = {}
    piste_nodes_list: list[int] = []
    endpoint_nodes_list: list[int] = []
    non_planar_nodes: set[int] = set()
    non_planar_eids: set[int] = set()
    planar_run_layers: dict[int, int] = {}
    wood_passable_nodes: set[int] = set()
    wood_passable_eids: set[int] = set()

    # 1. Collect cliff exclusions (natural=cliff) and emit cliffs vector features
    cliff_polys = []
    for way in osm_data.ways.values():
        wtags = way_tags_by_id[way.osm_id]
        if wtags.get("natural") == "cliff" and len(way.nd_refs) >= 2:
            pts = [(osm_data.nodes[nid].lon, osm_data.nodes[nid].lat) for nid in way.nd_refs if nid in osm_data.nodes]
            if len(pts) >= 2:
                # ~5m buffer in degrees (~0.00005 deg)
                cliff_polys.append(LineString(pts).buffer(0.00005))
                ski_features.append(
                    {
                        "type": "Feature",
                        "properties": {
                            "layer_type": "cliffs",
                            "logical_entity_id": f"cliff:{way.osm_id}",
                            "name": wtags.get("name", ""),
                        },
                        "geometry": {
                            "type": "LineString",
                            "coordinates": [[pt[0], pt[1]] for pt in pts],
                        },
                    }
                )
    cliff_union = unary_union(cliff_polys) if cliff_polys else None

    # 1b. Trees & Landcover polygons (multipolygon relations + closed ways, clipped strictly to bbox)
    # Build wood_polys / wood_tree before snapping so Option A wood-guard blocks non-gladed off-trail hops.
    clip_box = box(*bbox) if bbox is not None else None
    consumed_outer_ways: dict[tuple[str, str | None], set[int]] = {}
    wood_polys: list[Polygon] = []
    landcover_features: list[dict] = []

    def _emit_area_polygons(
        geom,
        layer_type: str,
        kind: str | None,
        logical_id: str,
        name: str,
    ) -> None:
        if geom is None or geom.is_empty:
            return
        if not geom.is_valid:
            geom = make_valid(geom)
        if clip_box is not None:
            if not geom.intersects(clip_box):
                return
            geom = geom.intersection(clip_box)
        if geom.is_empty:
            return
        geom = geom.simplify(0.000025, preserve_topology=True)
        for sp in _extract_polygons(geom):
            if layer_type == "trees":
                wood_polys.append(sp)
            props: dict[str, str] = {
                "layer_type": layer_type,
                "logical_entity_id": logical_id,
                "name": name,
            }
            if kind is not None:
                props["kind"] = kind
            landcover_features.append(
                {
                    "type": "Feature",
                    "properties": props,
                    "geometry": mapping(sp),
                }
            )

    for rid, rel in osm_data.relations.items():
        rtags = relation_tags_by_id[rid]
        if rtags.get("type", "multipolygon") != "multipolygon":
            continue
        cls = _classify_landcover(rtags)
        if cls is None:
            continue
        layer_type, kind = cls

        outer_lines: list[LineString] = []
        inner_lines: list[LineString] = []
        rel_outer_wids: list[int] = []
        for m in rel.members:
            if m.member_type != "way":
                continue
            w = osm_data.ways.get(m.ref)
            if w is None:
                continue
            pts = [(osm_data.nodes[nid].lon, osm_data.nodes[nid].lat) for nid in w.nd_refs if nid in osm_data.nodes]
            if len(pts) < 2:
                continue
            if m.role in ("outer", ""):
                outer_lines.append(LineString(pts))
                rel_outer_wids.append(w.osm_id)
            elif m.role == "inner":
                inner_lines.append(LineString(pts))

        if not outer_lines:
            continue

        raw_outers = list(polygonize(outer_lines))
        if not raw_outers:
            continue
        consumed_outer_ways.setdefault(cls, set()).update(rel_outer_wids)

        outers: list[Polygon] = []
        for p in raw_outers:
            if not p.is_valid:
                p = make_valid(p)
            for sp in _extract_polygons(p):
                if clip_box is None or sp.intersects(clip_box):
                    outers.append(sp)
        if not outers:
            continue

        inners: list[Polygon] = []
        if inner_lines:
            for p in polygonize(inner_lines):
                if not p.is_valid:
                    p = make_valid(p)
                for sp in _extract_polygons(p):
                    if clip_box is None or sp.intersects(clip_box):
                        inners.append(sp)

        cleaned_inners = []
        for p_in in inners:
            islands = [p_o for p_o in outers if p_in.contains(p_o)]
            if islands:
                cleaned_inners.append(p_in.difference(unary_union(islands)))
            else:
                cleaned_inners.append(p_in)

        geom = unary_union(outers)
        if cleaned_inners:
            geom = geom.difference(unary_union(cleaned_inners))
        _emit_area_polygons(geom, layer_type, kind, f"rel:{rid}", rtags.get("name", ""))

    for wid, way in osm_data.ways.items():
        wtags = way_tags_by_id[wid]
        cls = _classify_landcover(wtags)
        if cls is None:
            continue
        if wid in consumed_outer_ways.get(cls, ()):
            continue
        pts = [(osm_data.nodes[nid].lon, osm_data.nodes[nid].lat) for nid in way.nd_refs if nid in osm_data.nodes]
        if len(pts) < 4 or pts[0] != pts[-1]:
            continue
        poly = Polygon(pts)
        layer_type, kind = cls
        _emit_area_polygons(poly, layer_type, kind, f"way:{wid}", wtags.get("name", ""))

    wood_tree = STRtree(wood_polys) if wood_polys else None

    def _crosses_wood(
        c1: tuple[float, float],
        c2: tuple[float, float],
        u_nid: int | None = None,
        v_nid: int | None = None,
    ) -> bool:
        if wood_tree is None:
            return False
        if (u_nid is not None and u_nid in wood_passable_nodes) or (
            v_nid is not None and v_nid in wood_passable_nodes
        ):
            return False
        if haversine_m(c1[1], c1[0], c2[1], c2[0]) <= 2.0:
            return False
        line = LineString([c1, c2])
        for idx_w in wood_tree.query(line):
            if line.intersects(wood_polys[idx_w]):
                return True
        return False

    # 2. Process Pistes (line runs, ski connections & area=yes bowls)
    piste_ways: list[tuple[OsmWay, dict[str, str]]] = []
    for w in osm_data.ways.values():
        wt = way_tags_by_id[w.osm_id]
        pt_tokens = _parse_piste_types(wt.get("piste:type"))
        if wt.get("highway") == "track":
            continue
        if (pt_tokens & {"downhill", "snow_park"}) or (
            "connection" in pt_tokens and wt.get("highway") != "footway"
        ):
            piste_ways.append((w, wt))

    for way, tags in piste_ways:

        valid_nds = [nid for nid in way.nd_refs if nid in osm_data.nodes]
        if len(valid_nds) < 2:
            continue

        logical_id = f"piste:{way.osm_id}"
        raw_name = (tags.get("name") or "").strip() or (tags.get("piste:name") or "").strip()
        name = raw_name or f"Run {way.osm_id}"
        piste_ref = tags.get("piste:ref", tags.get("ref", ""))
        diff = resolve_difficulty(
            tags.get("piste:difficulty"),
            tags.get("piste:type"),
            grading_system=grading_system,
        )
        way_pt_tokens = _parse_piste_types(tags.get("piste:type"))
        way_is_catwalk = (
            "connection" in way_pt_tokens
            or tags.get("piste:grooming") == "catwalk"
            or "catwalk" in name.lower()
        )
        way_is_mogul, way_is_gladed, way_allows_wood_hop = _resolve_mogul_and_gladed(tags)

        # Area=yes bowl triangulation
        if tags.get("area") == "yes" and len(valid_nds) >= 4:
            ring = [(osm_data.nodes[nid].lon, osm_data.nodes[nid].lat) for nid in valid_nds]
            if ring[0] != ring[-1]:
                ring.append(ring[0])
            poly = Polygon(ring)
            if not poly.is_valid:
                poly = poly.buffer(0)
            if cliff_union is not None and not cliff_union.is_empty:
                poly = poly.difference(cliff_union)
            if poly.is_empty:
                continue

            bowls_rows.append(
                (
                    next_bowl_id,
                    logical_id,
                    name,
                    diff,
                    wkb.dumps(poly),
                    1 if way_is_mogul else 0,
                    1 if way_is_gladed else 0,
                )
            )
            next_bowl_id += 1

            polys = list(poly.geoms) if isinstance(poly, MultiPolygon) else [poly]
            osm_boundary_by_coord: dict[tuple[float, float], int] = {
                (round(osm_data.nodes[nid].lon, 7), round(osm_data.nodes[nid].lat, 7)): nid
                for nid in valid_nds
            }
            for sub_poly in polys:
                if not isinstance(sub_poly, Polygon) or sub_poly.is_empty:
                    continue
                outer_coords = {(round(pt[0], 7), round(pt[1], 7)) for pt in sub_poly.exterior.coords}
                tris = constrained_delaunay_triangles(sub_poly)
                coord_to_nid: dict[tuple[float, float], int] = {}
                seen_bowl_edges: set[tuple[int, int]] = set()
                for tri in tris.geoms:
                    ext = list(tri.exterior.coords)
                    for i in range(len(ext) - 1):
                        c1 = (round(ext[i][0], 7), round(ext[i][1], 7))
                        c2 = (round(ext[i + 1][0], 7), round(ext[i + 1][1], 7))
                        if c1 == c2:
                            continue
                        for c in (c1, c2):
                            if c not in coord_to_nid:
                                is_outer = c in outer_coords
                                osm_nid = osm_boundary_by_coord.get(c)
                                if is_outer and osm_nid is not None and osm_nid in piste_osm_node_to_graph_node:
                                    coord_to_nid[c] = piste_osm_node_to_graph_node[osm_nid]
                                else:
                                    kind = "BOWL_PORTAL" if is_outer else "BOWL_INTERIOR"
                                    gid = add_node(c[1], c[0], kind)
                                    coord_to_nid[c] = gid
                                    if is_outer:
                                        piste_nodes_list.append(gid)
                                        endpoint_nodes_list.append(gid)
                                        if osm_nid is not None:
                                            piste_osm_node_to_graph_node[osm_nid] = gid
                        n1_id, n2_id = coord_to_nid[c1], coord_to_nid[c2]
                        if way_allows_wood_hop:
                            wood_passable_nodes.add(n1_id)
                            wood_passable_nodes.add(n2_id)
                        edge_pair = (min(n1_id, n2_id), max(n1_id, n2_id))
                        if edge_pair in seen_bowl_edges:
                            continue
                        seen_bowl_edges.add(edge_pair)
                        e1, e2 = nodes[n1_id - 1].ele_m, nodes[n2_id - 1].ele_m
                        dist = haversine_m(c1[1], c1[0], c2[1], c2[0])
                        spd = _piste_speed_mps(diff, way_is_catwalk)
                        # Permit downhill or bounded -2.0m flat-bench edges at 8x uphill penalty
                        if e2 <= e1:
                            eid_b = add_edge(n1_id, n2_id, logical_id, "BOWL_EDGE", name, piste_ref, diff, dist / spd, [c1, c2], is_catwalk=way_is_catwalk, is_mogul=way_is_mogul, is_gladed=way_is_gladed)
                            if way_allows_wood_hop:
                                wood_passable_eids.add(eid_b)
                        elif e2 - e1 <= 2.0:
                            eid_b = add_edge(n1_id, n2_id, logical_id, "BOWL_EDGE", name, piste_ref, diff, (dist / spd) * 8.0, [c1, c2], is_catwalk=way_is_catwalk, is_mogul=way_is_mogul, is_gladed=way_is_gladed)
                            if way_allows_wood_hop:
                                wood_passable_eids.add(eid_b)
                        if e1 <= e2:
                            eid_b = add_edge(n2_id, n1_id, logical_id, "BOWL_EDGE", name, piste_ref, diff, dist / spd, [c2, c1], is_catwalk=way_is_catwalk, is_mogul=way_is_mogul, is_gladed=way_is_gladed)
                            if way_allows_wood_hop:
                                wood_passable_eids.add(eid_b)
                        elif e1 - e2 <= 2.0:
                            eid_b = add_edge(n2_id, n1_id, logical_id, "BOWL_EDGE", name, piste_ref, diff, (dist / spd) * 8.0, [c2, c1], is_catwalk=way_is_catwalk, is_mogul=way_is_mogul, is_gladed=way_is_gladed)
                            if way_allows_wood_hop:
                                wood_passable_eids.add(eid_b)

            ski_features.append(
                {
                    "type": "Feature",
                    "properties": {
                        "layer_type": "bowls",
                        "logical_entity_id": logical_id,
                        "name": raw_name,
                        "piste_ref": piste_ref,
                        "difficulty": diff,
                    },
                    "geometry": {"type": "Polygon", "coordinates": [ring]},
                }
            )
            continue

        # Standard linear piste: orient downhill by DEM
        n_start = osm_data.nodes[valid_nds[0]]
        n_end = osm_data.nodes[valid_nds[-1]]
        ele_start = sampler.sample(n_start.lat, n_start.lon)
        ele_end = sampler.sample(n_end.lat, n_end.lon)
        if ele_end > ele_start and tags.get("oneway") != "no":
            valid_nds = list(reversed(valid_nds))

        coords_full: list[tuple[float, float]] = []
        way_non_planar = is_isolated_non_planar(tags)
        way_layer = effective_layer(tags)
        node_chain: list[int] = []
        for idx, osm_nid in enumerate(valid_nds):
            onode = osm_data.nodes[osm_nid]
            coords_full.append((onode.lon, onode.lat))
            is_portal = idx == 0 or idx == len(valid_nds) - 1
            if osm_nid in piste_osm_node_to_graph_node and (not way_non_planar or is_portal):
                gid = piste_osm_node_to_graph_node[osm_nid]
            else:
                gid = add_node(onode.lat, onode.lon, "PISTE")
                if not way_non_planar or is_portal:
                    piste_osm_node_to_graph_node[osm_nid] = gid
                else:
                    non_planar_nodes.add(gid)
                piste_nodes_list.append(gid)
            if is_portal:
                endpoint_nodes_list.append(gid)
            if way_allows_wood_hop:
                wood_passable_nodes.add(gid)
            if not node_chain or node_chain[-1] != gid:
                node_chain.append(gid)

        seg_pairs = [(node_chain[i], node_chain[i + 1]) for i in range(len(node_chain) - 1)]
        seg_lens = [
            haversine_m(
                nodes[u - 1].lat,
                nodes[u - 1].lon,
                nodes[v - 1].lat,
                nodes[v - 1].lon,
            )
            for u, v in seg_pairs
        ]
        seg_deles = [nodes[v - 1].ele_m - nodes[u - 1].ele_m for u, v in seg_pairs]
        total_way_len = sum(seg_lens)
        m_segs = len(seg_pairs)

        for seg_idx, (u_gid, v_gid) in enumerate(seg_pairs):
            if way_is_catwalk:
                seg_catwalk = True
            elif total_way_len >= 50.0:
                win_len = seg_lens[seg_idx]
                win_dele = seg_deles[seg_idx]
                lo = seg_idx - 1
                hi = seg_idx + 1
                while win_len < 50.0 and (lo >= 0 or hi < m_segs):
                    if lo >= 0 and (hi >= m_segs or (seg_idx - lo) <= (hi - seg_idx)):
                        win_len += seg_lens[lo]
                        win_dele += seg_deles[lo]
                        lo -= 1
                    elif hi < m_segs:
                        win_len += seg_lens[hi]
                        win_dele += seg_deles[hi]
                        hi += 1
                seg_catwalk = win_len >= 50.0 and (win_dele / win_len) > -0.05
            else:
                seg_catwalk = False

            pn = nodes[u_gid - 1]
            cn = nodes[v_gid - 1]
            dist = seg_lens[seg_idx]
            spd = _piste_speed_mps(diff, seg_catwalk)
            eid1 = add_edge(
                u_gid,
                v_gid,
                logical_id,
                "RUN",
                name,
                piste_ref,
                diff,
                dist / spd,
                [(pn.lon, pn.lat), (cn.lon, cn.lat)],
                is_catwalk=seg_catwalk,
                is_mogul=way_is_mogul,
                is_gladed=way_is_gladed,
            )
            if way_allows_wood_hop:
                wood_passable_eids.add(eid1)
            if way_non_planar:
                non_planar_eids.add(eid1)
            else:
                planar_run_layers[eid1] = way_layer
            if tags.get("oneway") == "no":
                eid2 = add_edge(
                    v_gid,
                    u_gid,
                    logical_id,
                    "RUN",
                    name,
                    piste_ref,
                    diff,
                    (dist / spd) * 1.5,
                    [(cn.lon, cn.lat), (pn.lon, pn.lat)],
                    is_catwalk=seg_catwalk,
                    is_mogul=way_is_mogul,
                    is_gladed=way_is_gladed,
                )
                if way_allows_wood_hop:
                    wood_passable_eids.add(eid2)
                if way_non_planar:
                    non_planar_eids.add(eid2)
                else:
                    planar_run_layers[eid2] = way_layer

        ski_features.append(
            {
                "type": "Feature",
                "properties": {
                    "layer_type": "runs",
                    "logical_entity_id": logical_id,
                    "name": raw_name,
                    "piste_ref": piste_ref,
                    "difficulty": diff,
                },
                "geometry": {"type": "LineString", "coordinates": coords_full},
            }
        )

    # 2b. Split planar 2D piste crossings (grouped by effective_layer, excluding bridge/tunnel)
    edges_by_layer: dict[int, list[int]] = {}
    for eid, lyr in planar_run_layers.items():
        edges_by_layer.setdefault(lyr, []).append(eid)

    splits_by_eid: dict[int, list[tuple[float, int]]] = {}  # eid -> [(frac, junction_nid), ...]
    for lyr, eids in edges_by_layer.items():
        if len(eids) < 2:
            continue
        junction_by_coord: dict[tuple[float, float], int] = {}
        for eid in eids:
            e = edges[eid - 1]
            for nid in (e.from_node, e.to_node):
                n = nodes[nid - 1]
                junction_by_coord.setdefault((round(n.lon, 7), round(n.lat, 7)), nid)
        lines = [wkb.loads(edges[eid - 1].geom_wkb) for eid in eids]
        tree = STRtree(lines)
        for idx_a, eid_a in enumerate(eids):
            ea = edges[eid_a - 1]
            la = lines[idx_a]
            for idx_b in tree.query(la):
                if idx_b <= idx_a:
                    continue
                eid_b = eids[idx_b]
                eb = edges[eid_b - 1]
                if ea.logical_entity_id == eb.logical_entity_id:
                    continue
                if {ea.from_node, ea.to_node} & {eb.from_node, eb.to_node}:
                    continue
                lb = lines[idx_b]
                if not la.intersects(lb):
                    continue
                inter = la.intersection(lb)
                pts = [inter] if isinstance(inter, Point) else (list(inter.geoms) if hasattr(inter, "geoms") else [])
                for pt in pts:
                    if not isinstance(pt, Point):
                        continue
                    fa = la.line_locate_point(pt, normalized=True)
                    fb = lb.line_locate_point(pt, normalized=True)
                    key = (round(pt.x, 7), round(pt.y, 7))
                    if fa <= 0.01:
                        jnid = ea.from_node
                        junction_by_coord.setdefault(key, jnid)
                    elif fa >= 0.99:
                        jnid = ea.to_node
                        junction_by_coord.setdefault(key, jnid)
                    elif fb <= 0.01:
                        jnid = eb.from_node
                        junction_by_coord.setdefault(key, jnid)
                    elif fb >= 0.99:
                        jnid = eb.to_node
                        junction_by_coord.setdefault(key, jnid)
                    elif key in junction_by_coord:
                        jnid = junction_by_coord[key]
                    else:
                        jnid = add_node(pt.y, pt.x, "PISTE")
                        junction_by_coord[key] = jnid
                        piste_nodes_list.append(jnid)
                    if 0.01 < fa < 0.99:
                        splits_by_eid.setdefault(eid_a, []).append((fa, jnid))
                    if 0.01 < fb < 0.99:
                        splits_by_eid.setdefault(eid_b, []).append((fb, jnid))
                    if eid_a in wood_passable_eids or eid_b in wood_passable_eids:
                        wood_passable_nodes.add(jnid)

    if splits_by_eid:
        new_edges: list[EdgeRec] = []
        for e in edges:
            if e.edge_id not in splits_by_eid:
                new_edges.append(e)
                continue
            dedup_splits: dict[int, float] = {}
            for frac, jnid in splits_by_eid[e.edge_id]:
                if jnid not in (e.from_node, e.to_node) and jnid not in dedup_splits:
                    dedup_splits[jnid] = frac
            pts_list = sorted(((frac, jnid) for jnid, frac in dedup_splits.items()), key=lambda x: x[0])
            chain = [e.from_node] + [jnid for _, jnid in pts_list] + [e.to_node]
            total_len = max(e.length_m, 1.0)
            for k in range(len(chain) - 1):
                u_id, v_id = chain[k], chain[k + 1]
                if u_id == v_id:
                    continue
                nu, nv = nodes[u_id - 1], nodes[v_id - 1]
                seg_len = max(0.5, haversine_m(nu.lat, nu.lon, nv.lat, nv.lon))
                seg_dur = max(0.05, e.base_duration_s * (seg_len / total_len))
                eid_new = next_edge_id
                next_edge_id += 1
                new_edges.append(
                    EdgeRec(
                        edge_id=eid_new,
                        from_node=u_id,
                        to_node=v_id,
                        logical_entity_id=e.logical_entity_id,
                        edge_kind=e.edge_kind,
                        name=e.name,
                        piste_ref=e.piste_ref,
                        difficulty=e.difficulty,
                        base_duration_s=round(seg_dur, 2),
                        length_m=round(seg_len, 2),
                        ele_delta_m=round(nv.ele_m - nu.ele_m, 2),
                        avg_grade=round((nv.ele_m - nu.ele_m) / max(seg_len, 1.0), 4),
                        is_catwalk=e.is_catwalk,
                        is_surface_lift=e.is_surface_lift,
                        allow_download=e.allow_download,
                        geom_wkb=wkb.dumps(LineString([(nu.lon, nu.lat), (nv.lon, nv.lat)])),
                        is_mogul=e.is_mogul,
                        is_gladed=e.is_gladed,
                    )
                )
        edges = new_edges

    # 3. Process Aerialways (Station Gadget: Ground -> Cabin -> Cabin -> Ground + LIFT_STAY_ON)
    lift_ground_nodes: list[int] = []
    ground_can_board: set[int] = set()
    ground_can_alight: set[int] = set()
    ground_is_summit_only: set[int] = set()
    # osm_node_id -> [(c_in, c_out, atype, family_prefix, can_in, can_out, allow_dl), ...]
    station_osm_to_cabins: dict[int, list[tuple[int, int, str, str, bool, bool, bool]]] = {}
    aerialways: list[tuple[OsmWay, dict[str, str]]] = [
        (w, way_tags_by_id[w.osm_id])
        for w in osm_data.ways.values()
        if way_tags_by_id[w.osm_id].get("aerialway") in LIFT_SPEED_MPS
        or way_tags_by_id[w.osm_id].get("aerialway") in ("station", "drag_lift")
    ]

    for way, tags in aerialways:
        atype = tags.get("aerialway", "chair_lift")
        if atype == "station":
            continue

        valid_nds = [nid for nid in way.nd_refs if nid in osm_data.nodes]
        if len(valid_nds) < 2:
            continue

        logical_id = f"lift:{way.osm_id}"
        name = tags.get("name", f"Lift {way.osm_id}")
        is_surface = atype in SURFACE_LIFT_TYPES
        allow_dl = tags.get("oneway") == "no" or patch_allow_dl.get(way.osm_id, False)

        # Always orient lifts uphill by DEM (some OSM aerialways are drawn top-to-bottom)
        n_start = osm_data.nodes[valid_nds[0]]
        n_end = osm_data.nodes[valid_nds[-1]]
        if sampler.sample(n_end.lat, n_end.lon) < sampler.sample(n_start.lat, n_start.lon):
            valid_nds = list(reversed(valid_nds))

        # Split ONLY at terminals & aerialway=station (never at pylons)
        station_indices = [0]
        for i in range(1, len(valid_nds) - 1):
            if node_tags_by_id.get(valid_nds[i], {}).get("aerialway") == "station":
                station_indices.append(i)
        station_indices.append(len(valid_nds) - 1)

        # Create Ground & Cabin nodes per station
        station_ground: list[int] = []
        station_cabin_in: list[int] = []
        station_cabin_out: list[int] = []
        for s_idx, nd_pos in enumerate(station_indices):
            osm_nid = valid_nds[nd_pos]
            onode = osm_data.nodes[osm_nid]
            g_id = add_node(onode.lat, onode.lon, "GROUND_STATION")
            c_in = add_node(onode.lat, onode.lon, "CABIN_STATION")
            station_ground.append(g_id)
            station_cabin_in.append(c_in)
            lift_ground_nodes.append(g_id)
            if 0 < s_idx < len(station_indices) - 1:
                ground_can_board.add(g_id)
                ground_can_alight.add(g_id)
                c_out = add_node(onode.lat, onode.lon, "CABIN_STATION")
                station_cabin_out.append(c_out)
                # Mid-station board/alight + LIFT_STAY_ON (15s, 0s queue wait)
                add_edge(g_id, c_out, logical_id, "LIFT_BOARD", name, "", "lift", 1.0, [(onode.lon, onode.lat), (onode.lon, onode.lat)], is_surface_lift=is_surface, allow_download=allow_dl)
                add_edge(c_in, g_id, logical_id, "LIFT_ALIGHT", name, "", "lift", 5.0, [(onode.lon, onode.lat), (onode.lon, onode.lat)], is_surface_lift=is_surface, allow_download=allow_dl)
                add_edge(c_in, c_out, logical_id, "LIFT_STAY_ON", name, "", "lift", 15.0, [(onode.lon, onode.lat), (onode.lon, onode.lat)], is_surface_lift=is_surface, allow_download=allow_dl)
                if allow_dl:
                    add_edge(g_id, c_in, logical_id, "LIFT_BOARD", name, "", "lift", 1.0, [(onode.lon, onode.lat), (onode.lon, onode.lat)], is_surface_lift=is_surface, allow_download=True)
                    add_edge(c_out, g_id, logical_id, "LIFT_ALIGHT", name, "", "lift", 5.0, [(onode.lon, onode.lat), (onode.lon, onode.lat)], is_surface_lift=is_surface, allow_download=True)
                    add_edge(c_out, c_in, logical_id, "LIFT_STAY_ON", name, "", "lift", 15.0, [(onode.lon, onode.lat), (onode.lon, onode.lat)], is_surface_lift=is_surface, allow_download=True)
                station_osm_to_cabins.setdefault(osm_nid, []).append(
                    (c_in, c_out, atype, _lift_family_prefix(name), True, True, allow_dl)
                )
            else:
                if s_idx == 0 or allow_dl:
                    ground_can_board.add(g_id)
                if s_idx == len(station_indices) - 1 or allow_dl:
                    ground_can_alight.add(g_id)
                if s_idx == len(station_indices) - 1:
                    ground_is_summit_only.add(g_id)
                station_cabin_out.append(c_in)
                add_edge(g_id, c_in, logical_id, "LIFT_BOARD", name, "", "lift", 1.0, [(onode.lon, onode.lat), (onode.lon, onode.lat)], is_surface_lift=is_surface, allow_download=allow_dl)
                add_edge(c_in, g_id, logical_id, "LIFT_ALIGHT", name, "", "lift", 5.0, [(onode.lon, onode.lat), (onode.lon, onode.lat)], is_surface_lift=is_surface, allow_download=allow_dl)
                can_in = s_idx > 0 or allow_dl
                can_out = s_idx < len(station_indices) - 1 or allow_dl
                station_osm_to_cabins.setdefault(osm_nid, []).append(
                    (c_in, c_in, atype, _lift_family_prefix(name), can_in, can_out, allow_dl)
                )

        # Connect Cabin(i)_out -> Cabin(i+1)_in
        speed = LIFT_SPEED_MPS.get(atype, 4.5)
        total_dur_s: float | None = _parse_duration_s(tags["aerialway:duration"]) if "aerialway:duration" in tags else None
        total_len = sum(
            haversine_m(
                osm_data.nodes[valid_nds[k]].lat,
                osm_data.nodes[valid_nds[k]].lon,
                osm_data.nodes[valid_nds[k + 1]].lat,
                osm_data.nodes[valid_nds[k + 1]].lon,
            )
            for k in range(len(valid_nds) - 1)
        )
        for s_idx in range(len(station_indices) - 1):
            i0 = station_indices[s_idx]
            i1 = station_indices[s_idx + 1]
            seg_coords = [(osm_data.nodes[nid].lon, osm_data.nodes[nid].lat) for nid in valid_nds[i0 : i1 + 1]]
            seg_len = sum(
                haversine_m(seg_coords[k][1], seg_coords[k][0], seg_coords[k + 1][1], seg_coords[k + 1][0])
                for k in range(len(seg_coords) - 1)
            )
            dur = (total_dur_s * (seg_len / max(total_len, 1.0))) if total_dur_s else (seg_len / speed)
            c_from = station_cabin_out[s_idx]
            c_to = station_cabin_in[s_idx + 1]
            ele_from = nodes[c_from - 1].ele_m
            ele_to = nodes[c_to - 1].ele_m
            fwd_dur = dur * 3.0 if (allow_dl and ele_to < ele_from - 5.0) else dur
            add_edge(c_from, c_to, logical_id, "LIFT_RIDE", name, "", "lift", fwd_dur, seg_coords, is_surface_lift=is_surface, allow_download=allow_dl)
            if allow_dl:
                rev_dur = dur * 3.0 if ele_from < ele_to - 5.0 else dur
                add_edge(c_to, c_from, logical_id, "LIFT_RIDE", name, "", "lift", rev_dur, list(reversed(seg_coords)), is_surface_lift=is_surface, allow_download=True)

        full_coords = [(osm_data.nodes[nid].lon, osm_data.nodes[nid].lat) for nid in valid_nds]
        ski_features.append(
            {
                "type": "Feature",
                "properties": {
                    "layer_type": "lifts",
                    "logical_entity_id": logical_id,
                    "name": tags.get("name", ""),
                    "aerialway": atype,
                },
                "geometry": {"type": "LineString", "coordinates": full_coords},
            }
        )

    # Link consecutive lift legs sharing an aerialway=station node ONLY when same lift family & type
    for osm_nid, cabins in station_osm_to_cabins.items():
        if len(cabins) >= 2:
            onode = osm_data.nodes[osm_nid]
            for i in range(len(cabins)):
                for j in range(i + 1, len(cabins)):
                    c1_in, c1_out, t1, f1, in1, out1, dl1 = cabins[i]
                    c2_in, c2_out, t2, f2, in2, out2, dl2 = cabins[j]
                    if t1 == t2 and f1 and f1 == f2:
                        is_surf = t1 in SURFACE_LIFT_TYPES
                        if in1 and out2:
                            add_edge(
                                c1_in,
                                c2_out,
                                f"lift_stay:{osm_nid}",
                                "LIFT_STAY_ON",
                                "Mid-Station",
                                "",
                                "lift",
                                15.0,
                                [(onode.lon, onode.lat), (onode.lon, onode.lat)],
                                is_surface_lift=is_surf,
                                allow_download=(dl1 and dl2),
                            )
                        if in2 and out1:
                            add_edge(
                                c2_in,
                                c1_out,
                                f"lift_stay:{osm_nid}",
                                "LIFT_STAY_ON",
                                "Mid-Station",
                                "",
                                "lift",
                                15.0,
                                [(onode.lon, onode.lat), (onode.lon, onode.lat)],
                                is_surface_lift=is_surf,
                                allow_download=(dl1 and dl2),
                            )

    def _crosses_cliff(c1: tuple[float, float], c2: tuple[float, float]) -> bool:
        if cliff_union is None or cliff_union.is_empty:
            return False
        return LineString([c1, c2]).intersects(cliff_union)

    # 3b. Ingest highway=footway as WALK_CONNECTOR edges
    footway_nodes: list[int] = []
    footway_osm_to_gid: dict[int, int] = {}
    footway_adj: dict[int, set[int]] = {}
    for way in osm_data.ways.values():
        if way_tags_by_id[way.osm_id].get("highway") != "footway":
            continue
        valid_nds = [nid for nid in way.nd_refs if nid in osm_data.nodes]
        if len(valid_nds) < 2:
            continue
        prev_fg: int | None = None
        for osm_nid in valid_nds:
            onode = osm_data.nodes[osm_nid]
            if osm_nid in footway_osm_to_gid:
                fg = footway_osm_to_gid[osm_nid]
            else:
                fg = add_node(onode.lat, onode.lon, "PISTE")
                footway_osm_to_gid[osm_nid] = fg
                footway_nodes.append(fg)
                footway_adj[fg] = set()
            if prev_fg is not None and prev_fg != fg:
                pn, cn = nodes[prev_fg - 1], nodes[fg - 1]
                if not _crosses_cliff((pn.lon, pn.lat), (cn.lon, cn.lat)):
                    d = haversine_m(pn.lat, pn.lon, cn.lat, cn.lon)
                    add_edge(prev_fg, fg, f"footway:{way.osm_id}", "WALK_CONNECTOR", "Footway", "", "walk", max(0.05, d / 1.2), [(pn.lon, pn.lat), (cn.lon, cn.lat)])
                    add_edge(fg, prev_fg, f"footway:{way.osm_id}", "WALK_CONNECTOR", "Footway", "", "walk", max(0.05, d / 1.2), [(cn.lon, cn.lat), (pn.lon, pn.lat)])
                    footway_adj[prev_fg].add(fg)
                    footway_adj[fg].add(prev_fg)
            prev_fg = fg

    # Partition footway network into connected components and keep only endpoints,
    # junctions (degree != 2), or one anchor per closed degree-2 loop for snapping.
    footway_comp_of: dict[int, int] = {}
    footway_comp_nodes: dict[int, list[int]] = {}
    footway_anchor_nodes: list[int] = []
    fw_comp_id = 0
    for fg in footway_nodes:
        if fg in footway_comp_of:
            continue
        fw_comp_id += 1
        comp_nodes: list[int] = []
        stack = [fg]
        footway_comp_of[fg] = fw_comp_id
        while stack:
            cur = stack.pop()
            comp_nodes.append(cur)
            for nxt in footway_adj.get(cur, ()):
                if nxt not in footway_comp_of:
                    footway_comp_of[nxt] = fw_comp_id
                    stack.append(nxt)
        footway_comp_nodes[fw_comp_id] = comp_nodes
        anchors = [nid for nid in comp_nodes if len(footway_adj.get(nid, ())) != 2]
        if not anchors and comp_nodes:
            anchors = [min(comp_nodes)]
        footway_anchor_nodes.extend(anchors)

    def _in_bbox(lat: float, lon: float) -> bool:
        if bbox is None:
            return True
        return bbox[0] <= lon <= bbox[2] and bbox[1] <= lat <= bbox[3]

    # 3c. Collect & deduplicate POIs early so Tier-1/2 lodges/restaurants join HUB_PLAZA clustering
    pending_pois: list[dict] = []

    def _queue_poi(
        lat: float,
        lon: float,
        name: str,
        label_name: str,
        db_cat: str,
        logical_id: str,
        tier: int,
        kind: str,
        ele_m: int,
        is_peak: bool = False,
    ) -> None:
        is_hub_poi = (
            not is_peak
            and tier in (1, 2)
            and db_cat in ("lodge", "restaurant", "cafe", "hotel")
        )
        pending_pois.append(
            {
                "lat": lat,
                "lon": lon,
                "ele_m_float": round(sampler.sample(lat, lon), 2),
                "name": name,
                "label_name": label_name,
                "db_cat": db_cat,
                "logical_id": logical_id,
                "tier": tier,
                "kind": kind,
                "ele_m": ele_m,
                "norm_name": name.strip().lower(),
                "is_peak": is_peak,
                "is_hub_poi": is_hub_poi,
            }
        )

    for onode in osm_data.nodes.values():
        if not _in_bbox(onode.lat, onode.lon):
            continue
        ntags = node_tags_by_id[onode.osm_id]
        cat = ntags.get("amenity") or ntags.get("tourism") or ntags.get("aerialway")
        if cat in ("toilets", "restaurant", "cafe", "parking", "information", "alpine_hut", "chalet", "station"):
            raw_name = ntags.get("name", "").strip()
            if cat == "station" and (not raw_name or raw_name.lower() in ("station", "lift station")):
                continue
            name = raw_name or cat.replace("_", " ").title()
            poi_label_name = raw_name if cat in ("station", "information") else name
            tier, kind = _classify_poi(
                cat,
                raw_name,
                is_peak=False,
                is_lodge_candidate=(cat in ("restaurant", "cafe", "station", "alpine_hut", "chalet")),
            )
            db_cat = db_poi_category(cat, raw_name)
            ele_m = _parse_ele_m(ntags.get("ele"), sampler, onode.lat, onode.lon)
            _queue_poi(onode.lat, onode.lon, name, poi_label_name, db_cat, f"poi:{onode.osm_id}", tier, kind, ele_m)
        elif ntags.get("natural") == "peak":
            raw_name = ntags.get("name", "").strip()
            if not raw_name:
                continue
            ele_m = _parse_ele_m(ntags.get("ele"), sampler, onode.lat, onode.lon)
            _queue_poi(onode.lat, onode.lon, raw_name, raw_name, "peak", f"poi:{onode.osm_id}", 1, "peak", ele_m, is_peak=True)

    for way in osm_data.ways.values():
        wtags = way_tags_by_id[way.osm_id]
        cat = wtags.get("amenity") or wtags.get("tourism") or wtags.get("aerialway")
        is_std = cat in ("toilets", "restaurant", "cafe", "parking", "information", "alpine_hut", "chalet", "station")
        raw_name = wtags.get("name", "").strip()
        is_named_bldg = "building" in wtags and raw_name != ""
        if not is_std and not is_named_bldg:
            continue
        if cat == "station" and (not raw_name or raw_name.lower() in ("station", "lift station")):
            continue
        pts = [(osm_data.nodes[nid].lon, osm_data.nodes[nid].lat) for nid in way.nd_refs if nid in osm_data.nodes]
        if len(pts) < 4 or pts[0] != pts[-1]:
            continue
        poly = Polygon(pts)
        if not poly.is_valid:
            poly = make_valid(poly)
        polys = _extract_polygons(poly)
        if not polys:
            continue
        main_poly = max(polys, key=lambda p: p.area)
        rp = main_poly.representative_point()
        lat, lon = rp.y, rp.x
        if not _in_bbox(lat, lon):
            continue
        area_m2 = _poly_area_m2(pts)

        eff_cat = cat or "building"
        name = raw_name or eff_cat.replace("_", " ").title()
        poi_label_name = raw_name if eff_cat in ("station", "information") else name
        tier, kind = _classify_poi(
            eff_cat,
            raw_name,
            is_peak=False,
            is_lodge_candidate=(is_named_bldg or eff_cat in ("restaurant", "cafe", "station")),
            area_m2=area_m2,
        )
        if not is_std and tier == 3:
            continue
        db_cat = db_poi_category(eff_cat, raw_name)

        norm = name.strip().lower()
        dup = None
        for existing in pending_pois:
            if existing["norm_name"] == norm and haversine_m(lat, lon, existing["lat"], existing["lon"]) <= 60.0:
                dup = existing
                break
        if dup is not None:
            if tier < dup["tier"]:
                dup["tier"] = tier
                dup["kind"] = kind
            if db_cat == "lodge" and dup["db_cat"] != "lodge":
                dup["db_cat"] = "lodge"
            dup["is_hub_poi"] = (
                not dup["is_peak"]
                and dup["tier"] in (1, 2)
                and dup["db_cat"] in ("lodge", "restaurant", "cafe", "hotel")
            )
            continue

        ele_m = _parse_ele_m(wtags.get("ele"), sampler, lat, lon)
        _queue_poi(lat, lon, name, poi_label_name, db_cat, f"poi:way:{way.osm_id}", tier, kind, ele_m)

    # Precompute piste entity index, directed/undirected piste adjacency & degree for 4b/4c
    piste_entities_by_node: dict[int, set[str]] = {}
    piste_adj_dist: dict[int, list[tuple[int, float]]] = {}
    piste_out_adj_dist: dict[int, list[tuple[int, float]]] = {}
    piste_in_deg: dict[int, int] = {}
    piste_out_deg: dict[int, int] = {}
    for e in edges:
        if e.edge_kind in ("RUN", "BOWL_EDGE"):
            piste_entities_by_node.setdefault(e.from_node, set()).add(e.logical_entity_id)
            piste_entities_by_node.setdefault(e.to_node, set()).add(e.logical_entity_id)
            piste_adj_dist.setdefault(e.from_node, []).append((e.to_node, e.length_m))
            piste_adj_dist.setdefault(e.to_node, []).append((e.from_node, e.length_m))
            piste_out_adj_dist.setdefault(e.from_node, []).append((e.to_node, e.length_m))
            piste_out_deg[e.from_node] = piste_out_deg.get(e.from_node, 0) + 1
            piste_in_deg[e.to_node] = piste_in_deg.get(e.to_node, 0) + 1

    # 4a. HUB_PLAZA clustering (GROUND_STATIONs + Tier-1/2 lodge/chalet/restaurant POIs + footway networks)
    hub_plaza_nodes: list[int] = []
    poi_cluster_hub: dict[int, int] = {}

    primary_hub_items: list[dict] = []
    for g_id in lift_ground_nodes:
        gn = nodes[g_id - 1]
        primary_hub_items.append(
            {
                "kind": "station",
                "node_id": g_id,
                "lat": gn.lat,
                "lon": gn.lon,
                "ele_m": gn.ele_m,
            }
        )
    for poi_idx, p in enumerate(pending_pois):
        if p["is_hub_poi"]:
            primary_hub_items.append(
                {
                    "kind": "poi",
                    "poi_idx": poi_idx,
                    "lat": p["lat"],
                    "lon": p["lon"],
                    "ele_m": p["ele_m_float"],
                }
            )

    assigned_primary: set[int] = set()
    hub_units: list[dict] = []  # each unit: {"cluster_id": int | None, "hub_node": int | None, "stations": list[int], "pois": list[int], "fw_nodes": list[int]}
    station_to_unit_idx: dict[int, int] = {}
    next_cluster_id = 1

    for idx_seed, seed in enumerate(primary_hub_items):
        if idx_seed in assigned_primary:
            continue
        assigned_primary.add(idx_seed)
        members = [seed]
        while True:
            c_lat = sum(m["lat"] for m in members) / len(members)
            c_lon = sum(m["lon"] for m in members) / len(members)
            c_ele_cur = sum(m["ele_m"] for m in members) / len(members)
            best_cand: tuple[float, int] | None = None
            for idx_cand, cand in enumerate(primary_hub_items):
                if idx_cand in assigned_primary:
                    continue
                d_cent = haversine_m(cand["lat"], cand["lon"], c_lat, c_lon)
                if d_cent > 160.0 or abs(cand["ele_m"] - c_ele_cur) > 8.0:
                    continue
                if any(
                    haversine_m(cand["lat"], cand["lon"], m["lat"], m["lon"]) > 240.0
                    or _crosses_cliff((cand["lon"], cand["lat"]), (m["lon"], m["lat"]))
                    for m in members
                ):
                    continue
                # Ensure existing members stay within <= 160m and <= 8.0m vertical of updated centroid
                n_cnt = len(members) + 1
                new_lat = (c_lat * len(members) + cand["lat"]) / n_cnt
                new_lon = (c_lon * len(members) + cand["lon"]) / n_cnt
                new_ele = (c_ele_cur * len(members) + cand["ele_m"]) / n_cnt
                if any(
                    haversine_m(m["lat"], m["lon"], new_lat, new_lon) > 160.0
                    or abs(m["ele_m"] - new_ele) > 8.0
                    for m in members
                ):
                    continue
                if haversine_m(cand["lat"], cand["lon"], new_lat, new_lon) > 160.0 or abs(cand["ele_m"] - new_ele) > 8.0:
                    continue
                if best_cand is None or d_cent < best_cand[0]:
                    best_cand = (d_cent, idx_cand)
            if best_cand is None:
                break
            assigned_primary.add(best_cand[1])
            members.append(primary_hub_items[best_cand[1]])

        cluster_stations = [m["node_id"] for m in members if m["kind"] == "station"]
        cluster_pois = [m["poi_idx"] for m in members if m["kind"] == "poi"]
        if not cluster_stations:
            continue

        c_lat = sum(m["lat"] for m in members) / len(members)
        c_lon = sum(m["lon"] for m in members) / len(members)
        if any(
            _crosses_cliff((c_lon, c_lat), (m["lon"], m["lat"]))
            for m in members
        ):
            first_stn = nodes[cluster_stations[0] - 1]
            c_lat, c_lon = first_stn.lat, first_stn.lon
        c_ele = round(sampler.sample(c_lat, c_lon), 2)

        # Attach nearest node per footway component within <= 140m, <= 8m vertical, cliff-free
        attached_fw: list[int] = []
        for cid, comp_nids in footway_comp_nodes.items():
            best_fw: tuple[float, int] | None = None
            for fw_nid in comp_nids:
                fn = nodes[fw_nid - 1]
                if fw_nid in non_planar_nodes:
                    continue
                d_fw = haversine_m(c_lat, c_lon, fn.lat, fn.lon)
                if d_fw <= 140.0 and abs(fn.ele_m - c_ele) <= 8.0 and not _crosses_cliff((c_lon, c_lat), (fn.lon, fn.lat)):
                    if best_fw is None or d_fw < best_fw[0]:
                        best_fw = (d_fw, fw_nid)
            if best_fw is not None:
                attached_fw.append(best_fw[1])

        if len(cluster_stations) + len(cluster_pois) + len(attached_fw) >= 2:
            cid_num = next_cluster_id
            next_cluster_id += 1
            h_id = add_node(c_lat, c_lon, "HUB_PLAZA")
            hub_plaza_nodes.append(h_id)
            plaza_lid = f"plaza:{cid_num}"
            hn = nodes[h_id - 1]
            for g_id in cluster_stations:
                gn = nodes[g_id - 1]
                d = haversine_m(hn.lat, hn.lon, gn.lat, gn.lon)
                dur = max(0.05, d / 1.2)
                add_edge(h_id, g_id, plaza_lid, "WALK_CONNECTOR", "Plaza", "", "walk", dur, [(hn.lon, hn.lat), (gn.lon, gn.lat)])
                add_edge(g_id, h_id, plaza_lid, "WALK_CONNECTOR", "Plaza", "", "walk", dur, [(gn.lon, gn.lat), (hn.lon, hn.lat)])
            for fw_nid in attached_fw:
                fn = nodes[fw_nid - 1]
                d = haversine_m(hn.lat, hn.lon, fn.lat, fn.lon)
                dur = max(0.05, d / 1.2)
                add_edge(h_id, fw_nid, plaza_lid, "WALK_CONNECTOR", "Plaza", "", "walk", dur, [(hn.lon, hn.lat), (fn.lon, fn.lat)])
                add_edge(fw_nid, h_id, plaza_lid, "WALK_CONNECTOR", "Plaza", "", "walk", dur, [(fn.lon, fn.lat), (hn.lon, hn.lat)])
            for p_idx in cluster_pois:
                poi_cluster_hub[p_idx] = h_id
            unit_idx = len(hub_units)
            hub_units.append(
                {
                    "cluster_id": cid_num,
                    "hub_node": h_id,
                    "anchors": [h_id] + cluster_stations,
                    "stations": cluster_stations,
                    "fw_nodes": attached_fw,
                }
            )
            for g_id in cluster_stations:
                station_to_unit_idx[g_id] = unit_idx
        else:
            unit_idx = len(hub_units)
            g_id = cluster_stations[0]
            hub_units.append(
                {
                    "cluster_id": None,
                    "hub_node": None,
                    "anchors": [g_id],
                    "stations": [g_id],
                    "fw_nodes": [],
                }
            )
            station_to_unit_idx[g_id] = unit_idx

    # 4b. Portal-only walk:* snapping (<= 120m, at most 1 entry + 1 exit portal per (hub_unit, logical_entity_id, directionRole))
    planar_pistes = [nid for nid in set(piste_nodes_list) if nid not in non_planar_nodes]
    piste_tree = (
        STRtree([Point(nodes[nid - 1].lon, nodes[nid - 1].lat) for nid in planar_pistes])
        if planar_pistes
        else None
    )
    emitted_walk_pairs: set[tuple[int, int]] = set()
    if piste_tree is not None and hub_units:
        lat_buf_120 = 0.00120  # ~133m latitude pad, refined by exact haversine <= 120.0m
        for unit in hub_units:
            best_into: dict[str, tuple[float, int, int]] = {}  # lid -> (dist, p_nid, anchor_nid)
            best_out: dict[str, tuple[float, int, int]] = {}   # lid -> (dist, anchor_nid, p_nid)
            for anchor_nid in unit["anchors"]:
                an = nodes[anchor_nid - 1]
                lon_buf = lat_buf_120 / max(math.cos(math.radians(an.lat)), 0.2)
                for idx_t in piste_tree.query(box(an.lon - lon_buf, an.lat - lat_buf_120, an.lon + lon_buf, an.lat + lat_buf_120)):
                    p_nid = planar_pistes[idx_t]
                    pn = nodes[p_nid - 1]
                    d = haversine_m(an.lat, an.lon, pn.lat, pn.lon)
                    if (
                        d > 120.0
                        or _crosses_cliff((an.lon, an.lat), (pn.lon, pn.lat))
                        or _crosses_wood((an.lon, an.lat), (pn.lon, pn.lat), anchor_nid, p_nid)
                    ):
                        continue
                    eff_d = max(d, 5.0)
                    de_into = an.ele_m - pn.ele_m
                    ok_into = (-8.0 <= de_into <= 3.5) and (abs(de_into) / eff_d <= 0.12)
                    de_out = pn.ele_m - an.ele_m
                    min_de_out = -35.0 if anchor_nid in ground_can_alight else -8.0
                    ok_out = (min_de_out <= de_out <= 2.5) and (de_out / eff_d <= 0.06)
                    if not ok_into and not ok_out:
                        continue
                    for lid in piste_entities_by_node.get(p_nid, ()):
                        if ok_into:
                            cur = best_into.get(lid)
                            if cur is None or d < cur[0]:
                                best_into[lid] = (d, p_nid, anchor_nid)
                        if ok_out:
                            cur = best_out.get(lid)
                            if cur is None or d < cur[0]:
                                best_out[lid] = (d, anchor_nid, p_nid)

            for d, p_nid, anchor_nid in best_into.values():
                if (p_nid, anchor_nid) not in emitted_walk_pairs:
                    emitted_walk_pairs.add((p_nid, anchor_nid))
                    pn, an = nodes[p_nid - 1], nodes[anchor_nid - 1]
                    add_edge(p_nid, anchor_nid, f"walk:{p_nid}-{anchor_nid}", "WALK_CONNECTOR", "Lift Plaza", "", "walk", max(0.05, d / 1.2), [(pn.lon, pn.lat), (an.lon, an.lat)])
            for d, anchor_nid, p_nid in best_out.values():
                if (anchor_nid, p_nid) not in emitted_walk_pairs:
                    emitted_walk_pairs.add((anchor_nid, p_nid))
                    an, pn = nodes[anchor_nid - 1], nodes[p_nid - 1]
                    add_edge(anchor_nid, p_nid, f"walk:{anchor_nid}-{p_nid}", "WALK_CONNECTOR", "Lift Plaza", "", "walk", max(0.05, d / 1.2), [(an.lon, an.lat), (pn.lon, pn.lat)])

    # 4c. <=30m Endpoint-Only Piste & Footway-Anchor Snapping (no shared entity, no <=60m piste path, |dEle|<=2.5m & |grade|<=12%)
    def _piste_dists_within_60m(start_nid: int, directed: bool = False) -> dict[int, float]:
        adj_map = piste_out_adj_dist if directed else piste_adj_dist
        if start_nid not in adj_map:
            return {}
        dists: dict[int, float] = {start_nid: 0.0}
        pq: list[tuple[float, int]] = [(0.0, start_nid)]
        while pq:
            cur_d, u = heapq.heappop(pq)
            if cur_d > dists.get(u, float("inf")):
                continue
            for v, w in adj_map.get(u, ()):
                nd = cur_d + w
                if nd <= 60.0 and nd < dists.get(v, float("inf")):
                    dists[v] = nd
                    heapq.heappush(pq, (nd, v))
        return dists

    planar_surface = [nid for nid in set(piste_nodes_list + footway_nodes) if nid not in non_planar_nodes]
    snap_sources = [nid for nid in set(endpoint_nodes_list + footway_anchor_nodes) if nid not in non_planar_nodes]
    piste_dir_dists_cache: dict[int, dict[int, float]] = {}
    piste_undir_dists_cache: dict[int, dict[int, float]] = {}

    def _dir_dists_60(nid: int) -> dict[int, float]:
        res = piste_dir_dists_cache.get(nid)
        if res is None:
            res = _piste_dists_within_60m(nid, directed=True)
            piste_dir_dists_cache[nid] = res
        return res

    def _undir_dists_60(nid: int) -> dict[int, float]:
        res = piste_undir_dists_cache.get(nid)
        if res is None:
            res = _piste_dists_within_60m(nid, directed=False)
            piste_undir_dists_cache[nid] = res
        return res

    if planar_surface and snap_sources:
        target_pts = [Point(nodes[nid - 1].lon, nodes[nid - 1].lat) for nid in planar_surface]
        pt_tree = STRtree(target_pts)
        lat_buf = 0.00038  # ~42m search radius, scaled in lon by 1/cos(lat) and filtered by exact haversine <= 30.0m
        seen_pairs: set[tuple[int, int]] = set()
        for p1 in snap_sources:
            n1 = nodes[p1 - 1]
            p1_ents = piste_entities_by_node.get(p1)
            lon_buf = lat_buf / max(math.cos(math.radians(n1.lat)), 0.2)
            for idx_t in pt_tree.query(box(n1.lon - lon_buf, n1.lat - lat_buf, n1.lon + lon_buf, n1.lat + lat_buf)):
                p2 = planar_surface[idx_t]
                if p1 == p2:
                    continue
                if (
                    p1 in footway_comp_of
                    and p2 in footway_comp_of
                    and footway_comp_of[p1] == footway_comp_of[p2]
                ):
                    continue
                if p1_ents and (p1_ents & piste_entities_by_node.get(p2, set())):
                    continue
                pair = (min(p1, p2), max(p1, p2))
                if pair in seen_pairs:
                    continue
                seen_pairs.add(pair)
                n2 = nodes[p2 - 1]
                d = haversine_m(n1.lat, n1.lon, n2.lat, n2.lon)
                if d > 30.0:
                    continue
                de = abs(n2.ele_m - n1.ele_m)
                if de > 2.5 or (de / max(d, 5.0)) > 0.12:
                    continue
                if _crosses_cliff((n1.lon, n1.lat), (n2.lon, n2.lat)):
                    continue
                if _crosses_wood((n1.lon, n1.lat), (n2.lon, n2.lat), p1, p2):
                    continue
                undir_60 = _undir_dists_60(p1)
                dur = max(0.05, d / 1.0)
                if p2 not in undir_60:
                    add_edge(p1, p2, f"snap:{p1}-{p2}", "WALK_CONNECTOR", "Connector", "", "walk", dur, [(n1.lon, n1.lat), (n2.lon, n2.lat)])
                    add_edge(p2, p1, f"snap:{p2}-{p1}", "WALK_CONNECTOR", "Connector", "", "walk", dur, [(n2.lon, n2.lat), (n1.lon, n1.lat)])
                else:
                    # Do NOT block directed downstream snaps into orphaned trail starts (in_deg==0)
                    # or exits out of orphaned trail ends (out_deg==0).
                    if p2 not in _dir_dists_60(p1) and (
                        piste_in_deg.get(p2, 0) == 0 or piste_out_deg.get(p1, 0) == 0
                    ):
                        add_edge(p1, p2, f"snap:{p1}-{p2}", "WALK_CONNECTOR", "Connector", "", "walk", dur, [(n1.lon, n1.lat), (n2.lon, n2.lat)])
                    if p1 not in _dir_dists_60(p2) and (
                        piste_in_deg.get(p1, 0) == 0 or piste_out_deg.get(p2, 0) == 0
                    ):
                        add_edge(p2, p1, f"snap:{p2}-{p1}", "WALK_CONNECTOR", "Connector", "", "walk", dur, [(n2.lon, n2.lat), (n1.lon, n1.lat)])

    # 4d. Stranded-station safety fallback: check BFS over WALK_CONNECTOR edges so steep summit
    # stations (Crystal Rainier Express / Gondola / Chair 6) or valley-wall bases (Alpental Edelweiss)
    # still connect to at least one ski trail within <= 200m when strict bounds leave them stranded.
    if piste_tree is not None and lift_ground_nodes:
        walk_out_adj: dict[int, list[int]] = {}
        walk_in_adj: dict[int, list[int]] = {}
        piste_touch_out: set[int] = set()
        piste_touch_in: set[int] = set()
        for e in edges:
            if e.edge_kind == "WALK_CONNECTOR":
                walk_out_adj.setdefault(e.from_node, []).append(e.to_node)
                walk_in_adj.setdefault(e.to_node, []).append(e.from_node)
            elif e.edge_kind in ("RUN", "BOWL_EDGE"):
                piste_touch_out.add(e.from_node)
                piste_touch_in.add(e.to_node)

        def _can_reach_piste_out(start_g: int) -> bool:
            seen = {start_g}
            q = [start_g]
            while q:
                cur = q.pop()
                if cur in piste_touch_out:
                    return True
                for nxt in walk_out_adj.get(cur, ()):
                    if nxt not in seen:
                        seen.add(nxt)
                        q.append(nxt)
            return False

        def _can_reach_from_piste_in(target_g: int) -> bool:
            seen = {target_g}
            q = [target_g]
            while q:
                cur = q.pop()
                if cur in piste_touch_in:
                    return True
                for prev in walk_in_adj.get(cur, ()):
                    if prev not in seen:
                        seen.add(prev)
                        q.append(prev)
            return False

        for unit in hub_units:
            if any(g in ground_can_alight for g in unit["stations"]):
                if not any(_can_reach_piste_out(g) for g in unit["stations"] if g in ground_can_alight):
                    best_fb_out: tuple[float, float, int, int] | None = None
                    for g_id in unit["stations"]:
                        if g_id not in ground_can_alight:
                            continue
                        gn = nodes[g_id - 1]
                        lon_buf = 0.0020 / max(math.cos(math.radians(gn.lat)), 0.2)
                        for idx_t in piste_tree.query(box(gn.lon - lon_buf, gn.lat - 0.0020, gn.lon + lon_buf, gn.lat + 0.0020)):
                            p_nid = planar_pistes[idx_t]
                            if p_nid not in piste_touch_out:
                                continue
                            pn = nodes[p_nid - 1]
                            d = haversine_m(gn.lat, gn.lon, pn.lat, pn.lon)
                            if d <= 200.0 and not _crosses_cliff((gn.lon, gn.lat), (pn.lon, pn.lat)):
                                uphill = max(0.0, pn.ele_m - gn.ele_m)
                                wood_pen = 50000.0 if _crosses_wood((gn.lon, gn.lat), (pn.lon, pn.lat), g_id, p_nid) else 0.0
                                score = wood_pen + uphill * 20.0 + d
                                if best_fb_out is None or score < best_fb_out[0]:
                                    best_fb_out = (score, d, g_id, p_nid)
                    if best_fb_out is not None:
                        _, d, g_id, p_nid = best_fb_out
                        if (g_id, p_nid) not in emitted_walk_pairs:
                            emitted_walk_pairs.add((g_id, p_nid))
                            gn, pn = nodes[g_id - 1], nodes[p_nid - 1]
                            add_edge(g_id, p_nid, f"walk:{g_id}-{p_nid}", "WALK_CONNECTOR", "Lift Plaza", "", "walk", max(0.05, d / 1.2), [(gn.lon, gn.lat), (pn.lon, pn.lat)])
                            walk_out_adj.setdefault(g_id, []).append(p_nid)
                            walk_in_adj.setdefault(p_nid, []).append(g_id)

            if any(g in ground_can_board and g not in ground_is_summit_only for g in unit["stations"]):
                if not any(_can_reach_from_piste_in(g) for g in unit["stations"] if g in ground_can_board and g not in ground_is_summit_only):
                    best_fb_in: tuple[float, float, int, int] | None = None
                    for g_id in unit["stations"]:
                        if g_id not in ground_can_board or g_id in ground_is_summit_only:
                            continue
                        gn = nodes[g_id - 1]
                        lon_buf = 0.0020 / max(math.cos(math.radians(gn.lat)), 0.2)
                        for idx_t in piste_tree.query(box(gn.lon - lon_buf, gn.lat - 0.0020, gn.lon + lon_buf, gn.lat + 0.0020)):
                            p_nid = planar_pistes[idx_t]
                            if p_nid not in piste_touch_in:
                                continue
                            pn = nodes[p_nid - 1]
                            d = haversine_m(gn.lat, gn.lon, pn.lat, pn.lon)
                            if d <= 200.0 and not _crosses_cliff((pn.lon, pn.lat), (gn.lon, gn.lat)):
                                uphill = max(0.0, gn.ele_m - pn.ele_m)
                                wood_pen = 50000.0 if _crosses_wood((pn.lon, pn.lat), (gn.lon, gn.lat), p_nid, g_id) else 0.0
                                score = wood_pen + uphill * 20.0 + d
                                if best_fb_in is None or score < best_fb_in[0]:
                                    best_fb_in = (score, d, p_nid, g_id)
                    if best_fb_in is not None:
                        _, d, p_nid, g_id = best_fb_in
                        if (p_nid, g_id) not in emitted_walk_pairs:
                            emitted_walk_pairs.add((p_nid, g_id))
                            pn, gn = nodes[p_nid - 1], nodes[g_id - 1]
                            add_edge(p_nid, g_id, f"walk:{p_nid}-{g_id}", "WALK_CONNECTOR", "Lift Plaza", "", "walk", max(0.05, d / 1.2), [(pn.lon, pn.lat), (gn.lon, gn.lat)])
                            walk_out_adj.setdefault(p_nid, []).append(g_id)
                            walk_in_adj.setdefault(g_id, []).append(p_nid)

    # Compute main_scc; bridge any detached footway component via its single closest <=30m link
    def _compute_main_scc() -> set[int]:
        g_tmp = rx.PyDiGraph()
        id_map = {n.node_id: g_tmp.add_node(n.node_id) for n in nodes}
        for e in edges:
            g_tmp.add_edge(id_map[e.from_node], id_map[e.to_node], e.edge_id)
        comps = rx.strongly_connected_components(g_tmp)
        top_comp = set(max(comps, key=len)) if comps else set()
        return {nodes[i].node_id for i in range(len(nodes)) if id_map[nodes[i].node_id] in top_comp}

    main_scc_nids = _compute_main_scc()
    if footway_comp_of and main_scc_nids:
        fw_nodes_by_comp: dict[int, list[int]] = {}
        for fw_nid, cid in footway_comp_of.items():
            if fw_nid not in non_planar_nodes:
                fw_nodes_by_comp.setdefault(cid, []).append(fw_nid)
        while True:
            main_candidates = [nid for nid in main_scc_nids if nid not in non_planar_nodes and nodes[nid - 1].node_kind != "POI"]
            if not main_candidates:
                break
            main_tree = STRtree([Point(nodes[nid - 1].lon, nodes[nid - 1].lat) for nid in main_candidates])
            added_bridge = False
            for cid, comp_nids in fw_nodes_by_comp.items():
                if any(nid in main_scc_nids for nid in comp_nids):
                    continue
                best_bridge: tuple[float, int, int] | None = None
                for fnid in comp_nids:
                    n1 = nodes[fnid - 1]
                    lon_buf = 0.00038 / max(math.cos(math.radians(n1.lat)), 0.2)
                    for idx_t in main_tree.query(box(n1.lon - lon_buf, n1.lat - 0.00038, n1.lon + lon_buf, n1.lat + 0.00038)):
                        tnid = main_candidates[idx_t]
                        n2 = nodes[tnid - 1]
                        de = abs(n1.ele_m - n2.ele_m)
                        if de > 2.5:
                            continue
                        d = haversine_m(n1.lat, n1.lon, n2.lat, n2.lon)
                        if d <= 30.0 and (de / max(d, 5.0)) <= 0.12 and not _crosses_cliff((n1.lon, n1.lat), (n2.lon, n2.lat)) and not _crosses_wood((n1.lon, n1.lat), (n2.lon, n2.lat), fnid, tnid):
                            if best_bridge is None or d < best_bridge[0]:
                                best_bridge = (d, fnid, tnid)
                if best_bridge is not None:
                    d, fnid, tnid = best_bridge
                    n1, n2 = nodes[fnid - 1], nodes[tnid - 1]
                    dur = max(0.05, d / 1.0)
                    add_edge(fnid, tnid, f"snap:{fnid}-{tnid}", "WALK_CONNECTOR", "Connector", "", "walk", dur, [(n1.lon, n1.lat), (n2.lon, n2.lat)])
                    add_edge(tnid, fnid, f"snap:{tnid}-{fnid}", "WALK_CONNECTOR", "Connector", "", "walk", dur, [(n2.lon, n2.lat), (n1.lon, n1.lat)])
                    added_bridge = True
            if not added_bridge:
                break
            main_scc_nids = _compute_main_scc()

    # 4e. Repair main_scc across major ski/lift components where OSM gaps or steep exits
    # broke strong connectivity (e.g. Mt. Rose Northwest->Main Lodge Return, Mt. Bachelor Cirque,
    # Crystal Silver Basin/Lucky Shot, Mammoth Canyon/Eagle->Main, Snoqualmie Central/East).
    if main_scc_nids:
        routable_planar = [
            nid for nid in range(1, len(nodes) + 1)
            if nid not in non_planar_nodes and nodes[nid - 1].node_kind not in ("POI", "CABIN_STATION")
        ]
        if routable_planar:
            for _ in range(120):
                out_adj: dict[int, list[int]] = {}
                in_adj: dict[int, list[int]] = {}
                for e in edges:
                    out_adj.setdefault(e.from_node, []).append(e.to_node)
                    in_adj.setdefault(e.to_node, []).append(e.from_node)

                r_from_m = set(main_scc_nids)
                stk = list(main_scc_nids)
                while stk:
                    cur = stk.pop()
                    for nxt in out_adj.get(cur, ()):
                        if nxt not in r_from_m:
                            r_from_m.add(nxt)
                            stk.append(nxt)

                r_to_m = set(main_scc_nids)
                stk = list(main_scc_nids)
                while stk:
                    cur = stk.pop()
                    for prev in in_adj.get(cur, ()):
                        if prev not in r_to_m:
                            r_to_m.add(prev)
                            stk.append(prev)

                missing_stations = [g for g in lift_ground_nodes if g not in main_scc_nids]
                outside = {
                    nid for nid in routable_planar
                    if nid not in main_scc_nids
                }
                if not outside:
                    break

                # Identify major non-main_scc components (>= 8 nodes or containing a GROUND_STATION / BOWL_PORTAL)
                # Track both undirected outside components and directed (outside - r_from_m / outside - r_to_m)
                # components so one-way links into outside (e.g., Silver Fir <-> Lower Crossover <-> Summit East)
                # do not hide unreachable sub-basins.
                def _major_components(node_subset: set[int]) -> tuple[set[int], list[set[int]]]:
                    if not node_subset:
                        return set(), []
                    g_sub = rx.PyGraph()
                    s_map = {nid: g_sub.add_node(nid) for nid in node_subset}
                    for e in edges:
                        if e.from_node in s_map and e.to_node in s_map:
                            g_sub.add_edge(s_map[e.from_node], s_map[e.to_node], None)
                    maj_nodes: set[int] = set()
                    maj_comps: list[set[int]] = []
                    for comp in sorted(rx.connected_components(g_sub), key=len, reverse=True):
                        cnids = {g_sub.get_node_data(i) for i in comp}
                        has_stn = any(nodes[nid - 1].node_kind == "GROUND_STATION" for nid in cnids)
                        has_bowl = any(nodes[nid - 1].node_kind == "BOWL_PORTAL" for nid in cnids)
                        if has_stn or has_bowl or len(cnids) >= 8:
                            maj_nodes.update(cnids)
                            maj_comps.append(cnids)
                    return maj_nodes, maj_comps

                major_out_nodes, _ = _major_components(outside)
                if not major_out_nodes:
                    break
                _, in_missing_comps = _major_components(outside - r_from_m)
                _, out_missing_comps = _major_components(outside - r_to_m)

                def _find_best_bridge(
                    src_set: set[int],
                    dst_set: set[int],
                    require_major_outside: bool,
                    max_uphill_m: float = 2.5,
                    hub_max_d: float = 120.0,
                    piste_max_d: float = 45.0,
                ) -> tuple[tuple[int, int, int, float], int, int] | None:
                    src_cands = [
                        nid for nid in src_set
                        if nid not in non_planar_nodes
                        and nodes[nid - 1].node_kind not in ("POI", "CABIN_STATION")
                    ]
                    dst_cands = [
                        nid for nid in dst_set
                        if nid not in non_planar_nodes
                        and nodes[nid - 1].node_kind not in ("POI", "CABIN_STATION")
                    ]
                    if not src_cands or not dst_cands:
                        return None
                    dst_tree = STRtree([Point(nodes[nid - 1].lon, nodes[nid - 1].lat) for nid in dst_cands])
                    pad_deg = max(hub_max_d, piste_max_d) / 110540.0 + 0.0002
                    best_b: tuple[tuple[int, int, int, float], int, int] | None = None
                    for u_nid in src_cands:
                        nu = nodes[u_nid - 1]
                        u_ents = piste_entities_by_node.get(u_nid)
                        u_is_hub = nu.node_kind in ("GROUND_STATION", "HUB_PLAZA", "BOWL_PORTAL")
                        lon_buf = pad_deg / max(math.cos(math.radians(nu.lat)), 0.2)
                        for idx_t in dst_tree.query(box(nu.lon - lon_buf, nu.lat - pad_deg, nu.lon + lon_buf, nu.lat + pad_deg)):
                            v_nid = dst_cands[idx_t]
                            if u_nid == v_nid:
                                continue
                            if require_major_outside and (u_nid not in major_out_nodes and v_nid not in major_out_nodes):
                                continue
                            nv = nodes[v_nid - 1]
                            if v_nid in ground_is_summit_only and nv.ele_m - nu.ele_m > 2.5:
                                continue
                            v_is_hub = nv.node_kind in ("GROUND_STATION", "HUB_PLAZA", "BOWL_PORTAL")
                            max_d = hub_max_d if (u_is_hub or v_is_hub) else piste_max_d
                            d = haversine_m(nu.lat, nu.lon, nv.lat, nv.lon)
                            if d > max_d:
                                continue
                            de = nv.ele_m - nu.ele_m
                            if de > max_uphill_m:
                                continue
                            if u_ents and (u_ents & piste_entities_by_node.get(v_nid, set())):
                                continue
                            if _crosses_cliff((nu.lon, nu.lat), (nv.lon, nv.lat)):
                                continue
                            if _crosses_wood((nu.lon, nu.lat), (nv.lon, nv.lat), u_nid, v_nid):
                                continue
                            uphill_tier = 0 if de <= 2.5 else 1
                            steep_tier = 0 if abs(de) / max(d, 5.0) <= 0.12 else 1
                            hub_tier = 0 if (u_is_hub or v_is_hub) else 1
                            key = (uphill_tier, steep_tier, hub_tier, d + max(0.0, de) * 10.0)
                            if best_b is None or key < best_b[0]:
                                best_b = (key, u_nid, v_nid)
                    return best_b

                # 1. Bridge R_from_M -> R_to_M through a major outside component
                cand_bridge = _find_best_bridge(r_from_m, r_to_m, require_major_outside=True, max_uphill_m=2.5)
                if cand_bridge is None:
                    cand_bridge = _find_best_bridge(r_from_m, r_to_m, require_major_outside=True, max_uphill_m=8.0)
                if cand_bridge is None:
                    cand_bridge = _find_best_bridge(r_from_m, r_to_m, require_major_outside=True, max_uphill_m=2.5, hub_max_d=150.0, piste_max_d=45.0)
                if cand_bridge is not None:
                    _, u_nid, v_nid = cand_bridge
                    nu, nv = nodes[u_nid - 1], nodes[v_nid - 1]
                    d = haversine_m(nu.lat, nu.lon, nv.lat, nv.lon)
                    if nu.node_kind in ("GROUND_STATION", "HUB_PLAZA") or nv.node_kind in ("GROUND_STATION", "HUB_PLAZA"):
                        add_edge(u_nid, v_nid, f"walk:{u_nid}-{v_nid}", "WALK_CONNECTOR", "Lift Plaza", "", "walk", max(0.05, d / 1.2), [(nu.lon, nu.lat), (nv.lon, nv.lat)])
                    else:
                        add_edge(u_nid, v_nid, f"snap:{u_nid}-{v_nid}", "WALK_CONNECTOR", "Connector", "", "walk", max(0.05, d / 1.0), [(nu.lon, nu.lat), (nv.lon, nv.lat)])
                    main_scc_nids = _compute_main_scc()
                    continue

                # 2. Bridge detached major islands (Cirque Bowl, Silver Basin, Rampart, etc.) into R_from_M / R_to_M
                island_added = False
                for cnids in in_missing_comps:
                    b_in = _find_best_bridge(r_from_m, cnids, require_major_outside=False, max_uphill_m=2.5)
                    if b_in is None:
                        b_in = _find_best_bridge(r_from_m, cnids, require_major_outside=False, max_uphill_m=8.0)
                    if b_in is None and any(nodes[nid - 1].node_kind == "GROUND_STATION" for nid in cnids):
                        b_in = _find_best_bridge(r_from_m, cnids, require_major_outside=False, max_uphill_m=2.5, hub_max_d=150.0, piste_max_d=45.0)
                    if b_in is not None:
                        _, u_nid, v_nid = b_in
                        nu, nv = nodes[u_nid - 1], nodes[v_nid - 1]
                        d = haversine_m(nu.lat, nu.lon, nv.lat, nv.lon)
                        lid = f"walk:{u_nid}-{v_nid}" if (nu.node_kind in ("GROUND_STATION", "HUB_PLAZA") or nv.node_kind in ("GROUND_STATION", "HUB_PLAZA")) else f"snap:{u_nid}-{v_nid}"
                        nm = "Lift Plaza" if lid.startswith("walk:") else "Connector"
                        spd = 1.2 if lid.startswith("walk:") else 1.0
                        add_edge(u_nid, v_nid, lid, "WALK_CONNECTOR", nm, "", "walk", max(0.05, d / spd), [(nu.lon, nu.lat), (nv.lon, nv.lat)])
                        island_added = True
                        break
                if not island_added:
                    for cnids in out_missing_comps:
                        b_out = _find_best_bridge(cnids, r_to_m, require_major_outside=False, max_uphill_m=2.5)
                        if b_out is None:
                            b_out = _find_best_bridge(cnids, r_to_m, require_major_outside=False, max_uphill_m=8.0)
                        if b_out is None and any(nodes[nid - 1].node_kind == "GROUND_STATION" for nid in cnids):
                            b_out = _find_best_bridge(cnids, r_to_m, require_major_outside=False, max_uphill_m=2.5, hub_max_d=150.0, piste_max_d=45.0)
                        if b_out is not None:
                            _, u_nid, v_nid = b_out
                            nu, nv = nodes[u_nid - 1], nodes[v_nid - 1]
                            d = haversine_m(nu.lat, nu.lon, nv.lat, nv.lon)
                            lid = f"walk:{u_nid}-{v_nid}" if (nu.node_kind in ("GROUND_STATION", "HUB_PLAZA") or nv.node_kind in ("GROUND_STATION", "HUB_PLAZA")) else f"snap:{u_nid}-{v_nid}"
                            nm = "Lift Plaza" if lid.startswith("walk:") else "Connector"
                            spd = 1.2 if lid.startswith("walk:") else 1.0
                            add_edge(u_nid, v_nid, lid, "WALK_CONNECTOR", nm, "", "walk", max(0.05, d / spd), [(nu.lon, nu.lat), (nv.lon, nv.lat)])
                            island_added = True
                            break
                if not island_added:
                    # 3. Last-resort 2-hop rescue for stranded GROUND_STATIONs (e.g. Crystal Chair 6:top -> Upper Field -> Lucky Shot)
                    stranded_gs = [g for g in lift_ground_nodes if g in outside and g not in r_to_m]
                    if stranded_gs and piste_tree is not None:
                        near_gs_runs: set[int] = set()
                        for g_nid in stranded_gs:
                            gn = nodes[g_nid - 1]
                            lon_buf = 0.0016 / max(math.cos(math.radians(gn.lat)), 0.2)
                            for idx_t in piste_tree.query(box(gn.lon - lon_buf, gn.lat - 0.0016, gn.lon + lon_buf, gn.lat + 0.0016)):
                                p_nid = planar_pistes[idx_t]
                                if p_nid in outside and p_nid not in r_to_m:
                                    pn = nodes[p_nid - 1]
                                    if haversine_m(gn.lat, gn.lon, pn.lat, pn.lon) <= 140.0 and pn.ele_m - gn.ele_m <= 2.5:
                                        near_gs_runs.add(p_nid)
                        if near_gs_runs:
                            # Expand forward along existing edges in outside - r_to_m
                            stk_gs = list(near_gs_runs)
                            while stk_gs:
                                cur = stk_gs.pop()
                                for nxt in out_adj.get(cur, ()):
                                    if nxt in outside and nxt not in r_to_m and nxt not in near_gs_runs:
                                        near_gs_runs.add(nxt)
                                        stk_gs.append(nxt)
                            b_2hop = _find_best_bridge(near_gs_runs, r_to_m, require_major_outside=False, max_uphill_m=2.5, hub_max_d=120.0, piste_max_d=45.0)
                            if b_2hop is not None:
                                _, u_nid, v_nid = b_2hop
                                nu, nv = nodes[u_nid - 1], nodes[v_nid - 1]
                                d = haversine_m(nu.lat, nu.lon, nv.lat, nv.lon)
                                lid = f"walk:{u_nid}-{v_nid}" if (nu.node_kind in ("GROUND_STATION", "HUB_PLAZA") or nv.node_kind in ("GROUND_STATION", "HUB_PLAZA")) else f"snap:{u_nid}-{v_nid}"
                                nm = "Lift Plaza" if lid.startswith("walk:") else "Connector"
                                spd = 1.2 if lid.startswith("walk:") else 1.0
                                add_edge(u_nid, v_nid, lid, "WALK_CONNECTOR", nm, "", "walk", max(0.05, d / spd), [(nu.lon, nu.lat), (nv.lon, nv.lat)])
                                island_added = True
                if not island_added:
                    break
                main_scc_nids = _compute_main_scc()

    # 4f. Repair mid-mountain green/blue run dead-end sinks (0 out-degree) that sit within <=45m of another ski surface node
    # (e.g. Crystal Traverse ending 15.9m / -2.2m from Three Way Exit Chute).
    if planar_pistes:
        out_deg: dict[int, int] = {}
        in_easy_run: set[int] = set()
        for e in edges:
            out_deg[e.from_node] = out_deg.get(e.from_node, 0) + 1
            if e.edge_kind == "RUN" and e.difficulty in ("green", "blue"):
                in_easy_run.add(e.to_node)
        routable_eles_min = min(
            (n.ele_m for n in nodes if n.node_kind != "POI"),
            default=0.0,
        )
        easy_sinks = [
            nid for nid in in_easy_run
            if out_deg.get(nid, 0) == 0
            and nid not in non_planar_nodes
            and nodes[nid - 1].ele_m > routable_eles_min + 60.0
        ]
        if easy_sinks and piste_tree is not None:
            for sink_nid in easy_sinks:
                sn = nodes[sink_nid - 1]
                s_ents = piste_entities_by_node.get(sink_nid, set())
                lon_buf = 0.0006 / max(math.cos(math.radians(sn.lat)), 0.2)
                best_cont: tuple[float, int] | None = None
                for idx_t in piste_tree.query(box(sn.lon - lon_buf, sn.lat - 0.0006, sn.lon + lon_buf, sn.lat + 0.0006)):
                    cand_nid = planar_pistes[idx_t]
                    if cand_nid == sink_nid:
                        continue
                    if s_ents and (s_ents & piste_entities_by_node.get(cand_nid, set())):
                        continue
                    cn = nodes[cand_nid - 1]
                    d = haversine_m(sn.lat, sn.lon, cn.lat, cn.lon)
                    if d > 45.0:
                        continue
                    de = cn.ele_m - sn.ele_m
                    if de > 2.5 or abs(de) / max(d, 5.0) > 0.15:
                        continue
                    if _crosses_cliff((sn.lon, sn.lat), (cn.lon, cn.lat)):
                        continue
                    if _crosses_wood((sn.lon, sn.lat), (cn.lon, cn.lat), sink_nid, cand_nid):
                        continue
                    if best_cont is None or d < best_cont[0]:
                        best_cont = (d, cand_nid)
                if best_cont is not None:
                    d, cand_nid = best_cont
                    cn = nodes[cand_nid - 1]
                    add_edge(sink_nid, cand_nid, f"snap:{sink_nid}-{cand_nid}", "WALK_CONNECTOR", "Connector", "", "walk", max(0.05, d / 1.0), [(sn.lon, sn.lat), (cn.lon, cn.lat)])

    # 4g. Local-only synthetic ridge/canyon connectors + bounded downhill/flat gladed entry & exit connectors
    for p in patches or []:
        if p.osm_type != "synthetic":
            continue
        if p.from_osm_node is None or p.to_osm_node is None:
            raise ValueError(
                f"Synthetic patch '{p.patch_id}' missing from_osm_node or to_osm_node"
            )
        u_gid = piste_osm_node_to_graph_node.get(p.from_osm_node)
        v_gid = piste_osm_node_to_graph_node.get(p.to_osm_node)
        missing_eps = []
        if u_gid is None:
            missing_eps.append(f"from_osm_node={p.from_osm_node}")
        if v_gid is None:
            missing_eps.append(f"to_osm_node={p.to_osm_node}")
        if missing_eps:
            raise ValueError(
                f"Synthetic patch '{p.patch_id}' endpoint(s) {', '.join(missing_eps)} "
                "not found in piste_osm_node_to_graph_node"
            )
        if u_gid == v_gid:
            raise ValueError(
                f"Synthetic patch '{p.patch_id}' endpoints map to identical graph node {u_gid}"
            )
        nu, nv = nodes[u_gid - 1], nodes[v_gid - 1]
        if _crosses_cliff((nu.lon, nu.lat), (nv.lon, nv.lat)):
            continue
        d = haversine_m(nu.lat, nu.lon, nv.lat, nv.lon)
        spd = 1.2 if p.edge_kind == "WALK_CONNECTOR" else _piste_speed_mps(p.difficulty, p.is_catwalk)
        lid = p.logical_entity_id or f"snap:{u_gid}-{v_gid}"
        add_edge(
            u_gid,
            v_gid,
            lid,
            p.edge_kind,
            p.name or "Connector",
            "",
            p.difficulty,
            d / spd,
            [(nu.lon, nu.lat), (nv.lon, nv.lat)],
            is_catwalk=p.is_catwalk,
            is_mogul=p.is_mogul,
            is_gladed=p.is_gladed,
        )
        if p.is_gladed:
            wood_passable_nodes.add(u_gid)
            wood_passable_nodes.add(v_gid)

    main_scc_nids = _compute_main_scc()
    if main_scc_nids:
        def _split_edge_in_place(edge_list: list[EdgeRec], target_edge: EdgeRec, lat: float, lon: float) -> tuple[int, list[EdgeRec]]:
            nonlocal next_edge_id
            j_nid = add_node(lat, lon, "PISTE")
            jn = nodes[j_nid - 1]
            if target_edge.from_node in wood_passable_nodes or target_edge.to_node in wood_passable_nodes or target_edge.is_gladed:
                wood_passable_nodes.add(j_nid)
            nu = nodes[target_edge.from_node - 1]
            nv = nodes[target_edge.to_node - 1]
            total_len = max(target_edge.length_m, 1.0)
            len1 = max(0.5, haversine_m(nu.lat, nu.lon, jn.lat, jn.lon))
            len2 = max(0.5, haversine_m(jn.lat, jn.lon, nv.lat, nv.lon))
            dur1 = max(0.05, target_edge.base_duration_s * (len1 / total_len))
            dur2 = max(0.05, target_edge.base_duration_s * (len2 / total_len))
            eid1 = next_edge_id
            next_edge_id += 1
            eid2 = next_edge_id
            next_edge_id += 1
            seg1 = EdgeRec(
                edge_id=eid1,
                from_node=target_edge.from_node,
                to_node=j_nid,
                logical_entity_id=target_edge.logical_entity_id,
                edge_kind=target_edge.edge_kind,
                name=target_edge.name,
                piste_ref=target_edge.piste_ref,
                difficulty=target_edge.difficulty,
                base_duration_s=round(dur1, 2),
                length_m=round(len1, 2),
                ele_delta_m=round(jn.ele_m - nu.ele_m, 2),
                avg_grade=round((jn.ele_m - nu.ele_m) / max(len1, 1.0), 4),
                is_catwalk=target_edge.is_catwalk,
                is_surface_lift=target_edge.is_surface_lift,
                allow_download=target_edge.allow_download,
                geom_wkb=wkb.dumps(LineString([(nu.lon, nu.lat), (jn.lon, jn.lat)])),
                is_mogul=target_edge.is_mogul,
                is_gladed=target_edge.is_gladed,
            )
            seg2 = EdgeRec(
                edge_id=eid2,
                from_node=j_nid,
                to_node=target_edge.to_node,
                logical_entity_id=target_edge.logical_entity_id,
                edge_kind=target_edge.edge_kind,
                name=target_edge.name,
                piste_ref=target_edge.piste_ref,
                difficulty=target_edge.difficulty,
                base_duration_s=round(dur2, 2),
                length_m=round(len2, 2),
                ele_delta_m=round(nv.ele_m - jn.ele_m, 2),
                avg_grade=round((nv.ele_m - jn.ele_m) / max(len2, 1.0), 4),
                is_catwalk=target_edge.is_catwalk,
                is_surface_lift=target_edge.is_surface_lift,
                allow_download=target_edge.allow_download,
                geom_wkb=wkb.dumps(LineString([(jn.lon, jn.lat), (nv.lon, nv.lat)])),
                is_mogul=target_edge.is_mogul,
                is_gladed=target_edge.is_gladed,
            )
            updated: list[EdgeRec] = []
            for item in edge_list:
                if item.edge_id == target_edge.edge_id:
                    updated.extend((seg1, seg2))
                else:
                    updated.append(item)
            return j_nid, updated

        seen_glade_links: set[tuple[int, int]] = set()
        for _wave in range(16):
            out_adj_g: dict[int, list[int]] = {}
            in_adj_g: dict[int, list[int]] = {}
            for e in edges:
                out_adj_g.setdefault(e.from_node, []).append(e.to_node)
                in_adj_g.setdefault(e.to_node, []).append(e.from_node)

            rfm = set(main_scc_nids)
            stk = list(main_scc_nids)
            while stk:
                cur = stk.pop()
                for nxt in out_adj_g.get(cur, ()):
                    if nxt not in rfm:
                        rfm.add(nxt)
                        stk.append(nxt)

            rtm = set(main_scc_nids)
            stk = list(main_scc_nids)
            while stk:
                cur = stk.pop()
                for prev in in_adj_g.get(cur, ()):
                    if prev not in rtm:
                        rtm.add(prev)
                        stk.append(prev)

            gladed_by_lid: dict[str, list[EdgeRec]] = {}
            for e in edges:
                if (
                    e.is_gladed == 1
                    and e.edge_kind in ("RUN", "BOWL_EDGE")
                    and not e.logical_entity_id.startswith("snap:")
                ):
                    gladed_by_lid.setdefault(e.logical_entity_id, []).append(e)
            if not gladed_by_lid:
                break

            rfm_edges = [
                e for e in edges
                if e.edge_kind in ("RUN", "BOWL_EDGE")
                and e.edge_id not in non_planar_eids
                and e.from_node not in non_planar_nodes
                and e.to_node not in non_planar_nodes
                and e.from_node in rfm
                and e.to_node in rfm
            ]
            rtm_edges = [
                e for e in edges
                if e.edge_kind in ("RUN", "BOWL_EDGE")
                and e.edge_id not in non_planar_eids
                and e.from_node not in non_planar_nodes
                and e.to_node not in non_planar_nodes
                and e.from_node in rtm
                and e.to_node in rtm
            ]
            rfm_lines = [wkb.loads(e.geom_wkb) for e in rfm_edges]
            rtm_lines = [wkb.loads(e.geom_wkb) for e in rtm_edges]
            rfm_tree = STRtree(rfm_lines) if rfm_lines else None
            rtm_tree = STRtree(rtm_lines) if rtm_lines else None

            replaced_eids: set[int] = set()
            added_in_wave = False
            lat_buf_185 = 0.00180  # ~200m pad, refined by exact haversine <= 185.0m

            for lid, ledges in sorted(gladed_by_lid.items()):
                ent_nodes = {e.from_node for e in ledges} | {e.to_node for e in ledges}
                is_bowl = any(e.edge_kind == "BOWL_EDGE" for e in ledges)
                top_nid = max((e.from_node for e in ledges), key=lambda nid: nodes[nid - 1].ele_m)
                bot_nid = min((e.to_node for e in ledges), key=lambda nid: nodes[nid - 1].ele_m)
                rep = ledges[0]

                # 1) Entry connector into unreachable top_nid (main_scc / reachable polyline -> top_nid)
                if top_nid not in rfm and rfm_tree is not None:
                    tn = nodes[top_nid - 1]
                    t_pt = Point(tn.lon, tn.lat)
                    lon_buf = lat_buf_185 / max(math.cos(math.radians(tn.lat)), 0.2)
                    best_entry: tuple[tuple[float, float], float, int | None, float, float, EdgeRec | None] | None = None
                    for idx_t in rfm_tree.query(box(tn.lon - lon_buf, tn.lat - lat_buf_185, tn.lon + lon_buf, tn.lat + lat_buf_185)):
                        se = rfm_edges[idx_t]
                        if se.logical_entity_id == lid:
                            continue
                        sline = rfm_lines[idx_t]
                        np_pt = nearest_points(t_pt, sline)[1]
                        d_raw = haversine_m(tn.lat, tn.lon, np_pt.y, np_pt.x)
                        if d_raw > 185.0:
                            continue
                        nu = nodes[se.from_node - 1]
                        nv = nodes[se.to_node - 1]
                        du = haversine_m(nu.lat, nu.lon, np_pt.y, np_pt.x)
                        dv = haversine_m(nv.lat, nv.lon, np_pt.y, np_pt.x)
                        if se.edge_kind == "BOWL_EDGE" or du <= 3.0 or dv <= 3.0:
                            # Snap to closer existing endpoint (never mid-split CDT bowl triangles)
                            c_nid = se.from_node if du <= dv else se.to_node
                            cn = nodes[c_nid - 1]
                            d = haversine_m(cn.lat, cn.lon, tn.lat, tn.lon)
                            if d > 185.0:
                                continue
                            de = tn.ele_m - cn.ele_m
                            if not (-60.0 <= de <= 3.5):
                                continue
                            if _crosses_cliff((cn.lon, cn.lat), (tn.lon, tn.lat)):
                                continue
                            score = (d + max(0.0, de) * 1.5, d)
                            if best_entry is None or score < best_entry[0]:
                                best_entry = (score, d, c_nid, cn.lat, cn.lon, None)
                        else:
                            cand_lat, cand_lon = np_pt.y, np_pt.x
                            cand_ele = round(sampler.sample(cand_lat, cand_lon), 2)
                            de = tn.ele_m - cand_ele
                            if not (-60.0 <= de <= 3.5):
                                continue
                            if _crosses_cliff((cand_lon, cand_lat), (tn.lon, tn.lat)):
                                continue
                            score = (d_raw + max(0.0, de) * 1.5, d_raw)
                            if best_entry is None or score < best_entry[0]:
                                best_entry = (score, d_raw, None, cand_lat, cand_lon, se)

                    if best_entry is not None:
                        _, d, cand_nid, cand_lat, cand_lon, split_target = best_entry
                        if split_target is not None and split_target.edge_id in replaced_eids:
                            # Defer to _wave + 1 when the split segments are indexed in rfm_tree
                            cand_nid = None
                        else:
                            if cand_nid is None and split_target is not None:
                                replaced_eids.add(split_target.edge_id)
                                cand_nid, edges = _split_edge_in_place(edges, split_target, cand_lat, cand_lon)
                                rfm.add(cand_nid)
                                if split_target.to_node in rtm:
                                    rtm.add(cand_nid)
                            if cand_nid is not None and cand_nid != top_nid and (cand_nid, top_nid) not in seen_glade_links:
                                seen_glade_links.add((cand_nid, top_nid))
                                cn = nodes[cand_nid - 1]
                                de = tn.ele_m - cn.ele_m
                                is_cw = d >= 50.0 and (de / d) > -0.05
                                spd = _piste_speed_mps(rep.difficulty, is_cw)
                                add_edge(
                                    cand_nid,
                                    top_nid,
                                    f"snap:{cand_nid}-{top_nid}",
                                    "RUN",
                                    "Connector",
                                    "",
                                    rep.difficulty,
                                    d / spd,
                                    [(cn.lon, cn.lat), (tn.lon, tn.lat)],
                                    is_catwalk=is_cw,
                                    is_mogul=bool(rep.is_mogul),
                                    is_gladed=True,
                                )
                                added_in_wave = True

                # 2) Exit connector from unreachable bot_nid (bot_nid -> main_scc / rtm polyline)
                needs_exit = (not (ent_nodes & rtm)) if is_bowl else (bot_nid not in rtm)
                if needs_exit and rtm_tree is not None:
                    bn = nodes[bot_nid - 1]
                    b_pt = Point(bn.lon, bn.lat)
                    lon_buf = lat_buf_185 / max(math.cos(math.radians(bn.lat)), 0.2)
                    best_exit: tuple[tuple[float, float], float, int | None, float, float, EdgeRec | None, EdgeRec] | None = None
                    for idx_t in rtm_tree.query(box(bn.lon - lon_buf, bn.lat - lat_buf_185, bn.lon + lon_buf, bn.lat + lat_buf_185)):
                        te = rtm_edges[idx_t]
                        if te.logical_entity_id == lid:
                            continue
                        tline = rtm_lines[idx_t]
                        np_pt = nearest_points(b_pt, tline)[1]
                        d_raw = haversine_m(bn.lat, bn.lon, np_pt.y, np_pt.x)
                        if d_raw > 185.0:
                            continue
                        nu = nodes[te.from_node - 1]
                        nv = nodes[te.to_node - 1]
                        du = haversine_m(nu.lat, nu.lon, np_pt.y, np_pt.x)
                        dv = haversine_m(nv.lat, nv.lon, np_pt.y, np_pt.x)
                        if te.edge_kind == "BOWL_EDGE" or du <= 3.0 or dv <= 3.0:
                            c_nid = te.from_node if du <= dv else te.to_node
                            cn = nodes[c_nid - 1]
                            d = haversine_m(bn.lat, bn.lon, cn.lat, cn.lon)
                            if d > 185.0:
                                continue
                            de = cn.ele_m - bn.ele_m
                            if not (-60.0 <= de <= 3.5):
                                continue
                            if _crosses_cliff((bn.lon, bn.lat), (cn.lon, cn.lat)):
                                continue
                            score = (d + max(0.0, de) * 1.5, d)
                            if best_exit is None or score < best_exit[0]:
                                best_exit = (score, d, c_nid, cn.lat, cn.lon, None, te)
                        else:
                            cand_lat, cand_lon = np_pt.y, np_pt.x
                            cand_ele = round(sampler.sample(cand_lat, cand_lon), 2)
                            de = cand_ele - bn.ele_m
                            if not (-60.0 <= de <= 3.5):
                                continue
                            if _crosses_cliff((bn.lon, bn.lat), (cand_lon, cand_lat)):
                                continue
                            score = (d_raw + max(0.0, de) * 1.5, d_raw)
                            if best_exit is None or score < best_exit[0]:
                                best_exit = (score, d_raw, None, cand_lat, cand_lon, te, te)

                    if best_exit is not None:
                        _, d, cand_nid, cand_lat, cand_lon, split_target, target_meta = best_exit
                        if split_target is not None and split_target.edge_id in replaced_eids:
                            # Defer to _wave + 1 when the split segments are indexed in rtm_tree
                            cand_nid = None
                        else:
                            if cand_nid is None and split_target is not None:
                                replaced_eids.add(split_target.edge_id)
                                cand_nid, edges = _split_edge_in_place(edges, split_target, cand_lat, cand_lon)
                                rtm.add(cand_nid)
                                if split_target.from_node in rfm:
                                    rfm.add(cand_nid)
                            if cand_nid is not None and cand_nid != bot_nid and (bot_nid, cand_nid) not in seen_glade_links:
                                seen_glade_links.add((bot_nid, cand_nid))
                                cn = nodes[cand_nid - 1]
                                de = cn.ele_m - bn.ele_m
                                is_cw = d >= 50.0 and (de / d) > -0.05
                                exit_diff = _harder_difficulty(rep.difficulty, target_meta.difficulty)
                                exit_mogul = bool(rep.is_mogul or target_meta.is_mogul)
                                spd = _piste_speed_mps(exit_diff, is_cw)
                                add_edge(
                                    bot_nid,
                                    cand_nid,
                                    f"snap:{bot_nid}-{cand_nid}",
                                    "RUN",
                                    "Connector",
                                    "",
                                    exit_diff,
                                    d / spd,
                                    [(bn.lon, bn.lat), (cn.lon, cn.lat)],
                                    is_catwalk=is_cw,
                                    is_mogul=exit_mogul,
                                    is_gladed=True,
                                )
                                added_in_wave = True

            if not added_in_wave:
                break
            main_scc_nids = _compute_main_scc()
        main_scc_nids = _compute_main_scc()

    # 5. Materialize POIs (anchor_node_id strictly in main_scc, preferring cluster HUB_PLAZA)
    surface_targets = piste_nodes_list + footway_nodes + hub_plaza_nodes
    reachable_anchors = [
        nid for nid in set(surface_targets + lift_ground_nodes)
        if nid not in non_planar_nodes and (not main_scc_nids or nid in main_scc_nids)
    ]

    def _anchor_poi_node(lat: float, lon: float, name: str, preferred_hub_nid: int | None = None) -> int:
        if not reachable_anchors:
            return add_node(lat, lon, "POI")
        in_cliff = (
            cliff_union is not None
            and not cliff_union.is_empty
            and Point(lon, lat).intersects(cliff_union)
        )
        ranked = sorted(
            reachable_anchors,
            key=lambda aid: haversine_m(lat, lon, nodes[aid - 1].lat, nodes[aid - 1].lon),
        )
        if in_cliff:
            return next(
                (
                    aid
                    for aid in ranked
                    if not Point(nodes[aid - 1].lon, nodes[aid - 1].lat).intersects(cliff_union)
                ),
                ranked[0],
            )
        best_anchor = next(
            (
                aid
                for aid in ranked
                if not _crosses_cliff((lon, lat), (nodes[aid - 1].lon, nodes[aid - 1].lat))
            ),
            None,
        )
        if best_anchor is None:
            return ranked[0]
        if (
            preferred_hub_nid is not None
            and (not main_scc_nids or preferred_hub_nid in main_scc_nids)
        ):
            hn = nodes[preferred_hub_nid - 1]
            d_hub = haversine_m(lat, lon, hn.lat, hn.lon)
            an_cur = nodes[best_anchor - 1]
            d_best = haversine_m(lat, lon, an_cur.lat, an_cur.lon)
            best_is_walk_network = (
                best_anchor in footway_comp_of
                or an_cur.node_kind in ("GROUND_STATION", "HUB_PLAZA")
            )
            if (
                d_hub <= 500.0
                and not _crosses_cliff((lon, lat), (hn.lon, hn.lat))
                and (not best_is_walk_network or d_hub <= d_best + 10.0)
            ):
                best_anchor = preferred_hub_nid
        an = nodes[best_anchor - 1]
        d = haversine_m(lat, lon, an.lat, an.lon)
        if d > 500.0:
            return best_anchor
        pid = add_node(lat, lon, "POI")
        dur = max(0.05, d / 1.2)
        add_edge(pid, best_anchor, f"poi_walk:{pid}", "WALK_CONNECTOR", name, "", "walk", dur, [(lon, lat), (an.lon, an.lat)])
        add_edge(best_anchor, pid, f"poi_walk:{pid}", "WALK_CONNECTOR", name, "", "walk", dur, [(an.lon, an.lat), (lon, lat)])
        return pid

    for poi_idx, p in enumerate(pending_pois):
        pid = _anchor_poi_node(
            p["lat"],
            p["lon"],
            p["name"],
            preferred_hub_nid=poi_cluster_hub.get(poi_idx),
        )
        pois_rows.append((next_poi_id, p["name"], p["db_cat"], p["lat"], p["lon"], pid))
        next_poi_id += 1
        ski_features.append(
            {
                "type": "Feature",
                "properties": {
                    "layer_type": "pois",
                    "logical_entity_id": p["logical_id"],
                    "name": p["label_name"],
                    "category": p["db_cat"],
                    "poi_tier": p["tier"],
                    "kind": p["kind"],
                    "ele": p["ele_m"],
                },
                "geometry": {"type": "Point", "coordinates": [p["lon"], p["lat"]]},
            }
        )

    # 5c. Emit precomputed trees & landcover GeoJSON features
    ski_features.extend(landcover_features)

    # 6. Write SQLite
    conn = sqlite3.connect(out_sqlite)
    try:
        conn.execute(
            "CREATE TABLE nodes (node_id INTEGER PRIMARY KEY, lat REAL, lon REAL, ele_m REAL, node_kind TEXT)"
        )
        conn.execute(
            """CREATE TABLE edges (
                edge_id INTEGER PRIMARY KEY,
                from_node INTEGER,
                to_node INTEGER,
                logical_entity_id TEXT,
                edge_kind TEXT,
                name TEXT,
                piste_ref TEXT,
                difficulty TEXT,
                base_duration_s REAL,
                length_m REAL,
                ele_delta_m REAL,
                avg_grade REAL,
                is_catwalk INTEGER,
                is_surface_lift INTEGER,
                allow_download INTEGER,
                geom_wkb BLOB,
                is_mogul INTEGER NOT NULL DEFAULT 0,
                is_gladed INTEGER NOT NULL DEFAULT 0
            )"""
        )
        conn.execute(
            "CREATE TABLE bowls (bowl_id INTEGER PRIMARY KEY, logical_entity_id TEXT, name TEXT, difficulty TEXT, poly_wkb BLOB, is_mogul INTEGER NOT NULL DEFAULT 0, is_gladed INTEGER NOT NULL DEFAULT 0)"
        )
        conn.execute(
            "CREATE TABLE pois (poi_id INTEGER PRIMARY KEY, name TEXT, category TEXT, lat REAL, lon REAL, anchor_node_id INTEGER)"
        )
        conn.executemany(
            "INSERT INTO nodes VALUES (?, ?, ?, ?, ?)",
            [(n.node_id, n.lat, n.lon, n.ele_m, n.node_kind) for n in nodes],
        )
        conn.executemany(
            "INSERT INTO edges VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
            [
                (
                    e.edge_id,
                    e.from_node,
                    e.to_node,
                    e.logical_entity_id,
                    e.edge_kind,
                    e.name,
                    e.piste_ref,
                    e.difficulty,
                    e.base_duration_s,
                    e.length_m,
                    e.ele_delta_m,
                    e.avg_grade,
                    e.is_catwalk,
                    e.is_surface_lift,
                    e.allow_download,
                    e.geom_wkb,
                    e.is_mogul,
                    e.is_gladed,
                )
                for e in edges
            ],
        )
        conn.executemany("INSERT INTO bowls VALUES (?, ?, ?, ?, ?, ?, ?)", bowls_rows)
        conn.executemany("INSERT INTO pois VALUES (?, ?, ?, ?, ?, ?)", pois_rows)
        conn.commit()
        runs_count, lifts_count = compute_coalesced_run_lift_counts(conn)
    finally:
        conn.close()

    return {
        "stats": {
            "nodes": len(nodes),
            "edges": len(edges),
            "bowls": len(bowls_rows),
            "pois": len(pois_rows),
            "runs": runs_count,
            "lifts": lifts_count,
        },
        "ski_features": ski_features,
    }
