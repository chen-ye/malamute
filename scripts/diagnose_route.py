#!/usr/bin/env python3
"""Read-only routing, hub topology, and step-coalescing diagnostic CLI for Malamute .skipack archives.

Supports three complementary workflows without mutating any repository or .skipack files:
  1. Route Trace (`--from` / `--to`):
     Runs the compiled Kotlin `SkiRouter` + `RouteStepBuilder` directly on JVM bytecode when
     `android/app/build/intermediates/built_in_kotlinc/debug/compileDebugKotlin/classes` (or legacy
     `android/app/build/tmp/kotlin-classes/debug`) is available (or falls back to a simplified
     pure-Python A* approximation with `--engine python` that omits 2-mode clip/unclip,
     hub-plaza lookahead, and RouteStepBuilder coalescing), printing raw traversed edges,
     built UI/voice steps, maneuver angles, and automatic hub/sliver anomaly flags.
  2. Hub Neighborhood Dump (`--hub` / `--radius`):
     Dumps all POIs, lift station gadgets (`GROUND_STATION` / `CABIN_STATION`), runs, `poi_walk:*`,
     `footway:*`, `snap:*`, and `walk:*` spokes within `--radius` meters of a named POI, lift,
     graph node, or `lat,lon` coordinate.
  3. Cross-Resort Hub & Connector Audit (`--audit` / `--all-packs`):
     Audits synthetic connector bloat (`walk:*`, `snap:*`), uphill `walk:*` hikes, same-entity
     redundant `snap:*` edges, steep off-piste `snap:*` drops, unlinked nearby lift stations, and
     single-node lodge anchors across one or all 15 `.skipack` bundles.

Examples:
  ./scripts/diagnose_route.py --pack heavenly --search "East Peak"
  ./scripts/diagnose_route.py --pack heavenly --hub "East Peak Lodge" --radius 400
  ./scripts/diagnose_route.py --pack heavenly --from "Sky Express:top" --to "East Peak Lodge"
  ./scripts/diagnose_route.py --pack heavenly --from "East Peak Lodge" --to "Dipper Express" --raw-edges
  ./scripts/diagnose_route.py --pack heavenly --from "Heavenly Gondola:top" --to "East Peak Lodge"
  ./scripts/diagnose_route.py --all-packs --audit
"""

from __future__ import annotations

import argparse
import heapq
import json
import math
import os
import re
import shutil
import sqlite3
import struct
import subprocess
import sys
import tempfile
import zipfile
from collections import Counter, defaultdict
from pathlib import Path
from typing import Any

REPO_ROOT = Path(__file__).resolve().parent.parent
DEFAULT_BUILD_DIR = REPO_ROOT / "compiler" / "build"

DIFFICULTY_RANK = {
    "walk": 0,
    "lift": 0,
    "green": 1,
    "blue": 2,
    "snow_park": 2,
    "red": 3,
    "black": 4,
    "double_black": 5,
}

NA_TIER_RANK = {
    "walk": 1,
    "lift": 1,
    "green": 1,
    "blue": 2,
    "snow_park": 2,
    "red": 2,
    "black": 4,
    "double_black": 5,
}

EU_TIER_RANK = {
    "walk": 1,
    "lift": 1,
    "green": 1,
    "blue": 2,
    "snow_park": 2,
    "red": 3,
    "black": 4,
    "double_black": 5,
}

QUEUE_WAIT_SECONDS = {
    "quiet": 120,
    "normal": 300,
    "busy": 720,
}

COORD_RE = re.compile(r"^\s*([-+]?\d+(?:\.\d+)?)\s*,\s*([-+]?\d+(?:\.\d+)?)\s*$")


def haversine_m(lat1: float, lon1: float, lat2: float, lon2: float) -> float:
    r = 6_371_000.0
    p1 = math.radians(lat1)
    p2 = math.radians(lat2)
    dp = math.radians(lat2 - lat1)
    dl = math.radians(lon2 - lon1)
    a = math.sin(dp / 2.0) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl / 2.0) ** 2
    return 2.0 * r * math.atan2(math.sqrt(a), math.sqrt(max(0.0, 1.0 - a)))


def bearing_deg(lat1: float, lon1: float, lat2: float, lon2: float) -> float:
    p1 = math.radians(lat1)
    p2 = math.radians(lat2)
    dl = math.radians(lon2 - lon1)
    y = math.sin(dl) * math.cos(p2)
    x = math.cos(p1) * math.sin(p2) - math.sin(p1) * math.cos(p2) * math.cos(dl)
    return (math.degrees(math.atan2(y, x)) + 360.0) % 360.0


def parse_wkb_linestring(blob: bytes) -> list[tuple[float, float]]:
    """Decode a 2D WKB LineString into [(lat, lon), ...] using stdlib struct."""
    if not blob or len(blob) < 9:
        return []
    endian = "<" if blob[0] == 1 else ">"
    (geom_type,) = struct.unpack_from(f"{endian}I", blob, 1)
    base_type = geom_type & 0xFF
    if base_type != 2:
        return []
    (count,) = struct.unpack_from(f"{endian}I", blob, 5)
    offset = 9
    pts: list[tuple[float, float]] = []
    for _ in range(count):
        if offset + 16 > len(blob):
            break
        lon, lat = struct.unpack_from(f"{endian}dd", blob, offset)
        pts.append((lat, lon))
        offset += 16
    return pts


def resolve_pack_path(pack_arg: str) -> Path:
    cand = Path(pack_arg).expanduser()
    if cand.exists():
        return cand.resolve()
    stem = pack_arg.removesuffix(".skipack")
    in_build = DEFAULT_BUILD_DIR / f"{stem}.skipack"
    if in_build.exists():
        return in_build.resolve()
    raise FileNotFoundError(
        f"Could not find pack '{pack_arg}' (checked {cand} and {in_build})."
    )


