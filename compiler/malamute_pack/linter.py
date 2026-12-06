"""Deterministic topology & metadata linter for compiled .skipack archives."""

from __future__ import annotations

import json
import math
import re
import sqlite3
import tempfile
import zipfile
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

import rustworkx as rx
from shapely import STRtree
from shapely.geometry import Point

from .graph_builder import is_synthetic_entity_id, is_unnamed_entity_name
from .patches import haversine_m

SEVERITY_ORDER = {"ERROR": 3, "WARN": 2, "INFO": 1}

GENERIC_POI_NAMES = {
    "",
    "information",
    "info",
    "station",
    "lift station",
    "shelter",
    "parking",
    "toilets",
    "restroom",
    "restrooms",
    "restaurant",
    "cafe",
    "bar",
    "lodge",
    "tickets",
    "ticket office",
    "first aid",
    "ski school",
}

LODGE_BASE_RE = re.compile(r"\b(lodge|chalet|daylodge)\b", re.IGNORECASE)
GONDOLA_NAME_RE = re.compile(
    r"\b(gondola|tram|tramway|cable\s*car|funitel|cabriolet|mixed\s*lift)\b",
    re.IGNORECASE,
)
_is_unnamed = is_unnamed_entity_name


@dataclass(frozen=True)
class LintNode:
    node_id: int
    lat: float
    lon: float
    ele_m: float
    node_kind: str


@dataclass(frozen=True)
class LintEdge:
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
    is_mogul: int = 0
    is_gladed: int = 0


@dataclass(frozen=True)
class LintPoi:
    poi_id: int
    name: str
    category: str
    lat: float
    lon: float
    anchor_node_id: int


@dataclass(frozen=True)
class LintFinding:
    code: str
    severity: str  # "ERROR" | "WARN" | "INFO"
    resort_id: str
    entity_id: str | None
    name: str | None
    message: str
    lat: float | None = None
    lon: float | None = None
    ele_m: float | None = None
    metrics: dict[str, Any] = field(default_factory=dict)

    def to_dict(self) -> dict[str, Any]:
        out: dict[str, Any] = {
            "code": self.code,
            "severity": self.severity,
            "resort_id": self.resort_id,
            "entity_id": self.entity_id,
            "name": self.name,
            "message": self.message,
        }
        if self.lat is not None:
            out["lat"] = round(self.lat, 6)
        if self.lon is not None:
            out["lon"] = round(self.lon, 6)
        if self.ele_m is not None:
            out["ele_m"] = round(self.ele_m, 2)
        if self.metrics:
            out["metrics"] = self.metrics
        return out


@dataclass
class LintReport:
    resort_id: str
    resort_name: str
    pack_path: str
    node_count: int
    edge_count: int
    main_scc_nodes: int
    main_scc_ratio: float
    primary_lodge: dict[str, Any] | None
    counts: dict[str, int]
    findings: list[LintFinding]

    def to_dict(self) -> dict[str, Any]:
        return {
            "resort_id": self.resort_id,
            "resort_name": self.resort_name,
            "pack_path": self.pack_path,
            "node_count": self.node_count,
            "edge_count": self.edge_count,
            "main_scc_nodes": self.main_scc_nodes,
            "main_scc_ratio": round(self.main_scc_ratio, 4),
            "primary_lodge": self.primary_lodge,
            "counts": dict(self.counts),
            "findings": [f.to_dict() for f in self.findings],
        }


def effective_poi_base_category(category: str, name: str) -> str:
    cat = (category or "").strip().lower()
    if cat in ("lodge", "alpine_hut", "chalet"):
        return "lodge"
    if cat in ("building", "hotel", "restaurant", "cafe") and LODGE_BASE_RE.search(name or ""):
        return "lodge"
    return cat


class _GeoNearestIndex:
    """Fast local-equirectangular STRtree nearest-neighbor lookup with exact haversine distance."""

    def __init__(self, target_nodes: list[LintNode]) -> None:
        self._nodes = target_nodes
        if not target_nodes:
            self._tree = None
            self._lat0 = 0.0
            self._lon0 = 0.0
            self._cos_lat = 1.0
            return
        self._lat0 = sum(n.lat for n in target_nodes) / len(target_nodes)
        self._lon0 = sum(n.lon for n in target_nodes) / len(target_nodes)
        self._cos_lat = max(math.cos(math.radians(self._lat0)), 0.1)
        pts = [Point(self._to_xy(n.lat, n.lon)) for n in target_nodes]
        self._tree = STRtree(pts)

    def _to_xy(self, lat: float, lon: float) -> tuple[float, float]:
        return (
            (lon - self._lon0) * 111320.0 * self._cos_lat,
            (lat - self._lat0) * 110540.0,
        )

    def nearest_distance_m(self, lat: float, lon: float) -> float:
        if not self._nodes or self._tree is None:
            return float("inf")
        q = Point(self._to_xy(lat, lon))
        idx = int(self._tree.nearest(q))
        target = self._nodes[idx]
        return haversine_m(lat, lon, target.lat, target.lon)


