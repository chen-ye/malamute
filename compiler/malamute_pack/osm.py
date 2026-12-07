"""Raw OSM XML (with meta) fetcher and parser."""

from __future__ import annotations

import gzip
import time
import xml.etree.ElementTree as ET
from dataclasses import dataclass, field
from pathlib import Path

import httpx

OVERPASS_URLS = [
    "https://overpass-api.de/api/interpreter",
    "https://overpass.kumi.systems/api/interpreter",
]


@dataclass
class OsmNode:
    osm_id: int
    lat: float
    lon: float
    version: int = 1
    tags: dict[str, str] = field(default_factory=dict)
    attrs: dict[str, str] = field(default_factory=dict)


@dataclass
class OsmWay:
    osm_id: int
    nd_refs: list[int]
    version: int = 1
    tags: dict[str, str] = field(default_factory=dict)
    attrs: dict[str, str] = field(default_factory=dict)


@dataclass
class OsmRelationMember:
    member_type: str
    ref: int
    role: str


@dataclass
class OsmRelation:
    osm_id: int
    members: list[OsmRelationMember]
    version: int = 1
    tags: dict[str, str] = field(default_factory=dict)
    attrs: dict[str, str] = field(default_factory=dict)


@dataclass
class OsmData:
    nodes: dict[int, OsmNode]
    ways: dict[int, OsmWay]
    relations: dict[int, OsmRelation] = field(default_factory=dict)
    tree: ET.ElementTree | None = None


def build_overpass_query(bbox: tuple[float, float, float, float]) -> str:
    min_lon, min_lat, max_lon, max_lat = bbox
    b = f"{min_lat},{min_lon},{max_lat},{max_lon}"
    return (
        f"[out:xml][timeout:120];\n"
        f"(\n"
        f'  way["piste:type"]({b});\n'
        f'  relation["piste:type"]({b});\n'
        f'  way["aerialway"]({b});\n'
        f'  way["highway"="footway"]({b});\n'
        f'  way["highway"="path"]({b});\n'
        f'  way["natural"="cliff"]({b});\n'
        f'  way["natural"~"wood|bare_rock|scree|glacier"]({b});\n'
        f'  relation["natural"~"wood|bare_rock|scree|glacier"]["type"="multipolygon"]({b});\n'
        f'  way["landuse"="forest"]({b});\n'
        f'  relation["landuse"="forest"]["type"="multipolygon"]({b});\n'
        f'  node["aerialway"="station"]({b});\n'
        f'  node["amenity"~"toilets|restaurant|cafe|parking|bus_station|shelter|fast_food|bar|pub|ski_school|ranger_station|mountain_rescue|clinic|ticket_office|ski_rental|school|food_court"]({b});\n'
        f'  node["tourism"~"information|alpine_hut|chalet|viewpoint"]({b});\n'
        f'  node["emergency"~"mountain_rescue|first_aid|ambulance_station"]({b});\n'
        f'  node["healthcare"="clinic"]({b});\n'
        f'  node["leisure"="sports_centre"]({b});\n'
        f'  node["highway"="bus_stop"]({b});\n'
        f'  node["shop"~"ticket|ski"]({b});\n'
        f'  node["rental"]({b});\n'
        f'  node["ski_resort"]({b});\n'
        f'  node["natural"="peak"]({b});\n'
        f'  way["aerialway"="station"]({b});\n'
        f'  way["amenity"~"toilets|restaurant|cafe|parking|bus_station|shelter|fast_food|bar|pub|ski_school|ranger_station|mountain_rescue|clinic|ticket_office|ski_rental|school|food_court"]({b});\n'
        f'  way["tourism"~"information|alpine_hut|chalet|viewpoint"]({b});\n'
        f'  way["emergency"~"mountain_rescue|first_aid|ambulance_station"]({b});\n'
        f'  way["healthcare"="clinic"]({b});\n'
        f'  way["leisure"="sports_centre"]({b});\n'
        f'  way["highway"="bus_stop"]({b});\n'
        f'  way["shop"~"ticket|ski"]({b});\n'
        f'  way["rental"]({b});\n'
        f'  way["ski_resort"]({b});\n'
        f'  way["building"]["name"]({b});\n'
        f");\n"
        f"(._;>;);\n"
        f"out meta;\n"
    )