class LoadedPack:
    def __init__(self, source_path: Path) -> None:
        self.source_path = source_path
        self._tmp_dir: tempfile.TemporaryDirectory[str] | None = None
        if source_path.is_dir():
            self.pack_dir = source_path
        else:
            self._tmp_dir = tempfile.TemporaryDirectory(prefix="malamute-diag-")
            self.pack_dir = Path(self._tmp_dir.name)
            with zipfile.ZipFile(source_path, "r") as zf:
                for member in ("manifest.json", "graph.sqlite"):
                    if member in zf.namelist():
                        zf.extract(member, self.pack_dir)

        manifest_file = self.pack_dir / "manifest.json"
        self.manifest: dict[str, Any] = (
            json.loads(manifest_file.read_text(encoding="utf-8"))
            if manifest_file.exists()
            else {"resort_id": source_path.stem, "grading_system": "NA"}
        )
        self.resort_id: str = str(self.manifest.get("resort_id", source_path.stem))
        self.grading_system: str = str(self.manifest.get("grading_system", "NA"))

        conn = sqlite3.connect(self.pack_dir / "graph.sqlite")
        try:
            self.nodes: dict[int, dict[str, Any]] = {
                int(r[0]): {
                    "node_id": int(r[0]),
                    "lat": float(r[1]),
                    "lon": float(r[2]),
                    "ele_m": float(r[3]),
                    "kind": str(r[4]),
                }
                for r in conn.execute("SELECT node_id, lat, lon, ele_m, node_kind FROM nodes")
            }
            self.edges: dict[int, dict[str, Any]] = {}
            self.out_edges: dict[int, list[dict[str, Any]]] = defaultdict(list)
            self.in_edges: dict[int, list[dict[str, Any]]] = defaultdict(list)
            self.edges_by_entity: dict[str, list[dict[str, Any]]] = defaultdict(list)
            edge_cols = {
                str(row[1]).lower() for row in conn.execute("PRAGMA table_info(edges)")
            }
            has_mogul = "is_mogul" in edge_cols
            has_gladed = "is_gladed" in edge_cols
            edge_sql = (
                "SELECT edge_id, from_node, to_node, logical_entity_id, edge_kind, name, "
                "piste_ref, difficulty, base_duration_s, length_m, ele_delta_m, "
                "avg_grade, is_catwalk, is_surface_lift, allow_download, geom_wkb"
                + (", is_mogul" if has_mogul else "")
                + (", is_gladed" if has_gladed else "")
                + " FROM edges"
            )
            max_spd = 12.0
            for r in conn.execute(edge_sql):
                eid = int(r[0])
                u = int(r[1])
                v = int(r[2])
                coords = parse_wkb_linestring(r[15]) if r[15] else []
                if len(coords) < 2 and u in self.nodes and v in self.nodes:
                    coords = [
                        (self.nodes[u]["lat"], self.nodes[u]["lon"]),
                        (self.nodes[v]["lat"], self.nodes[v]["lon"]),
                    ]
                dur = float(r[8])
                length = float(r[9])
                if dur > 0.0 and length > 0.0:
                    max_spd = max(max_spd, length / dur)
                col_idx = 16
                is_mogul = bool(r[col_idx]) if has_mogul else False
                if has_mogul:
                    col_idx += 1
                is_gladed = bool(r[col_idx]) if has_gladed else False
                rec = {
                    "edge_id": eid,
                    "from_node": u,
                    "to_node": v,
                    "logical_entity_id": str(r[3]),
                    "edge_kind": str(r[4]),
                    "name": str(r[5] or ""),
                    "piste_ref": str(r[6] or ""),
                    "difficulty": str(r[7] or "blue").lower(),
                    "base_duration_s": dur,
                    "length_m": length,
                    "ele_delta_m": float(r[10]),
                    "avg_grade": float(r[11]),
                    "is_catwalk": bool(r[12]),
                    "is_surface_lift": bool(r[13]),
                    "allow_download": bool(r[14]),
                    "is_mogul": is_mogul,
                    "is_gladed": is_gladed,
                    "coords": coords,
                }
                self.edges[eid] = rec
                self.out_edges[u].append(rec)
                self.in_edges[v].append(rec)
                self.edges_by_entity[rec["logical_entity_id"]].append(rec)

            self.max_edge_speed_mps = max(12.0, max_spd * 1.005)
            self.pois: list[dict[str, Any]] = [
                {
                    "poi_id": int(r[0]),
                    "name": str(r[1] or ""),
                    "category": str(r[2] or ""),
                    "lat": float(r[3]),
                    "lon": float(r[4]),
                    "anchor_node_id": int(r[5]),
                }
                for r in conn.execute(
                    "SELECT poi_id, name, category, lat, lon, anchor_node_id FROM pois"
                )
            ]
            self.bowls_count = int(conn.execute("SELECT COUNT(*) FROM bowls").fetchone()[0])
        finally:
            conn.close()

    def close(self) -> None:
        if self._tmp_dir is not None:
            self._tmp_dir.cleanup()
            self._tmp_dir = None


def resolve_endpoint_spec(pack: LoadedPack, spec: str, *, is_origin: bool) -> dict[str, Any]:
    """Resolve a flexible CLI endpoint spec into a structured origin/destination descriptor."""
    raw = spec.strip()
    m_coord = COORD_RE.match(raw)
    if m_coord:
        lat, lon = float(m_coord.group(1)), float(m_coord.group(2))
        return {"kind": "surface", "lat": lat, "lon": lon, "label": f"{lat:.5f}, {lon:.5f}"}

    if raw.lower().startswith("node:"):
        nid = int(raw.split(":", 1)[1])
        if nid not in pack.nodes:
            raise ValueError(f"Node {nid} does not exist in {pack.resort_id}")
        n = pack.nodes[nid]
        return {
            "kind": "node",
            "node_id": nid,
            "lat": n["lat"],
            "lon": n["lon"],
            "label": f"Node {nid}",
        }

    # Optional suffix (:top, :base, :bottom)
    pole: str | None = None
    base_query = raw
    for suffix in (":top", ":base", ":bottom"):
        if raw.lower().endswith(suffix):
            pole = suffix[1:].lower()
            base_query = raw[: -len(suffix)].strip()
            break

    if base_query.lower().startswith("poi:"):
        pid = int(base_query.split(":", 1)[1])
        poi = next((p for p in pack.pois if p["poi_id"] == pid), None)
        if poi is None:
            raise ValueError(f"POI {pid} not found in {pack.resort_id}")
        an = pack.nodes[poi["anchor_node_id"]]
        return {
            "kind": "poi",
            "poi_id": poi["poi_id"],
            "node_id": poi["anchor_node_id"],
            "lat": an["lat"],
            "lon": an["lon"],
            "poi_lat": poi["lat"],
            "poi_lon": poi["lon"],
            "label": poi["name"],
        }

    if base_query.lower().startswith(("lift:", "piste:")):
        lid = base_query
        if lid not in pack.edges_by_entity:
            raise ValueError(f"Entity '{lid}' not found in {pack.resort_id}")
        return _entity_endpoint(pack, lid, pole=pole, is_origin=is_origin)

    q_lower = base_query.lower()

    # Exact POI match first (when no :top/:base pole requested)
    if pole is None:
        exact_pois = [p for p in pack.pois if p["name"].strip().lower() == q_lower]
        if exact_pois:
            poi = exact_pois[0]
            an = pack.nodes[poi["anchor_node_id"]]
            return {
                "kind": "poi",
                "poi_id": poi["poi_id"],
                "node_id": poi["anchor_node_id"],
                "lat": an["lat"],
                "lon": an["lon"],
                "poi_lat": poi["lat"],
                "poi_lon": poi["lon"],
                "label": poi["name"],
            }

    # Exact lift or piste match
    lift_matches = []
    run_matches = []
    for lid, es in pack.edges_by_entity.items():
        if lid.startswith("lift:"):
            ride = next((e for e in es if e["edge_kind"] == "LIFT_RIDE"), es[0])
            if ride["name"].strip().lower() == q_lower:
                lift_matches.append(lid)
        elif lid.startswith("piste:"):
            nm = es[0]["name"].strip().lower()
            if nm == q_lower:
                run_matches.append(lid)

    if lift_matches and (pole in ("base", "top", None)):
        return _entity_endpoint(pack, sorted(lift_matches)[0], pole=pole, is_origin=is_origin)
    if run_matches:
        # Pick segment with highest top node when multiple ways share a name
        best_lid = max(
            run_matches,
            key=lambda lid: max(pack.nodes[e["from_node"]]["ele_m"] for e in pack.edges_by_entity[lid]),
        )
        return _entity_endpoint(pack, best_lid, pole=pole, is_origin=is_origin)

    # Substring fallback across POIs, lifts, runs
    if pole is None:
        sub_pois = [p for p in pack.pois if q_lower in p["name"].strip().lower()]
        if sub_pois:
            poi = sorted(sub_pois, key=lambda p: len(p["name"]))[0]
            an = pack.nodes[poi["anchor_node_id"]]
            return {
                "kind": "poi",
                "poi_id": poi["poi_id"],
                "node_id": poi["anchor_node_id"],
                "lat": an["lat"],
                "lon": an["lon"],
                "poi_lat": poi["lat"],
                "poi_lon": poi["lon"],
                "label": poi["name"],
            }

    for lid, es in sorted(pack.edges_by_entity.items()):
        if lid.startswith(("lift:", "piste:")) and q_lower in es[0]["name"].strip().lower():
            return _entity_endpoint(pack, lid, pole=pole, is_origin=is_origin)

    raise ValueError(
        f"Could not resolve '{spec}' in {pack.resort_id}. Try --search \"{base_query}\"."
    )


