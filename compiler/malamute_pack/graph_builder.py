"""SQLite routing graph builder with station gadgets, non-planar bridges, and bowl CDT."""

from __future__ import annotations

import math
import re
import sqlite3
from dataclasses import dataclass
from pathlib import Path

import rustworkx as rx
from shapely import STRtree, constrained_delaunay_triangles, wkb
from shapely.geometry import LineString, MultiPolygon, Point, Polygon, box, mapping
from shapely.ops import polygonize, unary_union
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

LANDCOVER_KINDS = {"glacier", "scree", "bare_rock"}

DIFFICULTY_MAP = {
    "novice": "green",
    "easy": "blue",
    "intermediate": "red",
    "advanced": "black",
    "expert": "double_black",
    "freeride": "double_black",
    "extreme": "double_black",
}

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
    bowls_rows: list[tuple[int, str, str, str, bytes]] = []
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
                base_duration_s=round(max(1.0, base_duration_s), 2),
                length_m=round(length_m, 2),
                ele_delta_m=ele_delta,
                avg_grade=avg_grade,
                is_catwalk=1 if is_catwalk else 0,
                is_surface_lift=1 if is_surface_lift else 0,
                allow_download=1 if allow_download else 0,
                geom_wkb=wkb.dumps(geom),
            )
        )
        return eid

    ski_features: list[dict] = []
    piste_osm_node_to_graph_node: dict[int, int] = {}
    piste_nodes_list: list[int] = []
    endpoint_nodes_list: list[int] = []
    non_planar_nodes: set[int] = set()
    planar_run_layers: dict[int, int] = {}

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

    # 2. Process Pistes (line runs, ski connections & area=yes bowls)
    piste_ways: list[tuple[OsmWay, dict[str, str]]] = [
        (w, way_tags_by_id[w.osm_id])
        for w in osm_data.ways.values()
        if (
            way_tags_by_id[w.osm_id].get("piste:type") in ("downhill", "snow_park")
            or (
                way_tags_by_id[w.osm_id].get("piste:type") == "connection"
                and way_tags_by_id[w.osm_id].get("highway") != "footway"
            )
        )
    ]

    for way, tags in piste_ways:

        valid_nds = [nid for nid in way.nd_refs if nid in osm_data.nodes]
        if len(valid_nds) < 2:
            continue

        logical_id = f"piste:{way.osm_id}"
        name = tags.get("name", f"Run {way.osm_id}")
        piste_ref = tags.get("piste:ref", tags.get("ref", ""))
        diff = (
            "snow_park"
            if tags.get("piste:type") == "snow_park" or tags.get("piste:difficulty") == "freestyle"
            else DIFFICULTY_MAP.get(tags.get("piste:difficulty", "intermediate"), "blue")
        )
        is_catwalk = (
            tags.get("piste:type") == "connection"
            or tags.get("piste:grooming") == "catwalk"
            or "catwalk" in name.lower()
        )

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

            bowls_rows.append((next_bowl_id, logical_id, name, diff, wkb.dumps(poly)))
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
                        edge_pair = (min(n1_id, n2_id), max(n1_id, n2_id))
                        if edge_pair in seen_bowl_edges:
                            continue
                        seen_bowl_edges.add(edge_pair)
                        e1, e2 = nodes[n1_id - 1].ele_m, nodes[n2_id - 1].ele_m
                        dist = haversine_m(c1[1], c1[0], c2[1], c2[0])
                        spd = _piste_speed_mps(diff, is_catwalk)
                        # Permit downhill or bounded -2.0m flat-bench edges at 8x uphill penalty
                        if e2 <= e1:
                            add_edge(n1_id, n2_id, logical_id, "BOWL_EDGE", name, piste_ref, diff, dist / spd, [c1, c2])
                        elif e2 - e1 <= 2.0:
                            add_edge(n1_id, n2_id, logical_id, "BOWL_EDGE", name, piste_ref, diff, (dist / spd) * 8.0, [c1, c2])
                        if e1 <= e2:
                            add_edge(n2_id, n1_id, logical_id, "BOWL_EDGE", name, piste_ref, diff, dist / spd, [c2, c1])
                        elif e1 - e2 <= 2.0:
                            add_edge(n2_id, n1_id, logical_id, "BOWL_EDGE", name, piste_ref, diff, (dist / spd) * 8.0, [c2, c1])

            ski_features.append(
                {
                    "type": "Feature",
                    "properties": {
                        "layer_type": "bowls",
                        "logical_entity_id": logical_id,
                        "name": tags.get("name", ""),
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

        prev_gid: int | None = None
        coords_full: list[tuple[float, float]] = []
        way_non_planar = is_isolated_non_planar(tags)
        way_layer = effective_layer(tags)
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

            if prev_gid is not None and prev_gid != gid:
                pn = nodes[prev_gid - 1]
                cn = nodes[gid - 1]
                dist = haversine_m(pn.lat, pn.lon, cn.lat, cn.lon)
                spd = _piste_speed_mps(diff, is_catwalk)
                eid1 = add_edge(
                    prev_gid,
                    gid,
                    logical_id,
                    "RUN",
                    name,
                    piste_ref,
                    diff,
                    dist / spd,
                    [(pn.lon, pn.lat), (cn.lon, cn.lat)],
                    is_catwalk=is_catwalk,
                )
                if not way_non_planar:
                    planar_run_layers[eid1] = way_layer
                if tags.get("oneway") == "no":
                    eid2 = add_edge(
                        gid,
                        prev_gid,
                        logical_id,
                        "RUN",
                        name,
                        piste_ref,
                        diff,
                        (dist / spd) * 1.5,
                        [(cn.lon, cn.lat), (pn.lon, pn.lat)],
                        is_catwalk=is_catwalk,
                    )
                    if not way_non_planar:
                        planar_run_layers[eid2] = way_layer
            prev_gid = gid

        ski_features.append(
            {
                "type": "Feature",
                "properties": {
                    "layer_type": "runs",
                    "logical_entity_id": logical_id,
                    "name": tags.get("name", ""),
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
                seg_dur = max(1.0, e.base_duration_s * (seg_len / total_len))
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
                    )
                )
        edges = new_edges

    # 3. Process Aerialways (Station Gadget: Ground -> Cabin -> Cabin -> Ground + LIFT_STAY_ON)
    lift_ground_nodes: list[int] = []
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
                    add_edge(prev_fg, fg, f"footway:{way.osm_id}", "WALK_CONNECTOR", "Footway", "", "walk", max(1.0, d / 1.2), [(pn.lon, pn.lat), (cn.lon, cn.lat)])
                    add_edge(fg, prev_fg, f"footway:{way.osm_id}", "WALK_CONNECTOR", "Footway", "", "walk", max(1.0, d / 1.2), [(cn.lon, cn.lat), (pn.lon, pn.lat)])
                    footway_adj[prev_fg].add(fg)
                    footway_adj[fg].add(prev_fg)
            prev_fg = fg

    # Partition footway network into connected components and keep only endpoints,
    # junctions (degree != 2), or one anchor per closed degree-2 loop for snapping.
    footway_comp_of: dict[int, int] = {}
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
        anchors = [nid for nid in comp_nodes if len(footway_adj.get(nid, ())) != 2]
        if not anchors and comp_nodes:
            anchors = [min(comp_nodes)]
        footway_anchor_nodes.extend(anchors)

    # 4. ~150m Lift-Plaza Snapping (connect to all distinct nearby pistes/footways within 150m, cliff-free)
    surface_targets = piste_nodes_list + footway_nodes
    for g_id in lift_ground_nodes:
        gn = nodes[g_id - 1]
        for p_id in surface_targets:
            if p_id in non_planar_nodes:
                continue
            pn = nodes[p_id - 1]
            d = haversine_m(gn.lat, gn.lon, pn.lat, pn.lon)
            if d <= 150.0 and not _crosses_cliff((gn.lon, gn.lat), (pn.lon, pn.lat)):
                dur = max(2.0, d / 1.2)
                add_edge(g_id, p_id, f"walk:{g_id}-{p_id}", "WALK_CONNECTOR", "Lift Plaza", "", "walk", dur, [(gn.lon, gn.lat), (pn.lon, pn.lat)])
                add_edge(p_id, g_id, f"walk:{p_id}-{g_id}", "WALK_CONNECTOR", "Lift Plaza", "", "walk", dur, [(pn.lon, pn.lat), (gn.lon, gn.lat)])

    # ~35m Endpoint-Only Piste & Footway-Anchor Snapping via STRtree against planar surface nodes
    planar_surface = [nid for nid in set(piste_nodes_list + footway_nodes) if nid not in non_planar_nodes]
    snap_sources = [nid for nid in set(endpoint_nodes_list + footway_anchor_nodes) if nid not in non_planar_nodes]
    if planar_surface and snap_sources:
        target_pts = [Point(nodes[nid - 1].lon, nodes[nid - 1].lat) for nid in planar_surface]
        pt_tree = STRtree(target_pts)
        lat_buf = 0.00045  # ~50m search radius, scaled in lon by 1/cos(lat) and filtered by exact haversine <= 35.0m
        seen_pairs: set[tuple[int, int]] = set()
        for p1 in snap_sources:
            n1 = nodes[p1 - 1]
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
                pair = (min(p1, p2), max(p1, p2))
                if pair in seen_pairs:
                    continue
                seen_pairs.add(pair)
                n2 = nodes[p2 - 1]
                d = haversine_m(n1.lat, n1.lon, n2.lat, n2.lon)
                if d <= 35.0 and not _crosses_cliff((n1.lon, n1.lat), (n2.lon, n2.lat)):
                    if n2.ele_m - n1.ele_m <= 2.0:
                        add_edge(p1, p2, f"snap:{p1}-{p2}", "WALK_CONNECTOR", "Connector", "", "walk", max(1.0, d / 1.0), [(n1.lon, n1.lat), (n2.lon, n2.lat)])
                    if n1.ele_m - n2.ele_m <= 2.0:
                        add_edge(p2, p1, f"snap:{p2}-{p1}", "WALK_CONNECTOR", "Connector", "", "walk", max(1.0, d / 1.0), [(n2.lon, n2.lat), (n1.lon, n1.lat)])

    # Compute main_scc; bridge any detached footway component via its single closest <=35m link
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
                    lon_buf = 0.00045 / max(math.cos(math.radians(n1.lat)), 0.2)
                    for idx_t in main_tree.query(box(n1.lon - lon_buf, n1.lat - 0.00045, n1.lon + lon_buf, n1.lat + 0.00045)):
                        tnid = main_candidates[idx_t]
                        n2 = nodes[tnid - 1]
                        if abs(n1.ele_m - n2.ele_m) > 2.0:
                            continue
                        d = haversine_m(n1.lat, n1.lon, n2.lat, n2.lon)
                        if d <= 35.0 and not _crosses_cliff((n1.lon, n1.lat), (n2.lon, n2.lat)):
                            if best_bridge is None or d < best_bridge[0]:
                                best_bridge = (d, fnid, tnid)
                if best_bridge is not None:
                    d, fnid, tnid = best_bridge
                    n1, n2 = nodes[fnid - 1], nodes[tnid - 1]
                    add_edge(fnid, tnid, f"snap:{fnid}-{tnid}", "WALK_CONNECTOR", "Connector", "", "walk", max(1.0, d / 1.0), [(n1.lon, n1.lat), (n2.lon, n2.lat)])
                    add_edge(tnid, fnid, f"snap:{tnid}-{fnid}", "WALK_CONNECTOR", "Connector", "", "walk", max(1.0, d / 1.0), [(n2.lon, n2.lat), (n1.lon, n1.lat)])
                    added_bridge = True
            if not added_bridge:
                break
            main_scc_nids = _compute_main_scc()

    # 5. POIs (anchor_node_id strictly in main_scc)
    reachable_anchors = [
        nid for nid in set(surface_targets + lift_ground_nodes)
        if nid not in non_planar_nodes and (not main_scc_nids or nid in main_scc_nids)
    ]

    def _in_bbox(lat: float, lon: float) -> bool:
        if bbox is None:
            return True
        return bbox[0] <= lon <= bbox[2] and bbox[1] <= lat <= bbox[3]

    def _anchor_poi_node(lat: float, lon: float, name: str) -> int:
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
        an = nodes[best_anchor - 1]
        d = haversine_m(lat, lon, an.lat, an.lon)
        if d > 500.0:
            return best_anchor
        pid = add_node(lat, lon, "POI")
        dur = max(1.0, d / 1.2)
        add_edge(pid, best_anchor, f"poi_walk:{pid}", "WALK_CONNECTOR", name, "", "walk", dur, [(lon, lat), (an.lon, an.lat)])
        add_edge(best_anchor, pid, f"poi_walk:{pid}", "WALK_CONNECTOR", name, "", "walk", dur, [(an.lon, an.lat), (lon, lat)])
        return pid

    ingested_pois: list[dict] = []

    def _record_poi(
        lat: float,
        lon: float,
        name: str,
        label_name: str,
        cat: str,
        logical_id: str,
        tier: int,
        kind: str,
        ele_m: int,
    ) -> None:
        nonlocal next_poi_id
        pid = _anchor_poi_node(lat, lon, name)
        pois_rows.append((next_poi_id, name, cat, lat, lon, pid))
        next_poi_id += 1
        feat_idx = len(ski_features)
        ski_features.append(
            {
                "type": "Feature",
                "properties": {
                    "layer_type": "pois",
                    "logical_entity_id": logical_id,
                    "name": label_name,
                    "category": cat,
                    "poi_tier": tier,
                    "kind": kind,
                    "ele": ele_m,
                },
                "geometry": {"type": "Point", "coordinates": [lon, lat]},
            }
        )
        ingested_pois.append(
            {
                "lat": lat,
                "lon": lon,
                "norm_name": name.strip().lower(),
                "tier": tier,
                "feat_idx": feat_idx,
            }
        )

    # 5a. Existing node POIs + natural=peak nodes
    for onode in osm_data.nodes.values():
        if not _in_bbox(onode.lat, onode.lon):
            continue
        ntags = node_tags_by_id[onode.osm_id]
        cat = ntags.get("amenity") or ntags.get("tourism") or ntags.get("aerialway")
        if cat in ("toilets", "restaurant", "cafe", "parking", "information", "alpine_hut", "chalet", "station"):
            raw_name = ntags.get("name", "").strip()
            name = raw_name or cat.replace("_", " ").title()
            poi_label_name = raw_name if cat in ("station", "information") else name
            tier, kind = _classify_poi(
                cat,
                raw_name,
                is_peak=False,
                is_lodge_candidate=(cat in ("restaurant", "cafe", "station", "alpine_hut", "chalet")),
            )
            ele_m = _parse_ele_m(ntags.get("ele"), sampler, onode.lat, onode.lon)
            _record_poi(onode.lat, onode.lon, name, poi_label_name, cat, f"poi:{onode.osm_id}", tier, kind, ele_m)
        elif ntags.get("natural") == "peak":
            raw_name = ntags.get("name", "").strip()
            if not raw_name:
                continue
            ele_m = _parse_ele_m(ntags.get("ele"), sampler, onode.lat, onode.lon)
            _record_poi(onode.lat, onode.lon, raw_name, raw_name, "peak", f"poi:{onode.osm_id}", 1, "peak", ele_m)

    # 5b. Closed way buildings/stations/restaurants/chalets/parking/info
    for way in osm_data.ways.values():
        wtags = way_tags_by_id[way.osm_id]
        cat = wtags.get("amenity") or wtags.get("tourism") or wtags.get("aerialway")
        is_std = cat in ("toilets", "restaurant", "cafe", "parking", "information", "alpine_hut", "chalet", "station")
        raw_name = wtags.get("name", "").strip()
        is_named_bldg = "building" in wtags and raw_name != ""
        if not is_std and not is_named_bldg:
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
        # Skip non-amenity residential/utility buildings that do not match lodge/station criteria
        if not is_std and tier == 3:
            continue

        norm = name.strip().lower()
        dup = None
        for existing in ingested_pois:
            if existing["norm_name"] == norm and haversine_m(lat, lon, existing["lat"], existing["lon"]) <= 60.0:
                dup = existing
                break
        if dup is not None:
            if tier < dup["tier"]:
                dup["tier"] = tier
                props = ski_features[dup["feat_idx"]]["properties"]
                props["poi_tier"] = tier
                props["kind"] = kind
            continue

        ele_m = _parse_ele_m(wtags.get("ele"), sampler, lat, lon)
        _record_poi(lat, lon, name, poi_label_name, eff_cat, f"poi:way:{way.osm_id}", tier, kind, ele_m)

    # 5c. Trees & Landcover polygons (multipolygon relations + closed ways, clipped strictly to bbox)
    clip_box = box(*bbox) if bbox is not None else None
    consumed_outer_ways: dict[tuple[str, str | None], set[int]] = {}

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
            props: dict[str, str] = {
                "layer_type": layer_type,
                "logical_entity_id": logical_id,
                "name": name,
            }
            if kind is not None:
                props["kind"] = kind
            ski_features.append(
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
                geom_wkb BLOB
            )"""
        )
        conn.execute(
            "CREATE TABLE bowls (bowl_id INTEGER PRIMARY KEY, logical_entity_id TEXT, name TEXT, difficulty TEXT, poly_wkb BLOB)"
        )
        conn.execute(
            "CREATE TABLE pois (poi_id INTEGER PRIMARY KEY, name TEXT, category TEXT, lat REAL, lon REAL, anchor_node_id INTEGER)"
        )
        conn.executemany(
            "INSERT INTO nodes VALUES (?, ?, ?, ?, ?)",
            [(n.node_id, n.lat, n.lon, n.ele_m, n.node_kind) for n in nodes],
        )
        conn.executemany(
            "INSERT INTO edges VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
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
                )
                for e in edges
            ],
        )
        conn.executemany("INSERT INTO bowls VALUES (?, ?, ?, ?, ?)", bowls_rows)
        conn.executemany("INSERT INTO pois VALUES (?, ?, ?, ?, ?, ?)", pois_rows)
        conn.commit()
    finally:
        conn.close()

    return {
        "stats": {
            "nodes": len(nodes),
            "edges": len(edges),
            "bowls": len(bowls_rows),
            "pois": len(pois_rows),
        },
        "ski_features": ski_features,
    }