def fetch_osm_xml(
    bbox: tuple[float, float, float, float],
    out_path: Path,
    timeout_s: float = 120.0,
    force: bool = False,
) -> Path:
    out_path.parent.mkdir(parents=True, exist_ok=True)
    if not force and out_path.exists() and out_path.stat().st_size > 0:
        if b"<osm " in out_path.read_bytes()[:1024]:
            return out_path
    query = build_overpass_query(bbox)
    with httpx.Client(
        timeout=timeout_s,
        follow_redirects=True,
        headers={"User-Agent": "malamute-pack/0.1.0", "Accept": "*/*"},
    ) as client:
        last_err: Exception | None = None
        for url in OVERPASS_URLS:
            for attempt in range(3):
                try:
                    resp = client.post(url, data={"data": query})
                    if resp.status_code in (429, 502, 503, 504):
                        last_err = httpx.HTTPStatusError(
                            f"Overpass {url} returned HTTP {resp.status_code}",
                            request=resp.request,
                            response=resp,
                        )
                        time.sleep(2.0 * (attempt + 1))
                        continue
                    resp.raise_for_status()
                    if b"<osm " not in resp.content[:1024]:
                        last_err = RuntimeError(f"Overpass {url} returned non-OSM response")
                        break
                    out_path.write_bytes(resp.content)
                    return out_path
                except httpx.HTTPError as exc:
                    last_err = exc
                    time.sleep(2.0 * (attempt + 1))
        assert last_err is not None
        raise last_err


def parse_osm_xml(xml_path: Path) -> OsmData:
    if xml_path.suffix == ".gz":
        with gzip.open(xml_path, "rb") as f:
            tree = ET.parse(f)
    else:
        tree = ET.parse(xml_path)
    root = tree.getroot()
    nodes: dict[int, OsmNode] = {}
    ways: dict[int, OsmWay] = {}
    relations: dict[int, OsmRelation] = {}

    for elem in root:
        if elem.tag == "node":
            nid = int(elem.attrib["id"])
            lat = float(elem.attrib["lat"])
            lon = float(elem.attrib["lon"])
            ver = int(elem.attrib.get("version", "1"))
            tags = {t.attrib["k"]: t.attrib["v"] for t in elem.findall("tag")}
            nodes[nid] = OsmNode(
                osm_id=nid,
                lat=lat,
                lon=lon,
                version=ver,
                tags=tags,
                attrs=dict(elem.attrib),
            )
        elif elem.tag == "way":
            wid = int(elem.attrib["id"])
            ver = int(elem.attrib.get("version", "1"))
            nd_refs = [int(nd.attrib["ref"]) for nd in elem.findall("nd")]
            tags = {t.attrib["k"]: t.attrib["v"] for t in elem.findall("tag")}
            ways[wid] = OsmWay(
                osm_id=wid,
                nd_refs=nd_refs,
                version=ver,
                tags=tags,
                attrs=dict(elem.attrib),
            )
        elif elem.tag == "relation":
            rid = int(elem.attrib["id"])
            ver = int(elem.attrib.get("version", "1"))
            members = [
                OsmRelationMember(
                    member_type=m.attrib.get("type", ""),
                    ref=int(m.attrib["ref"]),
                    role=m.attrib.get("role", ""),
                )
                for m in elem.findall("member")
                if "ref" in m.attrib
            ]
            tags = {t.attrib["k"]: t.attrib["v"] for t in elem.findall("tag")}
            relations[rid] = OsmRelation(
                osm_id=rid,
                members=members,
                version=ver,
                tags=tags,
                attrs=dict(elem.attrib),
            )
    return OsmData(nodes=nodes, ways=ways, relations=relations, tree=tree)