def _entity_endpoint(
    pack: LoadedPack, lid: str, *, pole: str | None, is_origin: bool
) -> dict[str, Any]:
    es = pack.edges_by_entity[lid]
    name = es[0]["name"]
    if lid.startswith("lift:"):
        prefer_top = (pole == "top") if pole is not None else is_origin
        if prefer_top:
            alights = [e["to_node"] for e in es if e["edge_kind"] == "LIFT_ALIGHT"]
            nid = max(alights, key=lambda n: pack.nodes[n]["ele_m"])
        else:
            boards = [e["from_node"] for e in es if e["edge_kind"] == "LIFT_BOARD"]
            nid = min(boards, key=lambda n: pack.nodes[n]["ele_m"])
        n = pack.nodes[nid]
        return {
            "kind": "entity",
            "logical_entity_id": lid,
            "prefer_top": prefer_top,
            "node_id": nid,
            "lat": n["lat"],
            "lon": n["lon"],
            "label": name,
        }

    prefer_top = pole != "bottom" and pole != "base"
    surf = [e for e in es if e["edge_kind"] in ("RUN", "BOWL_EDGE")] or es
    if prefer_top:
        nid = max((e["from_node"] for e in surf), key=lambda n: pack.nodes[n]["ele_m"])
    else:
        nid = min((e["to_node"] for e in surf), key=lambda n: pack.nodes[n]["ele_m"])
    n = pack.nodes[nid]
    return {
        "kind": "entity",
        "logical_entity_id": lid,
        "prefer_top": prefer_top,
        "node_id": nid,
        "lat": n["lat"],
        "lon": n["lon"],
        "label": name,
    }


def cmd_search(pack: LoadedPack, query: str, as_json: bool) -> int:
    q = query.strip().lower()
    pois_out = []
    for p in pack.pois:
        if not q or q in p["name"].lower() or q in p["category"].lower():
            an = pack.nodes[p["anchor_node_id"]]
            d_m = haversine_m(p["lat"], p["lon"], an["lat"], an["lon"])
            pois_out.append({**p, "anchor_ele_m": an["ele_m"], "anchor_walk_m": round(d_m, 1)})

    lifts_out = []
    runs_out = []
    for lid, es in sorted(pack.edges_by_entity.items()):
        if lid.startswith("lift:"):
            ride = next((e for e in es if e["edge_kind"] == "LIFT_RIDE"), es[0])
            if not q or q in ride["name"].lower() or q in lid.lower():
                boards = [e["from_node"] for e in es if e["edge_kind"] == "LIFT_BOARD"]
                alights = [e["to_node"] for e in es if e["edge_kind"] == "LIFT_ALIGHT"]
                b_nid = min(boards, key=lambda n: pack.nodes[n]["ele_m"]) if boards else ride["from_node"]
                t_nid = max(alights, key=lambda n: pack.nodes[n]["ele_m"]) if alights else ride["to_node"]
                lifts_out.append(
                    {
                        "logical_entity_id": lid,
                        "name": ride["name"],
                        "base_node_id": b_nid,
                        "base_ele_m": pack.nodes[b_nid]["ele_m"],
                        "top_node_id": t_nid,
                        "top_ele_m": pack.nodes[t_nid]["ele_m"],
                    }
                )
        elif lid.startswith("piste:"):
            nm = es[0]["name"]
            if not q or q in nm.lower() or q in lid.lower():
                top_n = max((e["from_node"] for e in es), key=lambda n: pack.nodes[n]["ele_m"])
                bot_n = min((e["to_node"] for e in es), key=lambda n: pack.nodes[n]["ele_m"])
                lifts_or_len = sum(e["length_m"] for e in es)
                runs_out.append(
                    {
                        "logical_entity_id": lid,
                        "name": nm,
                        "difficulty": es[0]["difficulty"],
                        "length_m": round(lifts_or_len, 1),
                        "top_node_id": top_n,
                        "top_ele_m": pack.nodes[top_n]["ele_m"],
                        "bottom_node_id": bot_n,
                        "bottom_ele_m": pack.nodes[bot_n]["ele_m"],
                    }
                )

    if as_json:
        print(json.dumps({"resort_id": pack.resort_id, "pois": pois_out, "lifts": lifts_out, "runs": runs_out}, indent=2))
        return 0

    print(f"=== Search '{query}' in {pack.resort_id} ===")
    print(f"POIs ({len(pois_out)}):")
    for p in pois_out[:30]:
        print(
            f"  poi:{p['poi_id']:<4d} '{p['name']}' ({p['category']}) @ ({p['lat']:.5f}, {p['lon']:.5f}) "
            f"anchor=node:{p['anchor_node_id']} ele={p['anchor_ele_m']:.1f}m"
        )
    print(f"Lifts ({len(lifts_out)}):")
    for l in lifts_out[:30]:
        print(
            f"  {l['logical_entity_id']:<16s} '{l['name']}' "
            f"base=node:{l['base_node_id']}({l['base_ele_m']:.1f}m) -> top=node:{l['top_node_id']}({l['top_ele_m']:.1f}m)"
        )
    print(f"Runs / Bowls ({len(runs_out)}):")
    for r in runs_out[:40]:
        print(
            f"  {r['logical_entity_id']:<18s} '{r['name']}' ({r['difficulty']}, {r['length_m']:.0f}m) "
            f"top=node:{r['top_node_id']}({r['top_ele_m']:.1f}m) -> bot=node:{r['bottom_node_id']}({r['bottom_ele_m']:.1f}m)"
        )
    return 0


def cmd_hub_inspect(pack: LoadedPack, hub_spec: str, radius_m: float, as_json: bool) -> int:
    ep = resolve_endpoint_spec(pack, hub_spec, is_origin=True)
    c_lat = float(ep.get("poi_lat", ep["lat"]))
    c_lon = float(ep.get("poi_lon", ep["lon"]))

    near_nodes: dict[int, float] = {}
    for nid, n in pack.nodes.items():
        d = haversine_m(c_lat, c_lon, n["lat"], n["lon"])
        if d <= radius_m:
            near_nodes[nid] = d

    near_edges = [
        e for e in pack.edges.values() if e["from_node"] in near_nodes or e["to_node"] in near_nodes
    ]
    edge_breakdown = Counter(
        f"{e['edge_kind']} ({e['logical_entity_id'].split(':', 1)[0]}:*)" for e in near_edges
    )

    near_pois = []
    for p in sorted(pack.pois, key=lambda x: haversine_m(c_lat, c_lon, x["lat"], x["lon"])):
        d = haversine_m(c_lat, c_lon, p["lat"], p["lon"])
        if d <= radius_m:
            pw_targets = [
                e["to_node"]
                for e in pack.out_edges.get(p["anchor_node_id"], [])
                if e["logical_entity_id"].startswith("poi_walk:")
            ]
            near_pois.append(
                {
                    **p,
                    "dist_from_hub_m": round(d, 1),
                    "poi_walk_target_nodes": pw_targets,
                }
            )

    stations = []
    for nid, d in sorted(near_nodes.items(), key=lambda kv: kv[1]):
        if pack.nodes[nid]["kind"] != "GROUND_STATION":
            continue
        outs = pack.out_edges.get(nid, [])
        walks = [e for e in outs if e["logical_entity_id"].startswith("walk:")]
        uphill_walks = [e for e in walks if e["ele_delta_m"] > 3.0]
        lift_names = sorted(
            {
                f"{e['edge_kind']}:{e['name']}({e['logical_entity_id']})"
                for e in outs + pack.in_edges.get(nid, [])
                if e["edge_kind"] in ("LIFT_BOARD", "LIFT_ALIGHT")
            }
        )
        stations.append(
            {
                "node_id": nid,
                "dist_m": round(d, 1),
                "ele_m": pack.nodes[nid]["ele_m"],
                "lifts": lift_names,
                "walk_spokes": len(walks),
                "uphill_walk_spokes_gt_3m": len(uphill_walks),
                "max_uphill_walk_m": round(max((e["ele_delta_m"] for e in walks), default=0.0), 1),
            }
        )

    if as_json:
        print(
            json.dumps(
                {
                    "resort_id": pack.resort_id,
                    "hub": {"label": ep["label"], "lat": c_lat, "lon": c_lon, "radius_m": radius_m},
                    "node_count": len(near_nodes),
                    "edge_count": len(near_edges),
                    "edge_breakdown": dict(sorted(edge_breakdown.items())),
                    "pois": near_pois,
                    "ground_stations": stations,
                },
                indent=2,
            )
        )
        return 0

    print(
        f"=== Hub Diagnostic: '{ep['label']}' ({c_lat:.6f}, {c_lon:.6f}) within {radius_m:.0f}m [{pack.resort_id}] ==="
    )
    print(f"Nodes in radius: {len(near_nodes)} | Edges touching radius: {len(near_edges)}")
    for k, v in sorted(edge_breakdown.items()):
        print(f"  {k:<34s}: {v:4d}")

    print(f"\nPOIs within {radius_m:.0f}m ({len(near_pois)}):")
    for p in near_pois:
        targets_desc = []
        for tnid in p["poi_walk_target_nodes"]:
            tn = pack.nodes[tnid]
            non_synth = sorted(
                {
                    f"{ee['edge_kind']}:{ee['name']}"
                    for ee in pack.out_edges.get(tnid, []) + pack.in_edges.get(tnid, [])
                    if not ee["logical_entity_id"].startswith(("walk:", "snap:", "plaza:", "poi_walk:"))
                }
            )
            targets_desc.append(f"node:{tnid}({tn['kind']}, ele={tn['ele_m']:.1f}m, touches={non_synth[:3]})")
        print(
            f"  d={p['dist_from_hub_m']:5.1f}m poi:{p['poi_id']:<3d} '{p['name']}' ({p['category']}) "
            f"anchor=node:{p['anchor_node_id']} -> {', '.join(targets_desc) or 'direct'}"
        )

    print(f"\nLift GROUND_STATIONs within {radius_m:.0f}m ({len(stations)}):")
    for st in stations:
        print(
            f"  node:{st['node_id']:<5d} d={st['dist_m']:5.1f}m ele={st['ele_m']:6.1f}m "
            f"walk_spokes={st['walk_spokes']:2d} (uphill>3m={st['uphill_walk_spokes_gt_3m']:2d}, "
            f"max_dEle={st['max_uphill_walk_m']:+.1f}m) lifts={st['lifts']}"
        )

    print(f"\nRuns / Lifts / Footways / POI-Walks within {radius_m:.0f}m:")
    by_ent: dict[str, list[dict[str, Any]]] = defaultdict(list)
    for e in near_edges:
        if not e["logical_entity_id"].startswith(("walk:", "snap:", "plaza:")):
            by_ent[e["logical_entity_id"]].append(e)
    for lid, es in sorted(by_ent.items(), key=lambda kv: (kv[1][0]["edge_kind"], kv[0])):
        es_sorted = sorted(es, key=lambda x: x["edge_id"])
        tot_len = sum(x["length_m"] for x in es_sorted)
        tot_dur = sum(x["base_duration_s"] for x in es_sorted)
        e0, e1 = es_sorted[0], es_sorted[-1]
        print(
            f"  {e0['edge_kind']:<14s} {lid:<18s} '{e0['name']}' ({e0['difficulty']}) "
            f"segs={len(es_sorted):2d} len={tot_len:6.1f}m dur={tot_dur:5.1f}s "
            f"nodes={e0['from_node']}({pack.nodes[e0['from_node']]['ele_m']:.1f}m)->{e1['to_node']}({pack.nodes[e1['to_node']]['ele_m']:.1f}m)"
        )
    return 0