def lint_skipack(skipack_path: Path) -> LintReport:
    if not skipack_path.exists():
        raise FileNotFoundError(f"Missing skipack: {skipack_path}")
    with tempfile.TemporaryDirectory() as tmp:
        tmp_dir = Path(tmp)
        with zipfile.ZipFile(skipack_path, "r") as zf:
            names = set(zf.namelist())
            for req in ("manifest.json", "graph.sqlite"):
                if req not in names:
                    raise ValueError(f"{skipack_path.name} missing required entry '{req}'")
            zf.extract("manifest.json", tmp_dir)
            zf.extract("graph.sqlite", tmp_dir)
        manifest = json.loads((tmp_dir / "manifest.json").read_text(encoding="utf-8"))
        return lint_graph_sqlite(
            tmp_dir / "graph.sqlite",
            manifest=manifest,
            pack_path=str(skipack_path),
        )


def lint_graph_sqlite(
    graph_sqlite_path: Path,
    manifest: dict[str, Any] | None = None,
    pack_path: str = "",
) -> LintReport:
    manifest = manifest or {}
    resort_id = str(manifest.get("resort_id") or graph_sqlite_path.stem)
    resort_name = str(manifest.get("name") or resort_id)

    conn = sqlite3.connect(graph_sqlite_path)
    try:
        edge_cols = {str(r[1]).lower() for r in conn.execute("PRAGMA table_info(edges)").fetchall()}
        bowl_cols = {str(r[1]).lower() for r in conn.execute("PRAGMA table_info(bowls)").fetchall()}
        node_rows = conn.execute(
            "SELECT node_id, lat, lon, ele_m, node_kind FROM nodes"
        ).fetchall()
        has_edge_mogul = "is_mogul" in edge_cols
        has_edge_gladed = "is_gladed" in edge_cols
        extra_edge_cols = (
            f"{'is_mogul' if has_edge_mogul else '0 AS is_mogul'}, "
            f"{'is_gladed' if has_edge_gladed else '0 AS is_gladed'}"
        )
        edge_rows = conn.execute(
            f"""SELECT edge_id, from_node, to_node, logical_entity_id, edge_kind, name,
                      piste_ref, difficulty, base_duration_s, length_m, ele_delta_m,
                      avg_grade, is_catwalk, is_surface_lift, allow_download,
                      {extra_edge_cols}
               FROM edges"""
        ).fetchall()
        poi_rows = conn.execute(
            "SELECT poi_id, name, category, lat, lon, anchor_node_id FROM pois"
        ).fetchall()
        if "is_gladed" in bowl_cols:
            bowl_stats_row = conn.execute(
                "SELECT COUNT(*), COALESCE(SUM(CASE WHEN is_gladed = 1 THEN 1 ELSE 0 END), 0) FROM bowls"
            ).fetchone()
        else:
            bowl_stats_row = conn.execute("SELECT COUNT(*), 0 FROM bowls").fetchone()
        bowls_count = int(bowl_stats_row[0] or 0) if bowl_stats_row else 0
        gladed_bowls_count = int(bowl_stats_row[1] or 0) if bowl_stats_row else 0
    finally:
        conn.close()

    nodes: dict[int, LintNode] = {
        int(r[0]): LintNode(int(r[0]), float(r[1]), float(r[2]), float(r[3]), str(r[4]))
        for r in node_rows
    }
    edges: list[LintEdge] = [
        LintEdge(
            edge_id=int(r[0]),
            from_node=int(r[1]),
            to_node=int(r[2]),
            logical_entity_id=str(r[3]),
            edge_kind=str(r[4]),
            name=str(r[5] or ""),
            piste_ref=str(r[6] or ""),
            difficulty=str(r[7] or ""),
            base_duration_s=float(r[8]),
            length_m=float(r[9]),
            ele_delta_m=float(r[10]),
            avg_grade=float(r[11]),
            is_catwalk=int(r[12]),
            is_surface_lift=int(r[13]),
            allow_download=int(r[14]),
            is_mogul=int(r[15]),
            is_gladed=int(r[16]),
        )
        for r in edge_rows
    ]
    pois: list[LintPoi] = [
        LintPoi(int(r[0]), str(r[1] or ""), str(r[2] or ""), float(r[3]), float(r[4]), int(r[5]))
        for r in poi_rows
    ]

    findings: list[LintFinding] = []
    if not nodes or not edges:
        findings.append(
            LintFinding(
                code="EMPTY_GRAPH",
                severity="ERROR",
                resort_id=resort_id,
                entity_id=None,
                name=resort_name,
                message="graph.sqlite contains empty nodes or edges table",
            )
        )
        return _build_report(resort_id, resort_name, pack_path, len(nodes), len(edges), 0, 0.0, None, findings)

    g = rx.PyDiGraph()
    nid_to_idx: dict[int, int] = {nid: g.add_node(nid) for nid in nodes}
    out_edges: dict[int, list[LintEdge]] = {}
    in_edges: dict[int, list[LintEdge]] = {}
    poi_walk_len_by_entity: dict[str, float] = {}

    for e in edges:
        if e.from_node in nid_to_idx and e.to_node in nid_to_idx:
            g.add_edge(nid_to_idx[e.from_node], nid_to_idx[e.to_node], e.edge_id)
        out_edges.setdefault(e.from_node, []).append(e)
        in_edges.setdefault(e.to_node, []).append(e)
        if e.logical_entity_id.startswith("poi_walk:"):
            poi_walk_len_by_entity.setdefault(e.logical_entity_id, e.length_m)

    sccs = rx.strongly_connected_components(g)
    main_scc_idx = set(max(sccs, key=len)) if sccs else set()
    main_scc_nids = {nid for nid, idx in nid_to_idx.items() if idx in main_scc_idx}
    main_scc_ratio = len(main_scc_nids) / max(len(nodes), 1)
    main_scc_nodes_list = [nodes[nid] for nid in main_scc_nids]
    main_index = _GeoNearestIndex(main_scc_nodes_list)

    if main_scc_ratio < 0.50:
        findings.append(
            LintFinding(
                code="LOW_MAIN_SCC_COVERAGE",
                severity="ERROR",
                resort_id=resort_id,
                entity_id=None,
                name=resort_name,
                message=f"Main SCC covers only {main_scc_ratio:.1%} ({len(main_scc_nids)}/{len(nodes)}) of graph",
                metrics={"main_scc_nodes": len(main_scc_nids), "total_nodes": len(nodes)},
            )
        )

    # Reverse & forward reachability from main_scc
    can_reach_main = set(main_scc_nids)
    stack = list(main_scc_nids)
    while stack:
        cur = stack.pop()
        for e in in_edges.get(cur, ()):
            if e.from_node not in can_reach_main:
                can_reach_main.add(e.from_node)
                stack.append(e.from_node)

    reachable_from_main = set(main_scc_nids)
    stack = list(main_scc_nids)
    while stack:
        cur = stack.pop()
        for e in out_edges.get(cur, ()):
            if e.to_node not in reachable_from_main:
                reachable_from_main.add(e.to_node)
                stack.append(e.to_node)

    # Escape set: main_scc | lift board/ride nodes | accessible base POIs
    lift_escape_nids = {
        e.from_node for e in edges if e.edge_kind in ("LIFT_BOARD", "LIFT_RIDE")
    }
    base_poi_anchors: set[int] = set()
    for p in pois:
        eff_cat = effective_poi_base_category(p.category, p.name)
        if eff_cat in ("lodge", "parking", "restaurant", "cafe") and p.anchor_node_id in main_scc_nids:
            base_poi_anchors.add(p.anchor_node_id)

    escape_seeds = main_scc_nids | lift_escape_nids | base_poi_anchors
    can_reach_escape = set(escape_seeds)
    stack = list(escape_seeds)
    while stack:
        cur = stack.pop()
        for e in in_edges.get(cur, ()):
            if e.from_node not in can_reach_escape:
                can_reach_escape.add(e.from_node)
                stack.append(e.from_node)
    escape_index = _GeoNearestIndex([nodes[nid] for nid in can_reach_escape])
    reachable_from_main_index = _GeoNearestIndex([nodes[nid] for nid in reachable_from_main])

    routable_eles = [n.ele_m for n in nodes.values() if n.node_kind != "POI"]
    min_base_ele = min(routable_eles) if routable_eles else min(n.ele_m for n in nodes.values())

    # 1. Graph islands (weakly connected components outside main_wcc containing RUN/BOWL_EDGE/LIFT_RIDE)
    ug = g.to_undirected()
    wccs = rx.connected_components(ug)
    main_wcc_idx = next((wc for wc in wccs if wc & main_scc_idx), set())
    for wc in wccs:
        if wc == main_wcc_idx:
            continue
        wnids = {nid for nid, idx in nid_to_idx.items() if idx in wc}
        w_edges = [e for nid in wnids for e in out_edges.get(nid, ())]
        ski_edges = [e for e in w_edges if e.edge_kind in ("RUN", "BOWL_EDGE", "LIFT_RIDE")]
        if not ski_edges:
            continue
        entity_ids = sorted({e.logical_entity_id for e in ski_edges})
        names = sorted({e.name for e in ski_edges if e.name.strip()})
        avg_lat = sum(nodes[nid].lat for nid in wnids) / len(wnids)
        avg_lon = sum(nodes[nid].lon for nid in wnids) / len(wnids)
        nearest_dist = min(
            main_index.nearest_distance_m(nodes[nid].lat, nodes[nid].lon) for nid in wnids
        )
        has_major_named_lift = any(
            e.edge_kind == "LIFT_RIDE"
            and not is_unnamed_entity_name(e.name)
            and abs(nodes[e.to_node].ele_m - nodes[e.from_node].ele_m) >= 30.0
            for e in ski_edges
        )
        severity = "ERROR" if (len(wnids) >= 100 or has_major_named_lift) else "WARN"
        findings.append(
            LintFinding(
                code="GRAPH_ISLAND",
                severity=severity,
                resort_id=resort_id,
                entity_id=", ".join(entity_ids[:5]) + ("..." if len(entity_ids) > 5 else ""),
                name=", ".join(names[:4]) + ("..." if len(names) > 4 else ""),
                message=(
                    f"Disconnected island with {len(wnids)} nodes ({len(entity_ids)} entities: "
                    f"{', '.join(names[:3] or entity_ids[:3])}), {nearest_dist:.0f}m from main_scc"
                ),
                lat=avg_lat,
                lon=avg_lon,
                metrics={
                    "node_count": len(wnids),
                    "entity_ids": entity_ids,
                    "names": names,
                    "nearest_main_scc_m": round(nearest_dist, 1),
                },
            )
        )

    # 2. Mid-mountain run dead ends (sink nodes/SCCs at ele > min_base_ele + 60m with zero escape path)
    # Detect both 0-out-degree sinks and small non-escaping terminal SCCs.
    for scc in sccs:
        scc_nids = {nid for nid, idx in nid_to_idx.items() if idx in scc}
        if scc_nids & can_reach_escape:
            continue
        has_external_out = any(
            e.to_node not in scc_nids
            for nid in scc_nids
            for e in out_edges.get(nid, ())
        )
        if has_external_out:
            continue
        incoming_runs = [
            e
            for nid in scc_nids
            for e in in_edges.get(nid, ())
            if e.edge_kind == "RUN" and e.from_node not in scc_nids
        ]
        internal_runs = [
            e
            for nid in scc_nids
            for e in out_edges.get(nid, ())
            if e.edge_kind == "RUN"
        ]
        run_edges = incoming_runs or internal_runs
        if not run_edges:
            continue
        rep_nid = min(scc_nids, key=lambda nid: nodes[nid].ele_m)
        rep_node = nodes[rep_nid]
        if rep_node.ele_m <= min_base_ele + 60.0:
            continue
        nearest_escape = escape_index.nearest_distance_m(rep_node.lat, rep_node.lon)
        diffs = sorted({e.difficulty for e in run_edges})
        run_names = sorted({e.name for e in run_edges if e.name.strip()})
        run_ids = sorted({e.logical_entity_id for e in run_edges})
        is_easy_trap = any(d in ("green", "blue") for d in diffs) and nearest_escape > 250.0
        severity = "ERROR" if is_easy_trap else "WARN"
        findings.append(
            LintFinding(
                code="MID_MOUNTAIN_DEAD_END",
                severity=severity,
                resort_id=resort_id,
                entity_id=", ".join(run_ids),
                name=", ".join(run_names) or ", ".join(run_ids),
                message=(
                    f"Mid-mountain dead end on {', '.join(run_names or run_ids)} "
                    f"(+{rep_node.ele_m - min_base_ele:.0f}m above base, diff={'/'.join(diffs)}, "
                    f"{nearest_escape:.0f}m from escape)"
                ),
                lat=rep_node.lat,
                lon=rep_node.lon,
                ele_m=rep_node.ele_m,
                metrics={
                    "ele_above_base_m": round(rep_node.ele_m - min_base_ele, 1),
                    "nearest_escape_m": round(nearest_escape, 1),
                    "difficulties": diffs,
                    "sink_node_id": rep_nid,
                },
            )
        )

    # 3. Unreachable run starts / summit gaps (WARN) + UNROUTABLE_CANYON_CLUSTER + MISSING_BOWL_COVERAGE
    runs_by_lid: dict[str, list[LintEdge]] = {}
    for e in edges:
        if (
            e.edge_kind in ("RUN", "BOWL_EDGE")
            and not is_synthetic_entity_id(e.logical_entity_id)
            and not is_unnamed_entity_name(e.name)
        ):
            runs_by_lid.setdefault(e.logical_entity_id, []).append(e)

    # Pre-index main_scc lift bases for drainage clustering
    lift_bases_main: list[tuple[str, str, LintNode]] = []
    for e in edges:
        if (
            e.edge_kind == "LIFT_BOARD"
            and e.logical_entity_id.startswith("lift:")
            and e.from_node in main_scc_nids
            and e.from_node in nodes
        ):
            lift_bases_main.append((e.logical_entity_id, e.name or e.logical_entity_id, nodes[e.from_node]))

    unroutable_runs: list[dict[str, Any]] = []
    expert_or_gladed_run_count = 0

    for lid, ledges in sorted(runs_by_lid.items()):
        is_gladed_run = any(e.is_gladed == 1 for e in ledges)
        is_expert_run = any(e.difficulty in ("black", "double_black") for e in ledges)
        if is_gladed_run or is_expert_run:
            expert_or_gladed_run_count += 1

        top_edge = max(ledges, key=lambda e: nodes[e.from_node].ele_m)
        top_nid = top_edge.from_node
        if top_nid in reachable_from_main:
            continue
        total_len = sum(max(e.length_m, 0.0) for e in ledges)
        reachable_len = sum(
            max(e.length_m, 0.0) for e in ledges if e.from_node in reachable_from_main
        )
        reachable_frac = reachable_len / max(total_len, 1e-6)
        top_node = nodes[top_nid]
        nearest_reach = reachable_from_main_index.nearest_distance_m(top_node.lat, top_node.lon)
        gap_kind = "summit_gap" if reachable_frac >= 0.50 else "unreachable_run"
        if gap_kind == "summit_gap":
            msg = (
                f"Top entry unreachable ({reachable_frac:.0%} reachable) "
                f"from main_scc for '{top_edge.name}' ({lid}), {nearest_reach:.0f}m gap"
            )
        elif reachable_len > 0.0:
            msg = (
                f"Run effectively unreachable ({reachable_frac:.0%} exit apron reachable) "
                f"from main_scc for '{top_edge.name}' ({lid}), {nearest_reach:.0f}m gap"
            )
        else:
            msg = f"Entire run unreachable from main_scc for '{top_edge.name}' ({lid}), {nearest_reach:.0f}m gap"
        findings.append(
            LintFinding(
                code="UNREACHABLE_RUN_START",
                severity="WARN",
                resort_id=resort_id,
                entity_id=lid,
                name=top_edge.name,
                message=msg,
                lat=top_node.lat,
                lon=top_node.lon,
                ele_m=top_node.ele_m,
                metrics={
                    "gap_kind": gap_kind,
                    "nearest_reachable_m": round(nearest_reach, 1),
                    "reachable_fraction": round(reachable_frac, 4),
                    "is_gladed": is_gladed_run,
                },
            )
        )
        if gap_kind == "unreachable_run":
            bot_edge = min(ledges, key=lambda e: nodes[e.to_node].ele_m)
            bot_node = nodes[bot_edge.to_node]
            bot_in_main = bot_node.node_id in can_reach_main
            drain_lift_id = ""
            drain_lift_name = ""
            if lift_bases_main:
                best_lb = min(
                    lift_bases_main,
                    key=lambda item: haversine_m(bot_node.lat, bot_node.lon, item[2].lat, item[2].lon),
                )
                if haversine_m(bot_node.lat, bot_node.lon, best_lb[2].lat, best_lb[2].lon) <= 450.0:
                    drain_lift_id = best_lb[0]
                    drain_lift_name = best_lb[1]
            unroutable_runs.append(
                {
                    "lid": lid,
                    "name": top_edge.name,
                    "lat": top_node.lat,
                    "lon": top_node.lon,
                    "ele_m": top_node.ele_m,
                    "is_gladed": is_gladed_run,
                    "is_expert": is_expert_run,
                    "bot_in_main": bot_in_main,
                    "drain_lift_id": drain_lift_id,
                    "drain_lift_name": drain_lift_name,
                    "nearest_reach_m": nearest_reach,
                }
            )

    has_canyon_cluster_warn_or_err = False
    if len(unroutable_runs) >= 4:
        parent_c = list(range(len(unroutable_runs)))

        def _find_c(x: int) -> int:
            while parent_c[x] != x:
                parent_c[x] = parent_c[parent_c[x]]
                x = parent_c[x]
            return x

        for i in range(len(unroutable_runs)):
            ri = unroutable_runs[i]
            for j in range(i + 1, len(unroutable_runs)):
                rj = unroutable_runs[j]
                d_top = haversine_m(ri["lat"], ri["lon"], rj["lat"], rj["lon"])
                same_drain = (
                    ri["drain_lift_id"] != ""
                    and ri["drain_lift_id"] == rj["drain_lift_id"]
                    and d_top <= 900.0
                )
                if d_top <= 350.0 or same_drain:
                    pi, pj = _find_c(i), _find_c(j)
                    if pi != pj:
                        parent_c[pj] = pi

        clusters_by_root: dict[int, list[dict[str, Any]]] = {}
        for i, item in enumerate(unroutable_runs):
            clusters_by_root.setdefault(_find_c(i), []).append(item)

        for cluster in clusters_by_root.values():
            if len(cluster) < 4:
                continue
            has_canyon_cluster_warn_or_err = True
            gladed_cnt = sum(1 for r in cluster if r["is_gladed"])
            drain_cnt = sum(1 for r in cluster if r["bot_in_main"])
            expert_cnt = sum(1 for r in cluster if r["is_expert"])
            avg_lat = sum(r["lat"] for r in cluster) / len(cluster)
            avg_lon = sum(r["lon"] for r in cluster) / len(cluster)
            avg_ele = sum(r["ele_m"] for r in cluster) / len(cluster)
            sample_names = [r["name"] for r in cluster[:5]]
            drain_names = sorted({r["drain_lift_name"] for r in cluster if r["drain_lift_name"]})
            is_canyon_error = gladed_cnt >= 6 and (drain_cnt >= 4 or len(cluster) >= 12)
            c_sev = "ERROR" if is_canyon_error else "WARN"
            drain_note = f" draining to {', '.join(drain_names[:2])}" if drain_names else ""
            findings.append(
                LintFinding(
                    code="UNROUTABLE_CANYON_CLUSTER",
                    severity=c_sev,
                    resort_id=resort_id,
                    entity_id=", ".join(r["lid"] for r in cluster[:5]) + ("..." if len(cluster) > 5 else ""),
                    name=", ".join(sample_names[:3]) + ("..." if len(cluster) > 3 else ""),
                    message=(
                        f"Cluster of {len(cluster)} unroutable named runs ({gladed_cnt} gladed, {expert_cnt} expert)"
                        f"{drain_note}: {', '.join(sample_names)}"
                    ),
                    lat=avg_lat,
                    lon=avg_lon,
                    ele_m=avg_ele,
                    metrics={
                        "run_count": len(cluster),
                        "gladed_count": gladed_cnt,
                        "expert_count": expert_cnt,
                        "drain_to_main_count": drain_cnt,
                        "drain_lifts": drain_names,
                        "bowls_count": bowls_count,
                    },
                )
            )

    if bowls_count == 0 and expert_or_gladed_run_count >= 5:
        bowl_sev = "WARN" if has_canyon_cluster_warn_or_err else "INFO"
        findings.append(
            LintFinding(
                code="MISSING_BOWL_COVERAGE",
                severity=bowl_sev,
                resort_id=resort_id,
                entity_id=None,
                name=resort_name,
                message=(
                    f"Resort has 0 mapped area=yes bowls despite {expert_or_gladed_run_count} expert/gladed runs"
                ),
                metrics={
                    "bowls_count": bowls_count,
                    "gladed_bowls_count": gladed_bowls_count,
                    "expert_or_gladed_runs": expert_or_gladed_run_count,
                },
            )
        )

    # 4. Stranded lifts & gondola oneway checks (ERROR / WARN)
    surface_trail_nodes = [
        nodes[nid]
        for e in edges
        if e.edge_kind in ("RUN", "BOWL_EDGE")
        for nid in (e.from_node, e.to_node)
    ]
    trail_index = _GeoNearestIndex(surface_trail_nodes)
    lifts_by_lid: dict[str, list[LintEdge]] = {}
    for e in edges:
        if e.logical_entity_id.startswith("lift:"):
            lifts_by_lid.setdefault(e.logical_entity_id, []).append(e)

    for lid, ledges in sorted(lifts_by_lid.items()):
        rides = [e for e in ledges if e.edge_kind == "LIFT_RIDE"]
        if not rides:
            continue
        lift_name = rides[0].name
        is_surface = any(e.is_surface_lift == 1 for e in rides)
        top_cabin = max({e.to_node for e in rides}, key=lambda nid: nodes[nid].ele_m)
        base_cabin = min({e.from_node for e in rides}, key=lambda nid: nodes[nid].ele_m)
        lift_climb_m = nodes[top_cabin].ele_m - nodes[base_cabin].ele_m
        unnamed_lift = is_unnamed_entity_name(lift_name)

        top_grounds = [
            e.to_node for e in ledges if e.edge_kind == "LIFT_ALIGHT" and e.from_node == top_cabin
        ]
        base_grounds = [
            e.from_node for e in ledges if e.edge_kind == "LIFT_BOARD" and e.to_node == base_cabin
        ]

        # 4a. Top station check: can reach at least one RUN / BOWL_EDGE from top ground station?
        can_ski_from_top = False
        has_any_non_lift_out = False
        visited: set[int] = set(top_grounds)
        bfs = list(top_grounds)
        for tg in top_grounds:
            for e in out_edges.get(tg, ()):
                if not e.edge_kind.startswith("LIFT_"):
                    has_any_non_lift_out = True
        while bfs and not can_ski_from_top:
            cur = bfs.pop()
            for e in out_edges.get(cur, ()):
                if e.edge_kind in ("RUN", "BOWL_EDGE"):
                    can_ski_from_top = True
                    break
                if e.edge_kind == "WALK_CONNECTOR" and e.to_node not in visited:
                    visited.add(e.to_node)
                    bfs.append(e.to_node)

        if top_grounds and (not has_any_non_lift_out or not can_ski_from_top):
            tg_node = nodes[top_grounds[0]]
            nearest_trail = trail_index.nearest_distance_m(tg_node.lat, tg_node.lon)
            is_major_stranded = (
                not has_any_non_lift_out
                and not unnamed_lift
                and lift_climb_m >= 50.0
                and nearest_trail > 350.0
            )
            findings.append(
                LintFinding(
                    code="STRANDED_LIFT_TOP",
                    severity="ERROR" if is_major_stranded else "WARN",
                    resort_id=resort_id,
                    entity_id=lid,
                    name=lift_name,
                    message=(
                        f"Lift top station '{lift_name}' ({lid}) has "
                        f"{'zero outgoing trails/walkways' if not has_any_non_lift_out else 'no outgoing ski trail path'} "
                        f"(nearest trail {nearest_trail:.0f}m)"
                    ),
                    lat=tg_node.lat,
                    lon=tg_node.lon,
                    ele_m=tg_node.ele_m,
                    metrics={
                        "lift_climb_m": round(lift_climb_m, 1),
                        "nearest_trail_m": round(nearest_trail, 1),
                        "zero_non_lift_out": not has_any_non_lift_out,
                    },
                )
            )

        # 4b. Base station check: incoming non-lift edges & reachable from main_scc
        has_any_non_lift_in = any(
            not e.edge_kind.startswith("LIFT_")
            for bg in base_grounds
            for e in in_edges.get(bg, ())
        )
        base_reachable_from_main = any(bg in reachable_from_main for bg in base_grounds)
        if base_grounds and (not has_any_non_lift_in or not base_reachable_from_main):
            bg_node = nodes[base_grounds[0]]
            nearest_reach = reachable_from_main_index.nearest_distance_m(bg_node.lat, bg_node.lon)
            is_major_base_stranded = (
                not has_any_non_lift_in
                and not unnamed_lift
                and lift_climb_m >= 50.0
                and nearest_reach > 350.0
            )
            findings.append(
                LintFinding(
                    code="STRANDED_LIFT_BASE",
                    severity="ERROR" if is_major_base_stranded else "WARN",
                    resort_id=resort_id,
                    entity_id=lid,
                    name=lift_name,
                    message=(
                        f"Lift base station '{lift_name}' ({lid}) has "
                        f"{'zero incoming trails/walkways' if not has_any_non_lift_in else 'no incoming path from main_scc'} "
                        f"(nearest main_scc {nearest_reach:.0f}m)"
                    ),
                    lat=bg_node.lat,
                    lon=bg_node.lon,
                    ele_m=bg_node.ele_m,
                    metrics={
                        "lift_climb_m": round(lift_climb_m, 1),
                        "nearest_reachable_m": round(nearest_reach, 1),
                        "zero_non_lift_in": not has_any_non_lift_in,
                    },
                )
            )

        # 4c. Gondola / cable_car / mixed_lift oneway download check
        avg_speed = sum(e.length_m for e in rides) / max(sum(e.base_duration_s for e in rides), 1.0)
        is_gondola_family = (not is_surface) and (
            bool(GONDOLA_NAME_RE.search(lift_name)) or avg_speed >= 5.8
        )
        if is_gondola_family and all(e.allow_download == 0 for e in rides):
            top_node = nodes[top_cabin]
            findings.append(
                LintFinding(
                    code="GONDOLA_NO_DOWNLOAD",
                    severity="WARN",
                    resort_id=resort_id,
                    entity_id=lid,
                    name=lift_name,
                    message=f"Gondola/tram '{lift_name}' ({lid}) lacks allow_download (one-way uphill only)",
                    lat=top_node.lat,
                    lon=top_node.lon,
                    ele_m=top_node.ele_m,
                    metrics={"avg_speed_mps": round(avg_speed, 2)},
                )
            )

    # 5. Inaccessible POIs & Primary Chalet check (WARN / INFO)
    lodge_candidates: list[tuple[float, dict[str, Any]]] = []
    for p in pois:
        anchor = nodes.get(p.anchor_node_id)
        if anchor is None or p.anchor_node_id not in main_scc_nids:
            dist_to_main = main_index.nearest_distance_m(p.lat, p.lon)
            findings.append(
                LintFinding(
                    code="INACCESSIBLE_POI",
                    severity="WARN",
                    resort_id=resort_id,
                    entity_id=f"poi:{p.poi_id}",
                    name=p.name,
                    message=f"POI '{p.name}' ({p.category}) anchor_node_id={p.anchor_node_id} is outside main_scc ({dist_to_main:.0f}m away)",
                    lat=p.lat,
                    lon=p.lon,
                    metrics={"category": p.category, "nearest_main_scc_m": round(dist_to_main, 1)},
                )
            )
            continue

        crow_dist_m = haversine_m(p.lat, p.lon, anchor.lat, anchor.lon)
        walk_dist_m = poi_walk_len_by_entity.get(f"poi_walk:{p.anchor_node_id}", crow_dist_m)
        if walk_dist_m > 250.0:
            findings.append(
                LintFinding(
                    code="POI_HIGH_WALK_DIST",
                    severity="WARN",
                    resort_id=resort_id,
                    entity_id=f"poi:{p.poi_id}",
                    name=p.name,
                    message=f"POI '{p.name}' ({p.category}) is {walk_dist_m:.0f}m from nearest ski/walk node (>250m)",
                    lat=p.lat,
                    lon=p.lon,
                    ele_m=anchor.ele_m,
                    metrics={"category": p.category, "walk_dist_m": round(walk_dist_m, 1)},
                )
            )

        eff_cat = effective_poi_base_category(p.category, p.name)
        norm_name = p.name.strip().lower()
        if eff_cat == "lodge" and norm_name not in GENERIC_POI_NAMES and walk_dist_m <= 250.0:
            score = walk_dist_m * 5.0 + anchor.ele_m
            lodge_candidates.append(
                (
                    score,
                    {
                        "poi_id": p.poi_id,
                        "name": p.name,
                        "category": p.category,
                        "walk_dist_m": round(walk_dist_m, 1),
                        "ele_m": round(anchor.ele_m, 1),
                        "lat": round(p.lat, 6),
                        "lon": round(p.lon, 6),
                    },
                )
            )

    primary_lodge: dict[str, Any] | None = None
    if lodge_candidates:
        lodge_candidates.sort(key=lambda item: item[0])
        primary_lodge = lodge_candidates[0][1]
        findings.append(
            LintFinding(
                code="PRIMARY_LODGE",
                severity="INFO",
                resort_id=resort_id,
                entity_id=f"poi:{primary_lodge['poi_id']}",
                name=primary_lodge["name"],
                message=(
                    f"Primary chalet/lodge: '{primary_lodge['name']}' "
                    f"(cat={primary_lodge['category']}, ele={primary_lodge['ele_m']}m, walk={primary_lodge['walk_dist_m']}m)"
                ),
                lat=primary_lodge["lat"],
                lon=primary_lodge["lon"],
                ele_m=primary_lodge["ele_m"],
                metrics=primary_lodge,
            )
        )
    else:
        findings.append(
            LintFinding(
                code="MISSING_PRIMARY_LODGE",
                severity="WARN",
                resort_id=resort_id,
                entity_id=None,
                name=resort_name,
                message="No accessible non-generic lodge/chalet candidate within 250m of main_scc",
            )
        )

    # 6. Direction & metadata oddities (WARN / INFO)
    run_pairs = {(e.from_node, e.to_node, e.logical_entity_id) for e in edges if e.edge_kind == "RUN"}
    reported_uphill: set[str] = set()
    for e in edges:
        if e.edge_kind == "RUN" and e.ele_delta_m > 15.0:
            if (e.to_node, e.from_node, e.logical_entity_id) not in run_pairs:
                if e.logical_entity_id in reported_uphill:
                    continue
                reported_uphill.add(e.logical_entity_id)
                n_from = nodes[e.from_node]
                findings.append(
                    LintFinding(
                        code="UPHILL_DOWNHILL_RUN",
                        severity="WARN",
                        resort_id=resort_id,
                        entity_id=e.logical_entity_id,
                        name=e.name,
                        message=f"One-way RUN '{e.name}' ({e.logical_entity_id}) climbs +{e.ele_delta_m:.1f}m uphill",
                        lat=n_from.lat,
                        lon=n_from.lon,
                        ele_m=n_from.ele_m,
                        metrics={"ele_delta_m": round(e.ele_delta_m, 2), "edge_id": e.edge_id},
                    )
                )

    unknown_diff_by_lid: dict[str, LintEdge] = {}
    for e in edges:
        if (
            e.edge_kind in ("RUN", "BOWL_EDGE")
            and not is_synthetic_entity_id(e.logical_entity_id)
            and e.difficulty in ("unknown", "")
        ):
            unknown_diff_by_lid.setdefault(e.logical_entity_id, e)
    for lid, e in sorted(unknown_diff_by_lid.items()):
        n_from = nodes[e.from_node]
        findings.append(
            LintFinding(
                code="UNKNOWN_DIFFICULTY",
                severity="WARN",
                resort_id=resort_id,
                entity_id=lid,
                name=e.name,
                message=f"Trail '{e.name}' ({lid}) has missing/unknown difficulty",
                lat=n_from.lat,
                lon=n_from.lon,
                ele_m=n_from.ele_m,
            )
        )

    unnamed_by_lid: dict[str, list[LintEdge]] = {}
    for e in edges:
        if (
            e.edge_kind in ("RUN", "LIFT_RIDE")
            and not is_synthetic_entity_id(e.logical_entity_id)
            and is_unnamed_entity_name(e.name)
        ):
            unnamed_by_lid.setdefault(e.logical_entity_id, []).append(e)
    for lid, ledges in sorted(unnamed_by_lid.items()):
        seen_seg: set[tuple[int, int]] = set()
        total_len = 0.0
        for e in ledges:
            pair = (min(e.from_node, e.to_node), max(e.from_node, e.to_node))
            if pair not in seen_seg:
                seen_seg.add(pair)
                total_len += e.length_m
        if total_len > 120.0:
            rep = ledges[0]
            n_from = nodes[rep.from_node]
            findings.append(
                LintFinding(
                    code="UNNAMED_MAJOR_ENTITY",
                    severity="INFO",
                    resort_id=resort_id,
                    entity_id=lid,
                    name=rep.name,
                    message=f"Unnamed {rep.edge_kind} '{rep.name or lid}' ({lid}) length={total_len:.0f}m > 120m",
                    lat=n_from.lat,
                    lon=n_from.lon,
                    ele_m=n_from.ele_m,
                    metrics={"edge_kind": rep.edge_kind, "length_m": round(total_len, 1)},
                )
            )

    return _build_report(
        resort_id,
        resort_name,
        pack_path,
        len(nodes),
        len(edges),
        len(main_scc_nids),
        main_scc_ratio,
        primary_lodge,
        findings,
    )


