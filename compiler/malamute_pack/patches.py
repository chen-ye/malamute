"""Per-resort curation patches, dual-anchor validation, and full-element .osc export."""

from __future__ import annotations

import math
import xml.etree.ElementTree as ET
from dataclasses import dataclass, field
from pathlib import Path

import yaml

from .osm import OsmData, parse_osm_xml

MAX_DRIFT_M = 50.0
VALID_SYNTHETIC_EDGE_KINDS = {"RUN", "BOWL_EDGE", "WALK_CONNECTOR"}
VALID_SYNTHETIC_DIFFICULTIES = {"green", "blue", "red", "black", "double_black", "snow_park", "walk"}


class PatchConfigError(ValueError):
    """Raised when a patch entry violates schema invariants."""


class PatchWaySplitError(RuntimeError):
    """Raised when an upstream OSM way was split or its ID is missing."""

    def __init__(self, patch_id: str, osm_id: int, candidates: list[int], reason: str) -> None:
        self.patch_id = patch_id
        self.osm_id = osm_id
        self.candidates = candidates
        super().__init__(
            f"PatchWaySplitError [{patch_id}] osm_id={osm_id}: {reason}. Candidates: {candidates}"
        )


class StalePatchError(RuntimeError):
    """Raised when a patch's geometry anchor drifted > 50m from the OSM element."""

    def __init__(self, patch_id: str, osm_id: int, drift_m: float, candidates: list[int]) -> None:
        self.patch_id = patch_id
        self.osm_id = osm_id
        self.drift_m = drift_m
        self.candidates = candidates
        super().__init__(
            f"StalePatchError [{patch_id}] osm_id={osm_id}: endpoint drift {drift_m:.1f}m > {MAX_DRIFT_M}m. Candidates: {candidates}"
        )


class LocalOnlyPatchExportError(RuntimeError):
    """Raised when attempting to export a local_only=true patch to .osc."""

    def __init__(self, patch_id: str) -> None:
        self.patch_id = patch_id
        super().__init__(
            f"LocalOnlyPatchExportError [{patch_id}]: local_only=true patches are hard-blocked from .osc export"
        )


def haversine_m(lat1: float, lon1: float, lat2: float, lon2: float) -> float:
    r = 6371000.0
    p1, p2 = math.radians(lat1), math.radians(lat2)
    dp = math.radians(lat2 - lat1)
    dl = math.radians(lon2 - lon1)
    a = math.sin(dp / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl / 2) ** 2
    return 2 * r * math.atan2(math.sqrt(a), math.sqrt(1 - a))


@dataclass
class CurationPatch:
    patch_id: str
    osm_type: str  # "way" | "node" | "synthetic"
    osm_id: int
    osm_safe: bool
    local_only: bool
    expected_version: int | None = None
    expected_tags: dict[str, str] = field(default_factory=dict)
    endpoint_coords: list[tuple[float, float]] = field(default_factory=list)  # [(lat, lon), ...]
    bbox: tuple[float, float, float, float] | None = None
    tag_deltas: dict[str, str] = field(default_factory=dict)
    allow_download: bool = False
    note: str = ""
    from_osm_node: int | None = None
    to_osm_node: int | None = None
    edge_kind: str = "RUN"
    difficulty: str = "black"
    is_gladed: bool = False
    is_mogul: bool = False
    is_catwalk: bool = False
    name: str = "Connector"
    logical_entity_id: str = ""