def audit_single_pack(pack: LoadedPack) -> dict[str, Any]:
    node_entities: dict[int, set[str]] = defaultdict(set)
    for e in pack.edges.values():
        if e["edge_kind"] in ("RUN", "BOWL_EDGE") and not e["logical_entity_id"].startswith(
            ("snap:", "walk:", "footway:", "plaza:", "poi_walk:")
        ):
            node_entities[e["from_node"]].add(e["logical_entity_id"])
            node_entities[e["to_node"]].add(e["logical_entity_id"])

    walk_star = [e for e in pack.edges.values() if e["logical_entity_id"].startswith("walk:")]
    snap_star = [e for e in pack.edges.values() if e["logical_entity_id"].startswith("snap:")]
    plaza_star = [e for e in pack.edges.values() if e["logical_entity_id"].startswith("plaza:")]
    footways = [e for e in pack.edges.values() if e["logical_entity_id"].startswith("footway:")]
    walk_up_gt_3m = [e for e in walk_star if e["ele_delta_m"] > 3.0]
    snap_same_ent = [
        e for e in snap_star if node_entities[e["from_node"]] & node_entities[e["to_node"]]
    ]
    snap_steep = [
        e
        for e in snap_star
        if e["edge_kind"] == "WALK_CONNECTOR"
        and e["length_m"] >= 10.0
        and abs(e["ele_delta_m"]) / e["length_m"] > 0.15
    ]

    g_stations = [nid for nid, n in pack.nodes.items() if n["kind"] == "GROUND_STATION"]
    unlinked_station_pairs_200m = 0
    for i in range(len(g_stations)):
        for j in range(i + 1, len(g_stations)):
            n1 = pack.nodes[g_stations[i]]
            n2 = pack.nodes[g_stations[j]]
            if haversine_m(n1["lat"], n1["lon"], n2["lat"], n2["lon"]) <= 200.0:
                unlinked_station_pairs_200m += 1

    single_anchor_lodges = [
        p
        for p in pack.pois
        if p["category"] in ("alpine_hut", "chalet", "restaurant", "cafe", "building")
        and p["name"].strip().lower()
        not in ("", "restaurant", "cafe", "toilets", "station", "information", "parking")
    ]

    return {
        "resort_id": pack.resort_id,
        "nodes": len(pack.nodes),
        "edges": len(pack.edges),
        "walk_star_edges": len(walk_star),
        "snap_star_edges": len(snap_star),
        "plaza_star_edges": len(plaza_star),
        "footway_edges": len(footways),
        "synthetic_edge_pct": round(
            100.0 * (len(walk_star) + len(snap_star) + len(plaza_star)) / max(1, len(pack.edges)), 1
        ),
        "walk_uphill_gt_3m": len(walk_up_gt_3m),
        "snap_same_entity": len(snap_same_ent),
        "snap_steep_gt_15pct": len(snap_steep),
        "station_pairs_le_200m": unlinked_station_pairs_200m,
        "single_anchor_lodges": len(single_anchor_lodges),
    }


def cmd_audit(pack_paths: list[Path], as_json: bool) -> int:
    rows = []
    for sp in pack_paths:
        lp = LoadedPack(sp)
        try:
            rows.append(audit_single_pack(lp))
        finally:
            lp.close()

    if as_json:
        print(json.dumps({"audits": rows}, indent=2))
        return 0

    hdr = (
        f"{'Resort':<18} {'Nodes':>6} {'Edges':>6} {'Walk*':>6} {'Snap*':>6} "
        f"{'Synth%':>6} {'WalkUp>3m':>9} {'SnapSame':>8} {'Snap>15%':>8} {'Stn<=200m':>9} {'Lodges':>6}"
    )
    print(hdr)
    print("-" * len(hdr))
    tot = Counter()
    for r in rows:
        print(
            f"{r['resort_id']:<18} {r['nodes']:>6} {r['edges']:>6} {r['walk_star_edges']:>6} "
            f"{r['snap_star_edges']:>6} {r['synthetic_edge_pct']:>5.1f}% {r['walk_uphill_gt_3m']:>9} "
            f"{r['snap_same_entity']:>8} {r['snap_steep_gt_15pct']:>8} "
            f"{r['station_pairs_le_200m']:>9} {r['single_anchor_lodges']:>6}"
        )
        for k in (
            "nodes",
            "edges",
            "walk_star_edges",
            "snap_star_edges",
            "plaza_star_edges",
            "walk_uphill_gt_3m",
            "snap_same_entity",
            "snap_steep_gt_15pct",
            "station_pairs_le_200m",
            "single_anchor_lodges",
        ):
            tot[k] += r[k]
    if len(rows) > 1:
        print("-" * len(hdr))
        synth_pct = 100.0 * (tot["walk_star_edges"] + tot["snap_star_edges"] + tot["plaza_star_edges"]) / max(1, tot["edges"])
        print(
            f"{'TOTAL':<18} {tot['nodes']:>6} {tot['edges']:>6} {tot['walk_star_edges']:>6} "
            f"{tot['snap_star_edges']:>6} {synth_pct:>5.1f}% {tot['walk_uphill_gt_3m']:>9} "
            f"{tot['snap_same_entity']:>8} {tot['snap_steep_gt_15pct']:>8} "
            f"{tot['station_pairs_le_200m']:>9} {tot['single_anchor_lodges']:>6}"
        )
    return 0