def _build_report(
    resort_id: str,
    resort_name: str,
    pack_path: str,
    node_count: int,
    edge_count: int,
    main_scc_nodes: int,
    main_scc_ratio: float,
    primary_lodge: dict[str, Any] | None,
    findings: list[LintFinding],
) -> LintReport:
    findings.sort(
        key=lambda f: (-SEVERITY_ORDER.get(f.severity, 0), f.code, f.entity_id or "", f.name or "")
    )
    counts = {
        "ERROR": sum(1 for f in findings if f.severity == "ERROR"),
        "WARN": sum(1 for f in findings if f.severity == "WARN"),
        "INFO": sum(1 for f in findings if f.severity == "INFO"),
    }
    return LintReport(
        resort_id=resort_id,
        resort_name=resort_name,
        pack_path=pack_path,
        node_count=node_count,
        edge_count=edge_count,
        main_scc_nodes=main_scc_nodes,
        main_scc_ratio=main_scc_ratio,
        primary_lodge=primary_lodge,
        counts=counts,
        findings=findings,
    )


def should_fail(reports: list[LintReport], fail_on: str) -> bool:
    mode = fail_on.lower()
    if mode == "none":
        return False
    total_err = sum(r.counts.get("ERROR", 0) for r in reports)
    total_warn = sum(r.counts.get("WARN", 0) for r in reports)
    if mode == "error":
        return total_err > 0
    if mode == "warn":
        return (total_err + total_warn) > 0
    raise ValueError(f"Unsupported fail_on value: {fail_on}")