def load_patches(patch_path: Path) -> list[CurationPatch]:
    if not patch_path.exists():
        return []
    raw = yaml.safe_load(patch_path.read_text(encoding="utf-8")) or {}
    entries = raw.get("patches", raw) if isinstance(raw, dict) else raw
    if not isinstance(entries, dict):
        raise PatchConfigError(f"Expected mapping of patches in {patch_path}")

    patches: list[CurationPatch] = []
    for patch_id, cfg in entries.items():
        osm_safe = bool(cfg.get("osm_safe", False))
        local_only = bool(cfg.get("local_only", False))
        if osm_safe == local_only:
            raise PatchConfigError(
                f"Patch '{patch_id}' must set mutually exclusive osm_safe: true OR local_only: true"
            )
        osm_type = str(cfg.get("osm_type", "way"))
        if osm_type == "synthetic" and not local_only:
            raise PatchConfigError(f"Synthetic patch '{patch_id}' must set local_only: true")
        ep_raw = cfg.get("endpoint_coords", [])
        endpoints = [(float(pt[0]), float(pt[1])) for pt in ep_raw]
        bbox_raw = cfg.get("bbox")
        bbox = tuple(float(x) for x in bbox_raw) if bbox_raw else None
        from_osm_node = int(cfg["from_osm_node"]) if "from_osm_node" in cfg else None
        to_osm_node = int(cfg["to_osm_node"]) if "to_osm_node" in cfg else None
        edge_kind = str(cfg.get("edge_kind", "RUN")).strip()
        default_diff = "walk" if edge_kind == "WALK_CONNECTOR" else "black"
        difficulty = str(cfg.get("difficulty", default_diff)).strip().lower()
        if osm_type == "synthetic":
            if from_osm_node is None or to_osm_node is None:
                raise PatchConfigError(
                    f"Synthetic patch '{patch_id}' must define from_osm_node and to_osm_node"
                )
            if len(endpoints) != 2:
                raise PatchConfigError(
                    f"Synthetic patch '{patch_id}' must define exactly 2 endpoint_coords"
                )
            if edge_kind not in VALID_SYNTHETIC_EDGE_KINDS:
                raise PatchConfigError(
                    f"Synthetic patch '{patch_id}' has unsupported edge_kind '{edge_kind}' "
                    f"(expected one of {sorted(VALID_SYNTHETIC_EDGE_KINDS)})"
                )
            if difficulty not in VALID_SYNTHETIC_DIFFICULTIES:
                raise PatchConfigError(
                    f"Synthetic patch '{patch_id}' has unsupported difficulty '{difficulty}' "
                    f"(expected one of {sorted(VALID_SYNTHETIC_DIFFICULTIES)})"
                )
        patches.append(
            CurationPatch(
                patch_id=str(patch_id),
                osm_type=osm_type,
                osm_id=int(cfg.get("osm_id", 0)),
                osm_safe=osm_safe,
                local_only=local_only,
                expected_version=int(cfg["expected_version"]) if "expected_version" in cfg else None,
                expected_tags={str(k): str(v) for k, v in (cfg.get("expected_tags") or {}).items()},
                endpoint_coords=endpoints,
                bbox=bbox,  # type: ignore[arg-type]
                tag_deltas={str(k): str(v) for k, v in (cfg.get("tag_deltas") or {}).items()},
                allow_download=bool(cfg.get("allow_download", False)),
                note=str(cfg.get("note", "")),
                from_osm_node=from_osm_node,
                to_osm_node=to_osm_node,
                edge_kind=edge_kind,
                difficulty=difficulty,
                is_gladed=bool(cfg.get("is_gladed", False)),
                is_mogul=bool(cfg.get("is_mogul", False)),
                is_catwalk=bool(cfg.get("is_catwalk", False)),
                name=str(cfg.get("name", "Connector")),
                logical_entity_id=str(cfg.get("logical_entity_id", "")),
            )
        )
    return patches


def _find_candidate_ways(osm_data: OsmData, endpoint_coords: list[tuple[float, float]]) -> list[int]:
    if not endpoint_coords:
        return []
    ref_lat, ref_lon = endpoint_coords[0]
    scored: list[tuple[float, int]] = []
    for wid, way in osm_data.ways.items():
        dists = [
            haversine_m(ref_lat, ref_lon, osm_data.nodes[nid].lat, osm_data.nodes[nid].lon)
            for nid in way.nd_refs
            if nid in osm_data.nodes
        ]
        if not dists:
            continue
        best = min(dists)
        if best <= 250.0:
            scored.append((best, wid))
    scored.sort()
    return [wid for _, wid in scored[:5]]