def _discover_kotlin_classpath() -> str | None:
    candidate_dirs = [
        REPO_ROOT / "android" / "app" / "build" / "intermediates" / "built_in_kotlinc" / "debug" / "compileDebugKotlin" / "classes",
        REPO_ROOT / "android" / "app" / "build" / "tmp" / "kotlin-classes" / "debug",
    ]
    classes_dir = next((d for d in candidate_dirs if d.is_dir() and any(d.iterdir())), None)
    if classes_dir is None:
        return None
    gradle_cache = Path.home() / ".gradle" / "caches" / "modules-2" / "files-2.1"
    if not gradle_cache.is_dir():
        return None

    patterns = [
        ("org.jetbrains.kotlin", "kotlin-stdlib"),
        ("org.xerial", "sqlite-jdbc"),
        ("org.jetbrains.kotlinx", "kotlinx-serialization-json-jvm"),
        ("org.jetbrains.kotlinx", "kotlinx-serialization-core-jvm"),
        ("org.jetbrains.kotlinx", "kotlinx-coroutines-core-jvm"),
    ]
    jars: list[str] = [str(classes_dir)]
    for group, artifact in patterns:
        art_dir = gradle_cache / group / artifact
        if not art_dir.is_dir():
            return None
        candidates = sorted(
            p for p in art_dir.rglob(f"{artifact}-*.jar") if not p.name.endswith(("-sources.jar", "-javadoc.jar"))
        )
        if not candidates:
            return None
        jars.append(str(candidates[-1]))
    return os.pathsep.join(jars)


JVM_BRIDGE_JAVA = r"""
import com.malamute.ski.graph.*;
import com.malamute.ski.routing.*;
import java.io.File;
import java.util.*;

public class MalamuteDiagBridge {
    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n");
    }

    private static RouteOrigin parseOrigin(SkiGraph g, String kind, String val, double lat, double lon) {
        if ("surface".equals(kind)) {
            return new RouteOrigin.SurfacePoint(lat, lon, null, null, false);
        }
        return new RouteOrigin.GraphNodeOrigin(Long.parseLong(val));
    }

    private static RouteDestination parseDest(SkiGraph g, String kind, String val, String label, boolean preferTop, double lat, double lon) {
        if ("poi".equals(kind)) {
            long pid = Long.parseLong(val);
            for (SkiPoi p : g.getPois()) {
                if (p.getPoiId() == pid) return new RouteDestination.PoiTarget(p);
            }
        } else if ("entity".equals(kind)) {
            return new RouteDestination.LogicalEntityTarget(val, label, preferTop);
        } else if ("surface".equals(kind)) {
            return new RouteDestination.SurfacePoint(lat, lon, label);
        }
        long nid = Long.parseLong(val);
        GraphNode n = g.nodeById(nid);
        return new RouteDestination.SurfacePoint(n.getLat(), n.getLon(), label);
    }

    public static void main(String[] args) {
        File packDir = new File(args[0]);
        String oKind = args[1], oVal = args[2];
        double oLat = Double.parseDouble(args[3]), oLon = Double.parseDouble(args[4]);
        String dKind = args[5], dVal = args[6], dLabel = args[7];
        boolean dPreferTop = Boolean.parseBoolean(args[8]);
        double dLat = Double.parseDouble(args[9]), dLon = Double.parseDouble(args[10]);
        RiderType riderType = RiderType.valueOf(args[11]);
        DifficultyTier maxDiff = DifficultyTier.valueOf(args[12]);
        boolean avoidCat = Boolean.parseBoolean(args[13]);
        boolean avoidSurf = Boolean.parseBoolean(args[14]);
        QueueWaitPreset waitPreset = QueueWaitPreset.valueOf(args[15]);
        boolean avoidMoguls = Boolean.parseBoolean(args[16]);
        boolean avoidGlades = Boolean.parseBoolean(args[17]);
        Set<String> avoided = new HashSet<>();
        if (args.length > 18 && !args[18].isEmpty()) {
            avoided.addAll(Arrays.asList(args[18].split(",")));
        }

        SkiGraph g = SkiGraphStore.INSTANCE.load(packDir, SkiGraphStore.INSTANCE.defaultDriver());
        RiderProfile profile = new RiderProfile(
            riderType,
            maxDiff,
            avoidCat,
            avoidSurf,
            waitPreset,
            UnitSystem.METRIC,
            avoidMoguls,
            avoidGlades
        );
        GraphOverlay overlay = new GraphOverlay(avoided, Collections.emptySet(), Collections.emptySet(), Collections.emptyMap());

        RouteOrigin origin = parseOrigin(g, oKind, oVal, oLat, oLon);
        RouteDestination dest = parseDest(g, dKind, dVal, dLabel, dPreferTop, dLat, dLon);
        RouteSearchResult res = SkiRouter.INSTANCE.route(g, origin, dest, profile, overlay);

        StringBuilder sb = new StringBuilder();
        sb.append("{\"engine\":\"kotlin\",\"failureReason\":");
        if (res.getFailureReason() != null) {
            sb.append("\"").append(esc(res.getFailureReason())).append("\",\"routes\":[]}");
            System.out.println(sb.toString());
            return;
        }
        sb.append("null,\"routes\":[");
        List<SkiRoute> routes = res.getRoutes();
        for (int rIdx = 0; rIdx < routes.size(); rIdx++) {
            if (rIdx > 0) sb.append(",");
            SkiRoute r = routes.get(rIdx);
            sb.append("{");
            sb.append("\"tradeOff\":\"").append(r.getTradeOff().name()).append("\",");
            sb.append("\"distanceMeters\":").append(r.getTotalDistanceMeters()).append(",");
            sb.append("\"durationSeconds\":").append(r.getTotalDurationSeconds()).append(",");
            sb.append("\"verticalDropMeters\":").append(r.getVerticalDropMeters()).append(",");
            sb.append("\"liftCount\":").append(r.getLiftCount()).append(",");
            sb.append("\"maxDifficulty\":\"").append(r.getMaxDifficulty().name()).append("\",");
            sb.append("\"edgeIdsUsed\":").append(r.getEdgeIdsUsed().toString()).append(",");
            sb.append("\"canonicalSignature\":[");
            for (int k = 0; k < r.getCanonicalEntitySignature().size(); k++) {
                if (k > 0) sb.append(",");
                sb.append("\"").append(esc(r.getCanonicalEntitySignature().get(k))).append("\"");
            }
            sb.append("],\"steps\":[");
            List<SkiRouteStep> steps = r.getSteps();
            for (int i = 0; i < steps.size(); i++) {
                if (i > 0) sb.append(",");
                SkiRouteStep s = steps.get(i);
                SkiRouteStep prev = i > 0 ? steps.get(i - 1) : null;
                boolean tier2 = prev != null
                    && prev.getManeuver().isSameRunContinuation()
                    && (prev.getKind() == StepKind.RUN || prev.getKind() == StepKind.BOWL)
                    && s.getKind() != StepKind.ARRIVE
                    && s.getKind() != StepKind.LIFT
                    && s.getKind() != StepKind.WALK;
                SkiManeuver m = s.getManeuver();
                String disp = RouteStepBuilder.INSTANCE.formatStepDisplayName(s, g.getManifest().getGrading_system(), true);
                String div = RouteStepBuilder.INSTANCE.formatDivergingIntersectionText(m.getDivergingBranches());
                sb.append("{");
                sb.append("\"index\":").append(i).append(",");
                sb.append("\"tier\":").append(tier2 ? 2 : 1).append(",");
                sb.append("\"kind\":\"").append(s.getKind().name()).append("\",");
                sb.append("\"name\":\"").append(esc(s.getName())).append("\",");
                sb.append("\"displayName\":\"").append(esc(disp)).append("\",");
                sb.append("\"primaryEntityId\":\"").append(esc(s.getPrimaryEntityId())).append("\",");
                sb.append("\"logicalEntityIds\":[");
                for (int j = 0; j < s.getLogicalEntityIds().size(); j++) {
                    if (j > 0) sb.append(",");
                    sb.append("\"").append(esc(s.getLogicalEntityIds().get(j))).append("\"");
                }
                sb.append("],");
                sb.append("\"distanceMeters\":").append(s.getDistanceMeters()).append(",");
                sb.append("\"durationSeconds\":").append(s.getDurationSeconds()).append(",");
                sb.append("\"eleDeltaMeters\":").append(s.getEleDeltaMeters()).append(",");
                sb.append("\"maneuverType\":\"").append(m.getType().name()).append("\",");
                sb.append("\"maneuverModifier\":\"").append(m.getModifier().name()).append("\",");
                sb.append("\"turnAngleDeg\":").append(m.getTurnAngleDeg()).append(",");
                sb.append("\"bearingBeforeDeg\":").append(m.getBearingBeforeDeg()).append(",");
                sb.append("\"bearingAfterDeg\":").append(m.getBearingAfterDeg()).append(",");
                sb.append("\"nextTitle\":\"").append(esc(m.getNextTitle())).append("\",");
                sb.append("\"sameRunContinuation\":").append(m.isSameRunContinuation()).append(",");
                sb.append("\"divergingText\":\"").append(esc(div)).append("\"");
                sb.append("}");
            }
            sb.append("]}");
        }
        sb.append("]}");
        System.out.println(sb.toString());
    }
}
"""