def format_lint_json(reports: list[LintReport]) -> str:
    payload = {
        "reports": [r.to_dict() for r in reports],
        "summary": {
            "total_packs": len(reports),
            "total_errors": sum(r.counts.get("ERROR", 0) for r in reports),
            "total_warns": sum(r.counts.get("WARN", 0) for r in reports),
            "total_infos": sum(r.counts.get("INFO", 0) for r in reports),
        },
    }
    return json.dumps(payload, indent=2)


def format_lint_text(reports: list[LintReport]) -> str:
    lines: list[str] = []
    lines.append(
        f"{'Resort':<20} {'Nodes':>6} {'MainSCC':>8} {'Err':>4} {'Warn':>5} {'Info':>5}  Primary Chalet"
    )
    lines.append("-" * 88)
    for r in reports:
        lodge_label = r.primary_lodge["name"] if r.primary_lodge else "<MISSING>"
        lines.append(
            f"{r.resort_id:<20} {r.node_count:>6} {r.main_scc_ratio:>7.1%} "
            f"{r.counts['ERROR']:>4} {r.counts['WARN']:>5} {r.counts['INFO']:>5}  {lodge_label}"
        )

    for r in reports:
        non_info_or_all = [f for f in r.findings if f.code != "PRIMARY_LODGE"]
        if not non_info_or_all:
            continue
        lines.append("")
        lines.append(f"=== {r.resort_id} ({r.resort_name}) ===")
        for f in non_info_or_all:
            loc = f" @ ({f.lat:.5f}, {f.lon:.5f})" if f.lat is not None and f.lon is not None else ""
            lines.append(f"  [{f.severity:<5}] {f.code}: {f.message}{loc}")

    total_err = sum(r.counts["ERROR"] for r in reports)
    total_warn = sum(r.counts["WARN"] for r in reports)
    total_info = sum(r.counts["INFO"] for r in reports)
    lines.append("")
    lines.append(
        f"Summary: {len(reports)} pack(s) linted — {total_err} error(s), {total_warn} warning(s), {total_info} info"
    )
    return "\n".join(lines)