def validate_patches(patches: list[CurationPatch], osm_data: OsmData) -> None:
    for p in patches:
        if p.osm_type not in ("way", "node", "synthetic"):
            raise PatchConfigError(f"Patch '{p.patch_id}' has unsupported osm_type '{p.osm_type}'")

        if p.osm_type == "synthetic":
            if not p.local_only:
                raise PatchConfigError(f"Synthetic patch '{p.patch_id}' must set local_only: true")
            if p.from_osm_node is None or p.to_osm_node is None:
                raise PatchConfigError(f"Synthetic patch '{p.patch_id}' missing endpoint node IDs")
            if p.edge_kind not in VALID_SYNTHETIC_EDGE_KINDS:
                raise PatchConfigError(
                    f"Synthetic patch '{p.patch_id}' has unsupported edge_kind '{p.edge_kind}'"
                )
            if p.difficulty not in VALID_SYNTHETIC_DIFFICULTIES:
                raise PatchConfigError(
                    f"Synthetic patch '{p.patch_id}' has unsupported difficulty '{p.difficulty}'"
                )
            if len(p.endpoint_coords) != 2:
                raise PatchConfigError(
                    f"Synthetic patch '{p.patch_id}' must define exactly 2 endpoint_coords"
                )
            n_from = osm_data.nodes.get(p.from_osm_node)
            n_to = osm_data.nodes.get(p.to_osm_node)
            if n_from is None or n_to is None:
                missing_id = p.from_osm_node if n_from is None else p.to_osm_node
                raise PatchWaySplitError(p.patch_id, missing_id, [], "synthetic endpoint node ID not found in OSM XML")
            drift = max(
                haversine_m(p.endpoint_coords[0][0], p.endpoint_coords[0][1], n_from.lat, n_from.lon),
                haversine_m(p.endpoint_coords[-1][0], p.endpoint_coords[-1][1], n_to.lat, n_to.lon),
            )
            if drift > MAX_DRIFT_M:
                raise StalePatchError(p.patch_id, p.from_osm_node, drift, [])
            continue

        if p.osm_type == "way":
            way = osm_data.ways.get(p.osm_id)
            if way is None:
                cands = _find_candidate_ways(osm_data, p.endpoint_coords)
                raise PatchWaySplitError(p.patch_id, p.osm_id, cands, "way ID not found in OSM XML")

            if p.expected_version is not None and way.version != p.expected_version:
                cands = _find_candidate_ways(osm_data, p.endpoint_coords)
                raise PatchWaySplitError(
                    p.patch_id,
                    p.osm_id,
                    cands,
                    f"expected_version={p.expected_version} != actual={way.version}",
                )

            for k, v in p.expected_tags.items():
                if way.tags.get(k) != v:
                    raise PatchWaySplitError(
                        p.patch_id,
                        p.osm_id,
                        [],
                        f"expected_tag {k}={v!r} != actual={way.tags.get(k)!r}",
                    )

            if p.endpoint_coords and len(way.nd_refs) >= 2:
                first_n = osm_data.nodes.get(way.nd_refs[0])
                last_n = osm_data.nodes.get(way.nd_refs[-1])
                if first_n and last_n:
                    if len(p.endpoint_coords) >= 2:
                        d_fwd = max(
                            haversine_m(p.endpoint_coords[0][0], p.endpoint_coords[0][1], first_n.lat, first_n.lon),
                            haversine_m(p.endpoint_coords[-1][0], p.endpoint_coords[-1][1], last_n.lat, last_n.lon),
                        )
                        d_rev = max(
                            haversine_m(p.endpoint_coords[0][0], p.endpoint_coords[0][1], last_n.lat, last_n.lon),
                            haversine_m(p.endpoint_coords[-1][0], p.endpoint_coords[-1][1], first_n.lat, first_n.lon),
                        )
                        max_drift = min(d_fwd, d_rev)
                    else:
                        max_drift = min(
                            haversine_m(p.endpoint_coords[0][0], p.endpoint_coords[0][1], first_n.lat, first_n.lon),
                            haversine_m(p.endpoint_coords[0][0], p.endpoint_coords[0][1], last_n.lat, last_n.lon),
                        )
                    if max_drift > MAX_DRIFT_M:
                        cands = _find_candidate_ways(osm_data, p.endpoint_coords)
                        raise StalePatchError(p.patch_id, p.osm_id, max_drift, cands)

            if p.bbox is not None and way.nd_refs:
                lats = [osm_data.nodes[nid].lat for nid in way.nd_refs if nid in osm_data.nodes]
                lons = [osm_data.nodes[nid].lon for nid in way.nd_refs if nid in osm_data.nodes]
                if lats and lons:
                    min_lon, min_lat, max_lon, max_lat = p.bbox
                    drift = max(
                        haversine_m(min_lat, min_lon, min(lats), min(lons)),
                        haversine_m(max_lat, max_lon, max(lats), max(lons)),
                    )
                    if drift > MAX_DRIFT_M:
                        cands = _find_candidate_ways(osm_data, p.endpoint_coords)
                        raise StalePatchError(p.patch_id, p.osm_id, drift, cands)

        elif p.osm_type == "node":
            node = osm_data.nodes.get(p.osm_id)
            if node is None:
                raise PatchWaySplitError(p.patch_id, p.osm_id, [], "node ID not found in OSM XML")
            if p.expected_version is not None and node.version != p.expected_version:
                raise PatchWaySplitError(
                    p.patch_id,
                    p.osm_id,
                    [],
                    f"expected_version={p.expected_version} != actual={node.version}",
                )
            for k, v in p.expected_tags.items():
                if node.tags.get(k) != v:
                    raise PatchWaySplitError(
                        p.patch_id,
                        p.osm_id,
                        [],
                        f"expected_tag {k}={v!r} != actual={node.tags.get(k)!r}",
                    )
            if p.endpoint_coords:
                exp_lat, exp_lon = p.endpoint_coords[0]
                drift = haversine_m(exp_lat, exp_lon, node.lat, node.lon)
                if drift > MAX_DRIFT_M:
                    raise StalePatchError(p.patch_id, p.osm_id, drift, [])