def _run_kotlin_router(
    pack: LoadedPack,
    origin: dict[str, Any],
    dest: dict[str, Any],
    args: argparse.Namespace,
    cp: str,
) -> dict[str, Any] | None:
    javac_bin = shutil.which("javac")
    java_bin = shutil.which("java")
    if not javac_bin or not java_bin:
        return None

    o_kind = "surface" if origin["kind"] == "surface" else "node"
    o_val = "0" if o_kind == "surface" else str(origin["node_id"])
    if dest["kind"] == "poi":
        d_kind, d_val, d_pref = "poi", str(dest["poi_id"]), "false"
    elif dest["kind"] == "entity":
        d_kind, d_val, d_pref = "entity", str(dest["logical_entity_id"]), str(bool(dest["prefer_top"])).lower()
    elif dest["kind"] == "node":
        # Exact node target via temporary entity/surface check: if a POI owns it, use poi; else surface
        d_kind, d_val, d_pref = "node", str(dest["node_id"]), "false"
    else:
        d_kind, d_val, d_pref = "surface", "0", "false"

    with tempfile.TemporaryDirectory(prefix="malamute-jvm-") as tmp:
        java_src = Path(tmp) / "MalamuteDiagBridge.java"
        java_src.write_text(JVM_BRIDGE_JAVA, encoding="utf-8")
        comp = subprocess.run([javac_bin, "-cp", cp, str(java_src)], capture_output=True, text=True)
        if comp.returncode != 0:
            return None
        cmd = [
            java_bin,
            "--enable-native-access=ALL-UNNAMED",
            "-cp",
            f"{tmp}{os.pathsep}{cp}",
            "MalamuteDiagBridge",
            str(pack.pack_dir),
            o_kind,
            o_val,
            str(origin["lat"]),
            str(origin["lon"]),
            d_kind,
            d_val,
            str(dest["label"]),
            d_pref,
            str(dest["lat"]),
            str(dest["lon"]),
            args.rider.upper(),
            args.max_diff.upper(),
            str(bool(args.avoid_catwalks)).lower(),
            str(bool(args.avoid_surface_lifts)).lower(),
            args.queue_wait.upper(),
            str(bool(args.avoid_moguls)).lower(),
            str(bool(args.avoid_glades)).lower(),
            ",".join(args.avoid or []),
        ]
        run = subprocess.run(cmd, capture_output=True, text=True)
        if run.returncode != 0 or not run.stdout.strip():
            return None
        return json.loads(run.stdout.strip().splitlines()[-1])


def _python_edge_eta_and_cost(
    pack: LoadedPack,
    edge: dict[str, Any],
    trade_off: str,
    args: argparse.Namespace,
) -> tuple[float, float]:
    wait_s = float(QUEUE_WAIT_SECONDS[args.queue_wait]) if edge["edge_kind"] == "LIFT_BOARD" else 0.0
    eta_s = edge["base_duration_s"] + wait_s
    mult = 1.0
    is_flat = bool(edge["is_catwalk"])
    if edge["edge_kind"] in ("RUN", "BOWL_EDGE"):
        if is_flat:
            if trade_off == "FEWEST_LIFTS" and args.avoid_catwalks:
                mult = max(mult, 4.5)
            elif trade_off == "FEWEST_LIFTS":
                mult = max(mult, 3.0)
            elif args.avoid_catwalks:
                mult = max(mult, 2.5)
        if trade_off == "EASIER":
            d = edge["difficulty"]
            diff_mult = {
                "green": 1.0,
                "blue": 1.35,
                "snow_park": 2.0,
                "red": 1.9 if pack.grading_system == "NA" else 2.4,
                "black": 5.0,
                "double_black": 10.0,
            }.get(d, 1.0)
            mult *= diff_mult
        if args.avoid_moguls and edge.get("is_mogul"):
            mult *= 4.0
        if args.avoid_glades and edge.get("is_gladed"):
            mult *= 4.0

    if edge["is_surface_lift"]:
        if trade_off == "FEWEST_LIFTS":
            mult *= 6.0
        elif args.avoid_surface_lifts:
            mult *= 5.0

    if edge["edge_kind"] == "LIFT_BOARD" and trade_off == "FEWEST_LIFTS":
        mult *= 3.0
    if edge["edge_kind"] == "WALK_CONNECTOR":
        mult *= 1.05

    lift_bias = 1800.0 if (trade_off == "FEWEST_LIFTS" and edge["edge_kind"] == "LIFT_BOARD") else 0.0
    return eta_s, eta_s * max(1.0, mult) + lift_bias


def _run_python_router(
    pack: LoadedPack,
    origin: dict[str, Any],
    dest: dict[str, Any],
    args: argparse.Namespace,
) -> dict[str, Any]:
    """Simplified pure-Python A* fallback approximation (omits 2-mode clip/unclip and RouteStepBuilder coalescing)."""
    if "node_id" not in origin:
        o_nid = min(
            (nid for nid, n in pack.nodes.items() if n["kind"] != "POI"),
            key=lambda nid: haversine_m(origin["lat"], origin["lon"], pack.nodes[nid]["lat"], pack.nodes[nid]["lon"]),
        )
    else:
        o_nid = int(origin["node_id"])

    if "node_id" not in dest:
        d_nid = min(
            (nid for nid, n in pack.nodes.items() if n["kind"] != "POI"),
            key=lambda nid: haversine_m(dest["lat"], dest["lon"], pack.nodes[nid]["lat"], pack.nodes[nid]["lon"]),
        )
    else:
        d_nid = int(dest["node_id"])

    tier_map = NA_TIER_RANK if pack.grading_system == "NA" else EU_TIER_RANK
    max_rank = DIFFICULTY_RANK[args.max_diff.lower()]
    avoid_set = set(args.avoid or [])
    dest_n = pack.nodes[d_nid]

    def solve(trade_off: str, cap_rank: int) -> list[int] | None:
        g_score: dict[int, float] = {o_nid: 0.0}
        came_from: dict[int, tuple[int, int]] = {}
        closed: set[int] = set()
        heap: list[tuple[float, int]] = [(0.0, o_nid)]
        while heap:
            _, u = heapq.heappop(heap)
            if u in closed:
                continue
            if u == d_nid:
                path_eids: list[int] = []
                cur = d_nid
                while cur in came_from:
                    prev_u, eid = came_from[cur]
                    path_eids.append(eid)
                    cur = prev_u
                path_eids.reverse()
                return path_eids
            closed.add(u)
            gu = g_score[u]
            for e in pack.out_edges.get(u, []):
                if e["logical_entity_id"] in avoid_set:
                    continue
                if e["edge_kind"] in ("RUN", "BOWL_EDGE"):
                    if tier_map.get(e["difficulty"], 2) > cap_rank:
                        continue
                v = e["to_node"]
                if v in closed:
                    continue
                _, cost = _python_edge_eta_and_cost(pack, e, trade_off, args)
                ng = gu + cost
                if ng < g_score.get(v, float("inf")):
                    g_score[v] = ng
                    came_from[v] = (u, e["edge_id"])
                    nv = pack.nodes[v]
                    h = haversine_m(nv["lat"], nv["lon"], dest_n["lat"], dest_n["lon"]) / pack.max_edge_speed_mps
                    heapq.heappush(heap, (ng + h, v))
        return None

    routes_out = []
    seen_sigs: set[tuple[str, ...]] = set()
    for strat in ("FASTEST", "EASIER", "FEWEST_LIFTS"):
        eids: list[int] | None = None
        if strat == "EASIER":
            for rnk in sorted({1, 2, 3, 4, 5}):
                if rnk <= max_rank:
                    eids = solve("EASIER", rnk)
                    if eids is not None:
                        break
        else:
            eids = solve(strat, max_rank)
        if not eids:
            continue
        sig_list: list[str] = []
        for eid in eids:
            lid = pack.edges[eid]["logical_entity_id"]
            if lid.startswith(("snap:", "walk:", "plaza:")):
                continue
            if not sig_list or sig_list[-1] != lid:
                sig_list.append(lid)
        sig_t = tuple(sig_list)
        if sig_t in seen_sigs:
            continue
        seen_sigs.add(sig_t)

        # Group contiguous entities for summary steps
        steps = []
        tot_dist = 0.0
        tot_dur = 0.0
        drop = 0.0
        lifts = 0
        for eid in eids:
            e = pack.edges[eid]
            eta_s, _ = _python_edge_eta_and_cost(pack, e, strat, args)
            tot_dist += e["length_m"]
            tot_dur += eta_s
            if e["edge_kind"] in ("RUN", "BOWL_EDGE") and e["ele_delta_m"] < 0:
                drop += -e["ele_delta_m"]
            if e["edge_kind"] == "LIFT_BOARD":
                lifts += 1
            if e["edge_kind"] in ("LIFT_BOARD", "LIFT_ALIGHT"):
                if steps and steps[-1]["kind"] == "LIFT":
                    steps[-1]["durationSeconds"] += eta_s
                continue
            skind = (
                "LIFT"
                if e["edge_kind"].startswith("LIFT_")
                else ("WALK" if e["edge_kind"] == "WALK_CONNECTOR" else "RUN")
            )
            if steps and steps[-1]["kind"] == skind and (
                skind == "WALK" or steps[-1]["primaryEntityId"] == e["logical_entity_id"]
            ):
                steps[-1]["distanceMeters"] += e["length_m"]
                steps[-1]["durationSeconds"] += eta_s
                steps[-1]["eleDeltaMeters"] += e["ele_delta_m"]
                if e["logical_entity_id"] not in steps[-1]["logicalEntityIds"]:
                    steps[-1]["logicalEntityIds"].append(e["logical_entity_id"])
            else:
                steps.append(
                    {
                        "index": len(steps),
                        "tier": 1,
                        "kind": skind,
                        "name": e["name"],
                        "displayName": e["name"],
                        "primaryEntityId": e["logical_entity_id"],
                        "logicalEntityIds": [e["logical_entity_id"]],
                        "distanceMeters": e["length_m"],
                        "durationSeconds": eta_s,
                        "eleDeltaMeters": e["ele_delta_m"],
                        "maneuverType": "CONTINUE",
                        "maneuverModifier": "STRAIGHT",
                        "turnAngleDeg": 0.0,
                        "bearingBeforeDeg": 0.0,
                        "bearingAfterDeg": 0.0,
                        "nextTitle": "",
                        "sameRunContinuation": False,
                        "divergingText": "",
                    }
                )
        ski_ranks = [
            tier_map.get(pack.edges[eid]["difficulty"], 1)
            for eid in eids
            if pack.edges[eid]["edge_kind"] in ("RUN", "BOWL_EDGE")
        ]
        max_rnk = max(ski_ranks, default=1)
        rank_label = {1: "GREEN", 2: "BLUE", 3: "RED", 4: "BLACK", 5: "DOUBLE_BLACK"}.get(max_rnk, "BLUE")
        routes_out.append(
            {
                "tradeOff": strat,
                "distanceMeters": tot_dist,
                "durationSeconds": tot_dur,
                "verticalDropMeters": drop,
                "liftCount": lifts,
                "maxDifficulty": rank_label,
                "edgeIdsUsed": eids,
                "canonicalSignature": list(sig_t),
                "steps": steps,
            }
        )

    return {
        "engine": "python",
        "failureReason": None if routes_out else "No open route found",
        "routes": routes_out,
    }


def detect_route_anomalies(pack: LoadedPack, route: dict[str, Any]) -> list[str]:
    flags: list[str] = []
    steps = route.get("steps", [])
    eids = route.get("edgeIdsUsed", [])

    for e_id in eids:
        e = pack.edges.get(e_id)
        if e and e["logical_entity_id"].startswith("walk:") and e["ele_delta_m"] > 3.0:
            flags.append(
                f"UPHILL_WALK_SPOKE: edge {e_id} ({e['logical_entity_id']}) climbs +{e['ele_delta_m']:.1f}m over {e['length_m']:.1f}m"
            )
        if (
            e
            and e["edge_kind"] == "WALK_CONNECTOR"
            and e["logical_entity_id"].startswith("snap:")
            and e["length_m"] >= 10.0
            and abs(e["ele_delta_m"]) / e["length_m"] > 0.15
        ):
            flags.append(
                f"STEEP_SNAP_CONNECTOR: edge {e_id} ({e['logical_entity_id']}) dEle={e['ele_delta_m']:+.1f}m over {e['length_m']:.1f}m"
            )

    for i, s in enumerate(steps):
        if s["kind"] in ("RUN", "BOWL") and s["distanceMeters"] < 35.0 and not s.get("sameRunContinuation"):
            flags.append(
                f"MICRO_RUN_SLIVER: step[{i}] '{s['name']}' ({s['primaryEntityId']}) is only {s['distanceMeters']:.1f}m ({s['durationSeconds']:.1f}s)"
            )
        if s["kind"] == "WALK" and s["eleDeltaMeters"] > 5.0:
            flags.append(
                f"UPHILL_WALK_STEP: step[{i}] '{s['displayName']}' climbs +{s['eleDeltaMeters']:.1f}m over {s['distanceMeters']:.1f}m"
            )
        if abs(s.get("turnAngleDeg", 0.0)) >= 135.0 and s["kind"] != "ARRIVE":
            flags.append(
                f"SHARP_HUB_REVERSAL: step[{i}] '{s['name']}' exits with {s['maneuverModifier']} ({s['turnAngleDeg']:+.1f}°)"
            )
        if (
            0 < i < len(steps) - 1
            and s["kind"] in ("RUN", "BOWL")
            and s["distanceMeters"] < 50.0
            and steps[i - 1]["kind"] == "WALK"
            and steps[i + 1]["kind"] == "WALK"
        ):
            flags.append(
                f"WALK_SKI_WALK_PINGPONG: step[{i-1}] WALK -> step[{i}] RUN '{s['name']}' ({s['distanceMeters']:.1f}m) -> step[{i+1}] WALK"
            )
        if (
            s["kind"] == "LIFT"
            and i + 1 < len(steps)
            and steps[i + 1]["kind"] in ("RUN", "BOWL")
            and steps[i + 1]["logicalEntityIds"]
            and steps[i + 1]["logicalEntityIds"][0].startswith("walk:")
            and abs(s.get("turnAngleDeg", 0.0)) >= 20.0
        ):
            w_lid = steps[i + 1]["logicalEntityIds"][0]
            flags.append(
                f"ABSORBED_WALK_UNLOAD_SKEW: step[{i}] LIFT '{s['name']}' unload maneuver ({s['maneuverModifier']} {s['turnAngleDeg']:+.1f}°) "
                f"is measured against radial connector {w_lid} prepended onto step[{i+1}] '{steps[i+1]['name']}'"
            )
    return flags