def export_osc(osm_xml_path: Path, patch_path: Path, out_osc_path: Path) -> Path:
    """Export osm_safe=true patches to full-element .osc, hard-blocking local_only=true."""
    osm_data = parse_osm_xml(osm_xml_path)
    patches = load_patches(patch_path)
    validate_patches(patches, osm_data)

    for p in patches:
        if p.local_only:
            raise LocalOnlyPatchExportError(p.patch_id)

    assert osm_data.tree is not None
    root = osm_data.tree.getroot()
    elem_by_key: dict[tuple[str, int], ET.Element] = {}
    for child in root:
        if child.tag in ("node", "way", "relation") and "id" in child.attrib:
            elem_by_key[(child.tag, int(child.attrib["id"]))] = child

    osc_root = ET.Element("osmChange", {"version": "0.6", "generator": "malamute-pack"})
    modify = ET.SubElement(osc_root, "modify")

    coalesced: dict[tuple[str, int], dict[str, str]] = {}
    for p in patches:
        key = (p.osm_type, p.osm_id)
        if key not in elem_by_key:
            raise PatchWaySplitError(p.patch_id, p.osm_id, [], "element missing from XML tree")
        coalesced.setdefault(key, {}).update(p.tag_deltas)

    for key, deltas in coalesced.items():
        src = elem_by_key[key]
        # Deep-copy full element preserving all <nd>, <tag>, and version
        cloned = ET.fromstring(ET.tostring(src, encoding="unicode"))
        existing_tags = {t.attrib["k"]: t for t in cloned.findall("tag")}
        for k, v in deltas.items():
            if k in existing_tags:
                existing_tags[k].set("v", v)
            else:
                ET.SubElement(cloned, "tag", {"k": k, "v": v})
        modify.append(cloned)

    out_osc_path.parent.mkdir(parents=True, exist_ok=True)
    ET.ElementTree(osc_root).write(out_osc_path, encoding="utf-8", xml_declaration=True)
    return out_osc_path