def cmd_route(pack: LoadedPack, args: argparse.Namespace) -> int:
    origin = resolve_endpoint_spec(pack, args.origin, is_origin=True)
    dest = resolve_endpoint_spec(pack, args.dest, is_origin=False)

    res: dict[str, Any] | None = None
    if args.engine in ("auto", "kotlin"):
        cp = _discover_kotlin_classpath()
        if cp is not None:
            res = _run_kotlin_router(pack, origin, dest, args, cp)
        elif args.engine == "kotlin":
            raise RuntimeError(
                "Kotlin classes not found under "
                "android/app/build/intermediates/built_in_kotlinc/debug/compileDebugKotlin/classes "
                "(or legacy android/app/build/tmp/kotlin-classes/debug). "
                "Build once or pass --engine python."
            )

    if res is None:
        res = _run_python_router(pack, origin, dest, args)

    for r in res.get("routes", []):
        r["anomalies"] = detect_route_anomalies(pack, r)

    if args.json:
        print(json.dumps({"resort_id": pack.resort_id, "origin": origin, "destination": dest, **res}, indent=2))
        return 0

    print(
        f"=== Route Diagnostic [{pack.resort_id} | engine={res['engine']}] ===\n"
        f"  From: {origin['label']} ({origin['kind']}, lat={origin['lat']:.5f}, lon={origin['lon']:.5f})\n"
        f"  To  : {dest['label']} ({dest['kind']}, lat={dest['lat']:.5f}, lon={dest['lon']:.5f})"
    )
    if res.get("failureReason"):
        print(f"  FAILURE: {res['failureReason']}")
        return 1

    for r in res["routes"]:
        print(
            f"\n--- [{r['tradeOff']}] dist={r['distanceMeters']:.1f}m "
            f"dur={r['durationSeconds']:.1f}s ({r['durationSeconds']/60.0:.1f} min) "
            f"drop={r['verticalDropMeters']:.1f}m lifts={r['liftCount']} maxDiff={r['maxDifficulty']} "
            f"steps={len(r['steps'])} edges={len(r['edgeIdsUsed'])} ---"
        )
        if args.raw_edges:
            print("  RAW EDGES:")
            for eid in r["edgeIdsUsed"]:
                e = pack.edges.get(eid)
                if not e:
                    print(f"    eid={eid} (virtual)")
                    continue
                nf = pack.nodes[e["from_node"]]
                nt = pack.nodes[e["to_node"]]
                spd = e["length_m"] / max(0.01, e["base_duration_s"])
                print(
                    f"    eid={eid:5d} {e['edge_kind']:<14s} {e['logical_entity_id']:<18s} '{e['name']}' "
                    f"diff={e['difficulty']:<6s} {e['from_node']}({nf['ele_m']:.1f}m)->{e['to_node']}({nt['ele_m']:.1f}m) "
                    f"len={e['length_m']:6.1f}m dur={e['base_duration_s']:5.1f}s spd={spd:4.1f}m/s dEle={e['ele_delta_m']:+5.1f}m"
                )
        print("  STEPS:")
        for s in r["steps"]:
            t_badge = f"T{s['tier']}"
            div_part = f" div='{s['divergingText']}'" if s.get("divergingText") else ""
            print(
                f"    [{s['index']:2d}] [{t_badge}] {s['kind']:<6s} '{s['name']}' (disp='{s['displayName']}') "
                f"dist={s['distanceMeters']:6.1f}m dur={s['durationSeconds']:5.1f}s dEle={s['eleDeltaMeters']:+5.1f}m "
                f"entities={s['logicalEntityIds']} -> {s['maneuverType']}/{s['maneuverModifier']} "
                f"({s['turnAngleDeg']:+.1f}°){div_part}"
            )
        if r.get("anomalies"):
            print("  ANOMALIES:")
            for a in r["anomalies"]:
                print(f"    ! {a}")
    return 0


def build_parser() -> argparse.ArgumentParser:
    p = argparse.ArgumentParser(
        prog="diagnose_route.py",
        description=__doc__,
        formatter_class=argparse.RawDescriptionHelpFormatter,
    )
    p.add_argument(
        "--pack",
        default="heavenly",
        help="Resort ID (e.g. 'heavenly'), path to .skipack, or extracted pack directory (default: heavenly).",
    )
    p.add_argument(
        "--all-packs",
        action="store_true",
        help="Run --audit across all .skipack files in compiler/build/.",
    )
    p.add_argument("--search", metavar="QUERY", help="Search POIs, lifts, and runs in --pack.")
    p.add_argument(
        "--hub",
        metavar="SPEC",
        help="Inspect nodes, connectors, stations, and runs around a POI/lift/node/lat,lon hub.",
    )
    p.add_argument(
        "--radius",
        type=float,
        default=400.0,
        help="Radius in meters for --hub neighborhood dump (default: 400).",
    )
    p.add_argument(
        "--from",
        dest="origin",
        metavar="SPEC",
        help="Route origin: POI name, 'Lift Name:top|:base', 'Run Name:top|:bottom', 'node:<id>', or 'lat,lon'.",
    )
    p.add_argument(
        "--to",
        dest="dest",
        metavar="SPEC",
        help="Route destination: POI name, 'Lift Name[:base|:top]', 'Run Name[:top|:bottom]', 'node:<id>', or 'lat,lon'.",
    )
    p.add_argument(
        "--audit",
        action="store_true",
        help="Audit synthetic walk:*/snap:* connectors, uphill hikes, and hub structure.",
    )
    p.add_argument(
        "--engine",
        choices=["auto", "kotlin", "python"],
        default="auto",
        help="Routing engine for --from/--to: 'auto' uses compiled Kotlin SkiRouter+RouteStepBuilder when present (default: auto).",
    )
    p.add_argument("--raw-edges", action="store_true", help="Print every traversed graph edge on --from/--to.")
    p.add_argument("--rider", choices=["skier", "snowboarder"], default="skier")
    p.add_argument(
        "--max-diff",
        choices=["green", "blue", "red", "black", "double_black"],
        default="double_black",
    )
    p.add_argument(
        "--avoid-catwalks",
        action=argparse.BooleanOptionalAction,
        default=None,
        help="Avoid flat traverses/catwalks (defaults to true for --rider snowboarder, false for skier).",
    )
    p.add_argument(
        "--avoid-surface-lifts",
        action=argparse.BooleanOptionalAction,
        default=None,
        help="Avoid T-bars & surface lifts (defaults to true for --rider snowboarder, false for skier).",
    )
    p.add_argument("--avoid-moguls", action="store_true", help="Apply 4.0x soft penalty to mapped mogul runs.")
    p.add_argument("--avoid-glades", action="store_true", help="Apply 4.0x soft penalty to mapped gladed runs.")
    p.add_argument("--queue-wait", choices=["quiet", "normal", "busy"], default="normal")
    p.add_argument("--avoid", action="append", default=[], help="Logical entity ID to block (repeatable).")
    p.add_argument("--json", action="store_true", help="Emit structured JSON output.")
    return p


def main(argv: list[str] | None = None) -> int:
    parser = build_parser()
    args = parser.parse_args(argv)
    if args.avoid_catwalks is None:
        args.avoid_catwalks = args.rider == "snowboarder"
    if args.avoid_surface_lifts is None:
        args.avoid_surface_lifts = args.rider == "snowboarder"

    if args.all_packs:
        packs = sorted(DEFAULT_BUILD_DIR.glob("*.skipack"))
        if not packs:
            print(f"Error: No .skipack files found in {DEFAULT_BUILD_DIR}", file=sys.stderr)
            return 2
        return cmd_audit(packs, args.json)

    if not (args.search is not None or args.hub is not None or (args.origin and args.dest) or args.audit):
        parser.print_help(sys.stderr)
        return 2

    pack_path = resolve_pack_path(args.pack)
    if args.audit and not (args.search is not None or args.hub is not None or (args.origin and args.dest)):
        return cmd_audit([pack_path], args.json)

    pack = LoadedPack(pack_path)
    try:
        if args.search is not None:
            return cmd_search(pack, args.search, args.json)
        if args.hub is not None:
            return cmd_hub_inspect(pack, args.hub, args.radius, args.json)
        if args.origin and args.dest:
            return cmd_route(pack, args)
    finally:
        pack.close()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
