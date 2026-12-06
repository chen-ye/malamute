"""Offline 3-resort topology & curation patch test suite."""

from __future__ import annotations

import gzip
import json
import sqlite3
import zipfile
import xml.etree.ElementTree as ET
from pathlib import Path

import pytest
from shapely import wkb
from shapely.geometry import LineString

from malamute_pack.cli import build_pack_for_resort
from malamute_pack.osm import build_overpass_query, parse_osm_xml
from malamute_pack.patches import (
    LocalOnlyPatchExportError,
    PatchWaySplitError,
    StalePatchError,
    export_osc,
    load_patches,
    validate_patches,
)
from malamute_pack.styles import (
    EXPECTED_LAYER_IDS,
    write_all_styles,
    write_android_styles,
)
from malamute_pack.validator import validate_skipack

FIXTURES = Path(__file__).resolve().parent.parent / "fixtures"
PATCHES = Path(__file__).resolve().parent.parent / "patches"


def _mammoth_ele(lat: float, lon: float) -> float:
    # Base ~2700m at Main Lodge (lat 37.6510, lon <= -119.0300) -> Summit ~3369m at lat 37.6305,
    # plus the eastward drop toward Canyon/Eagle/Mammoth Village (lon > -119.0300).
    east_drop = max(0.0, lon + 119.0300) * 6000.0
    return 2700.0 + (37.6510 - lat) * 32600.0 - east_drop


def _palisades_ele(lat: float, lon: float) -> float:
    # Base ~1890m at lat 39.1965 -> Summit ~2500m at lat 39.1805
    return 1890.0 + abs(39.1965 - lat) * 38000.0


def _whistler_ele(lat: float, lon: float) -> float:
    # Base ~675m at lat 50.1145 -> Roundhouse ~1850m at lat 50.0680
    return 675.0 + (50.1145 - lat) * 25200.0


@pytest.mark.parametrize(
    "resort_id,ele_fn,max_bytes",
    [
        ("mammoth", _mammoth_ele, 8 * 1024 * 1024),
        ("palisades", _palisades_ele, 8 * 1024 * 1024),
        ("whistler", _whistler_ele, 12 * 1024 * 1024),
    ],
)
def test_build_and_validate_resort_skipack(
    tmp_path: Path, resort_id: str, ele_fn, max_bytes: int
) -> None:
    osm_xml = FIXTURES / f"{resort_id}.osm.xml.gz"
    patch_yaml = PATCHES / f"{resort_id}.yaml"
    dem_cache = tmp_path / "dem_cache"
    out_dir = tmp_path / "out"

    skipack = build_pack_for_resort(
        resort_id,
        osm_xml,
        dem_cache,
        out_dir,
        patch_file=patch_yaml,
        fallback_ele_fn=ele_fn,
    )
    assert skipack.exists()
    assert skipack.stat().st_size <= max_bytes

    # Extract cliff geoms if any
    osm_data = parse_osm_xml(osm_xml)
    cliff_geoms = [
        LineString([(osm_data.nodes[nid].lon, osm_data.nodes[nid].lat) for nid in w.nd_refs])
        for w in osm_data.ways.values()
        if w.tags.get("natural") == "cliff"
    ]
    res = validate_skipack(skipack, cliff_geoms=cliff_geoms)
    assert res["status"] == "VALID"

    with zipfile.ZipFile(skipack, "r") as zf:
        mb_path = tmp_path / f"{resort_id}_vector.mbtiles"
        mb_path.write_bytes(zf.read("vector.mbtiles"))
        dem_path = tmp_path / f"{resort_id}_terrain_dem.mbtiles"
        dem_path.write_bytes(zf.read("terrain_dem.mbtiles"))
        day_style = json.loads(zf.read("style_daylight.json").decode("utf-8"))
        night_style = json.loads(zf.read("style_flatlight.json").decode("utf-8"))

    for style_doc in (day_style, night_style):
        assert [l["id"] for l in style_doc["layers"]] == EXPECTED_LAYER_IDS
        assert style_doc["sources"]["terrain-dem"]["minzoom"] <= 8
        serialized_meta = json.dumps(
            {
                "sources": style_doc.get("sources"),
                "glyphs": style_doc.get("glyphs"),
                "sprite": style_doc.get("sprite"),
            }
        ).lower()
        assert "http://" not in serialized_meta
        assert "https://" not in serialized_meta

    for check_mb in (mb_path, dem_path):
        mb_conn = sqlite3.connect(check_mb)
        try:
            mb_meta = dict(mb_conn.execute("SELECT name, value FROM metadata").fetchall())
            assert float(mb_meta["minzoom"]) <= 8
            assert mb_conn.execute("SELECT MIN(zoom_level) FROM tiles").fetchone()[0] <= 8
        finally:
            mb_conn.close()

    conn = sqlite3.connect(mb_path)
    try:
        meta = dict(conn.execute("SELECT name, value FROM metadata").fetchall())
        vlayers = {l["id"]: l["fields"] for l in json.loads(meta["json"])["vector_layers"]}
        assert {"trees", "landcover", "cliffs", "runs", "lifts", "pois", "contours"}.issubset(vlayers.keys())
        if resort_id in ("palisades", "whistler"):
            assert "bowls" in vlayers
        assert {"poi_tier", "kind", "ele"}.issubset(vlayers["pois"].keys())
        assert "kind" in vlayers["landcover"]
    finally:
        conn.close()


def test_mammoth_midstation_and_bridge_isolation(tmp_path: Path) -> None:
    skipack = build_pack_for_resort(
        "mammoth",
        FIXTURES / "mammoth.osm.xml",
        tmp_path / "dem",
        tmp_path / "out",
        patch_file=None,
        fallback_ele_fn=_mammoth_ele,
    )
    with zipfile.ZipFile(skipack, "r") as zf:
        zf.extract("graph.sqlite", tmp_path)

    conn = sqlite3.connect(tmp_path / "graph.sqlite")
    try:
        stay_on = conn.execute(
            "SELECT base_duration_s FROM edges WHERE edge_kind='LIFT_STAY_ON'"
        ).fetchall()
        assert len(stay_on) >= 1
        assert all(d[0] == 15.0 for d in stay_on)

        # Bridge Catwalk must have its own isolated PISTE nodes (not shared with Broadway)
        bridge_edges = conn.execute(
            "SELECT from_node, to_node FROM edges WHERE name='Bridge Catwalk'"
        ).fetchall()
        broadway_nodes = conn.execute(
            "SELECT from_node, to_node FROM edges WHERE name='Broadway'"
        ).fetchall()
        assert len(bridge_edges) == 1
        assert len(broadway_nodes) == 2
        broadway_set = {n for pair in broadway_nodes for n in pair}
        bridge_set = {n for pair in bridge_edges for n in pair}
        assert bridge_set.isdisjoint(broadway_set)
    finally:
        conn.close()


def test_planar_piste_crossing_splits_and_reuses_endpoints(tmp_path: Path) -> None:
    from malamute_pack.dem import ElevationSampler
    from malamute_pack.graph_builder import build_graph_sqlite

    # 1. Strip bridge=yes & layer=1 from way 3002 in mammoth.osm.xml -> positive planar crossing
    planar_xml = tmp_path / "mammoth_planar.osm.xml"
    raw = (FIXTURES / "mammoth.osm.xml").read_text(encoding="utf-8")
    raw = raw.replace('    <tag k="bridge" v="yes"/>\n', "").replace('    <tag k="layer" v="1"/>\n', "")
    planar_xml.write_text(raw, encoding="utf-8")

    osm_data = parse_osm_xml(planar_xml)
    sampler = ElevationSampler(tmp_path / "dem", fallback_ele_fn=_mammoth_ele)
    out_db = tmp_path / "planar.sqlite"
    build_graph_sqlite(osm_data, sampler, out_db)

    conn = sqlite3.connect(out_db)
    try:
        broadway_edges = conn.execute(
            "SELECT from_node, to_node FROM edges WHERE name='Broadway' AND edge_kind='RUN'"
        ).fetchall()
        catwalk_edges = conn.execute(
            "SELECT from_node, to_node FROM edges WHERE name='Bridge Catwalk' AND edge_kind='RUN'"
        ).fetchall()
        # Both runs must split into 3 and 2 segments respectively at a shared junction node
        assert len(broadway_edges) == 3
        assert len(catwalk_edges) == 2
        broadway_set = {n for pair in broadway_edges for n in pair}
        catwalk_set = {n for pair in catwalk_edges for n in pair}
        shared = broadway_set & catwalk_set
        assert len(shared) == 1
    finally:
        conn.close()

    # 2. Endpoint planar crossing (fa <= 0.01 and fa >= 0.99) reuses ea.from_node / ea.to_node
    ep_xml = tmp_path / "endpoint_crossing.osm.xml"
    ep_xml.write_text(
        """<?xml version="1.0" encoding="UTF-8"?>
<osm version="0.6" generator="malamute-test">
  <node id="1" lat="37.6400" lon="-119.0340"/>
  <node id="2" lat="37.6420" lon="-119.0340"/>
  <node id="3" lat="37.6400" lon="-119.0350"/>
  <node id="4" lat="37.6400" lon="-119.0330"/>
  <node id="5" lat="37.64199" lon="-119.0350"/>
  <node id="6" lat="37.64199" lon="-119.0330"/>
  <way id="101">
    <nd ref="1"/><nd ref="2"/>
    <tag k="piste:type" v="downhill"/><tag k="piste:difficulty" v="easy"/><tag k="name" v="Main"/>
  </way>
  <way id="102">
    <nd ref="3"/><nd ref="4"/>
    <tag k="piste:type" v="downhill"/><tag k="piste:difficulty" v="easy"/><tag k="name" v="CrossStart"/>
  </way>
  <way id="103">
    <nd ref="5"/><nd ref="6"/>
    <tag k="piste:type" v="downhill"/><tag k="piste:difficulty" v="easy"/><tag k="name" v="CrossEnd"/>
  </way>
</osm>
""",
        encoding="utf-8",
    )
    ep_osm = parse_osm_xml(ep_xml)
    ep_db = tmp_path / "ep.sqlite"
    build_graph_sqlite(ep_osm, sampler, ep_db)

    conn = sqlite3.connect(ep_db)
    try:
        main_edges = conn.execute(
            "SELECT from_node, to_node FROM edges WHERE name='Main' AND edge_kind='RUN'"
        ).fetchall()
        cs_edges = conn.execute(
            "SELECT from_node, to_node FROM edges WHERE name='CrossStart' AND edge_kind='RUN'"
        ).fetchall()
        ce_edges = conn.execute(
            "SELECT from_node, to_node FROM edges WHERE name='CrossEnd' AND edge_kind='RUN'"
        ).fetchall()
        assert len(main_edges) == 1
        main_from, main_to = main_edges[0]
        assert len(cs_edges) == 2
        assert main_from in {n for pair in cs_edges for n in pair}
        assert len(ce_edges) == 2
        assert main_to in {n for pair in ce_edges for n in pair}
        # Exactly 6 PISTE nodes (no duplicate junction nodes created at Main endpoints)
        piste_cnt = conn.execute("SELECT COUNT(*) FROM nodes WHERE node_kind='PISTE'").fetchone()[0]
        assert piste_cnt == 6
    finally:
        conn.close()


def test_palisades_base_to_base_bidirectional(tmp_path: Path) -> None:
    skipack = build_pack_for_resort(
        "palisades",
        FIXTURES / "palisades.osm.xml",
        tmp_path / "dem",
        tmp_path / "out",
        patch_file=None,
        fallback_ele_fn=_palisades_ele,
    )
    with zipfile.ZipFile(skipack, "r") as zf:
        zf.extract("graph.sqlite", tmp_path)

    conn = sqlite3.connect(tmp_path / "graph.sqlite")
    try:
        b2b = conn.execute(
            "SELECT from_node, to_node FROM edges WHERE name='Base to Base Gondola' AND edge_kind='LIFT_RIDE'"
        ).fetchall()
        assert len(b2b) == 2
        assert {b2b[0][0], b2b[0][1]} == {b2b[1][0], b2b[1][1]}
    finally:
        conn.close()


def test_whistler_bowl_cdt_and_cliff_exclusion(tmp_path: Path) -> None:
    skipack = build_pack_for_resort(
        "whistler",
        FIXTURES / "whistler.osm.xml",
        tmp_path / "dem",
        tmp_path / "out",
        patch_file=None,
        fallback_ele_fn=_whistler_ele,
    )
    with zipfile.ZipFile(skipack, "r") as zf:
        zf.extract("graph.sqlite", tmp_path)

    conn = sqlite3.connect(tmp_path / "graph.sqlite")
    try:
        bowl_edges = conn.execute(
            "SELECT geom_wkb FROM edges WHERE edge_kind='BOWL_EDGE'"
        ).fetchall()
        assert len(bowl_edges) > 0
        cliff_line = LineString([(-122.9510, 50.0700), (-122.9495, 50.0700)])
        for (gwkb,) in bowl_edges:
            assert not wkb.loads(gwkb).intersects(cliff_line)
    finally:
        conn.close()


def test_patch_way_split_error(tmp_path: Path) -> None:
    osm_data = parse_osm_xml(FIXTURES / "mammoth.osm.xml.gz")
    bad_yaml = tmp_path / "bad_split.yaml"
    bad_yaml.write_text(
        """patches:
  split_way:
    osm_safe: true
    osm_type: way
    osm_id: 999999999
    endpoint_coords:
      - [37.6469224, -119.03083]
""",
        encoding="utf-8",
    )
    patches = load_patches(bad_yaml)
    with pytest.raises(PatchWaySplitError):
        validate_patches(patches, osm_data)


def test_stale_patch_error(tmp_path: Path) -> None:
    osm_data = parse_osm_xml(FIXTURES / "mammoth.osm.xml.gz")
    stale_yaml = tmp_path / "stale.yaml"
    stale_yaml.write_text(
        """patches:
  stale_way:
    osm_safe: true
    osm_type: way
    osm_id: 87096639
    expected_version: 4
    endpoint_coords:
      - [37.6550, -119.03083]
      - [37.6504543, -119.0359209]
""",
        encoding="utf-8",
    )
    patches = load_patches(stale_yaml)
    with pytest.raises(StalePatchError):
        validate_patches(patches, osm_data)


def test_export_osc_blocks_local_only(tmp_path: Path) -> None:
    local_yaml = tmp_path / "local.yaml"
    local_yaml.write_text(
        """patches:
  local_override:
    local_only: true
    osm_type: way
    osm_id: 87096639
    tag_deltas:
      "piste:ref": "LOCAL"
""",
        encoding="utf-8",
    )
    with pytest.raises(LocalOnlyPatchExportError):
        export_osc(FIXTURES / "mammoth.osm.xml.gz", local_yaml, tmp_path / "out.osc")


def test_export_osc_full_element_roundtrip(tmp_path: Path) -> None:
    out_osc = tmp_path / "mammoth.osc"
    export_osc(FIXTURES / "mammoth.osm.xml.gz", PATCHES / "mammoth.yaml", out_osc)
    assert out_osc.exists()
    tree = ET.parse(out_osc)
    root = tree.getroot()
    assert root.tag == "osmChange"
    way = root.find("./modify/way")
    assert way is not None
    assert way.attrib["id"] == "87096639"
    assert way.attrib["version"] == "4"
    nds = [nd.attrib["ref"] for nd in way.findall("nd")]
    assert len(nds) >= 2
    tags = {t.attrib["k"]: t.attrib["v"] for t in way.findall("tag")}
    assert tags["piste:ref"] == "SM"
    assert tags["name"] == "Saint Moritz"


def test_pmtiles_basemap_merge_and_style_contract(tmp_path: Path) -> None:
    import json
    import subprocess
    from malamute_pack.styles import write_styles
    from malamute_pack.tiles import build_vector_mbtiles

    # Create a tiny fixture .mbtiles and convert to .pmtiles
    gj = tmp_path / "basemap_land.geojson"
    gj.write_text(
        json.dumps(
            {
                "type": "FeatureCollection",
                "features": [
                    {
                        "type": "Feature",
                        "properties": {"name": "Test Land"},
                        "geometry": {
                            "type": "Polygon",
                            "coordinates": [[
                                [-119.05, 37.62],
                                [-119.01, 37.62],
                                [-119.01, 37.65],
                                [-119.05, 37.65],
                                [-119.05, 37.62],
                            ]],
                        },
                    }
                ],
            }
        ),
        encoding="utf-8",
    )
    bm_mb = tmp_path / "bm.mbtiles"
    bm_pm = tmp_path / "bm.pmtiles"
    subprocess.run(
        ["tippecanoe", "-o", str(bm_mb), "-f", "-Z10", "-z14", "-l", "land", str(gj)],
        check=True,
        capture_output=True,
    )
    subprocess.run(["pmtiles", "convert", str(bm_mb), str(bm_pm)], check=True, capture_output=True)

    out_mb = tmp_path / "vector.mbtiles"
    build_vector_mbtiles(
        (-119.070, 37.610, -118.990, 37.665),
        [
            {
                "type": "Feature",
                "properties": {"layer_type": "runs", "logical_entity_id": "piste:1", "difficulty": "blue"},
                "geometry": {"type": "LineString", "coordinates": [[-119.04, 37.63], [-119.03, 37.64]]},
            }
        ],
        {"type": "FeatureCollection", "features": []},
        tmp_path / "work",
        out_mb,
        pmtiles_source=str(bm_pm),
    )
    conn = sqlite3.connect(out_mb)
    try:
        meta = dict(conn.execute("SELECT name, value FROM metadata").fetchall())
        json_meta = json.loads(meta["json"])
        layer_ids = {l["id"] for l in json_meta["vector_layers"]}
        assert "runs" in layer_ids
        assert "land" in layer_ids
    finally:
        conn.close()

    day_p, night_p, aerial_p = write_all_styles(tmp_path / "styles", "NA")
    day = json.loads(day_p.read_text(encoding="utf-8"))
    night = json.loads(night_p.read_text(encoding="utf-8"))
    aerial = json.loads(aerial_p.read_text(encoding="utf-8"))

    def _layer(style_doc: dict, layer_id: str) -> dict:
        return next(l for l in style_doc["layers"] if l["id"] == layer_id)

    def _match_colors(style_doc: dict, layer_id: str, prop: str) -> dict[str, str]:
        layer = _layer(style_doc, layer_id)
        expr = layer["paint"][prop]
        pairs = expr[2:-1]
        return {pairs[i]: pairs[i + 1] for i in range(0, len(pairs), 2)}

    # Hillshade source maxzoom=13 retained, minzoom=8 overview floor, layer maxzoom removed on all styles
    for doc in (day, night, aerial):
        assert doc["sources"]["terrain-dem"]["url"] == "mbtiles:///__DEM_MBTILES__"
        assert doc["sources"]["terrain-dem"]["minzoom"] == 8
        assert doc["sources"]["terrain-dem"]["maxzoom"] == 13
        assert doc["sources"]["ski-vector"]["url"] == "mbtiles:///__VECTOR_MBTILES__"
        hs = _layer(doc, "terrain-hillshade")
        assert hs["minzoom"] == 8
        assert "maxzoom" not in hs
        assert _layer(doc, "trees")["minzoom"] == 8
        assert _layer(doc, "glacier-fill")["minzoom"] == 8
        assert int(hs["paint"]["hillshade-highlight-color"][1:], 16) > int(
            hs["paint"]["hillshade-shadow-color"][1:], 16
        )

    # Daylight hillshade & deepened landcover/cliff contrast
    day_hs = _layer(day, "terrain-hillshade")["paint"]
    assert day_hs["hillshade-highlight-color"] == "#FFFFFF"
    assert day_hs["hillshade-shadow-color"] == "#B4C4D4"
    assert day_hs["hillshade-accent-color"] == "#7E94AA"
    assert day_hs["hillshade-exaggeration"] == 0.58
    assert _layer(day, "trees")["paint"]["fill-color"] == "#C6DBC9"
    assert _layer(day, "trees-edge")["paint"]["line-color"] == "#C6DBC9"
    assert _layer(day, "trees-edge")["paint"]["line-opacity"] == 0.18
    assert _layer(day, "bare-rock-fill")["paint"]["fill-color"] == "#D2D7DC"
    assert _layer(day, "bare-rock-edge")["paint"]["line-color"] == "#A3AEBA"
    assert _layer(day, "glacier-fill")["paint"]["fill-color"] == "#D6ECF9"
    assert _layer(day, "cliffs-line")["paint"]["line-color"] == "#6E564D"
    assert _layer(day, "lifts")["paint"]["line-color"] == "#4A5968"

    # Night hillshade & 3-way silver-grey collapse fix
    night_hs = _layer(night, "terrain-hillshade")["paint"]
    assert night_hs["hillshade-highlight-color"] == "#2C3E52"
    assert night_hs["hillshade-shadow-color"] == "#06090E"
    assert night_hs["hillshade-accent-color"] == "#0A1018"
    assert night_hs["hillshade-exaggeration"] == 0.65
    assert _match_colors(night, "runs-stroke", "line-color")["black"] == "#F1F5F9"
    assert _match_colors(night, "runs-stroke", "line-color")["double_black"] == "#F1F5F9"
    assert _layer(night, "runs-halo")["paint"]["line-color"] == "#0B1017"
    assert _layer(night, "lifts")["paint"]["line-color"] == "#6B8CAE"
    assert _layer(night, "lifts-labels")["paint"]["text-color"] == "#A8C4E0"
    assert _layer(night, "cliffs-line")["paint"]["line-color"] == "#A87B6C"
    assert _layer(night, "trees")["paint"]["fill-color"] == "#193129"
    assert _layer(night, "trees-edge")["paint"]["line-color"] == "#213D32"
    assert _layer(night, "trees-edge")["paint"]["line-opacity"] == 0.18
    assert _layer(night, "bare-rock-fill")["paint"]["fill-color"] == "#263040"
    assert _layer(night, "glacier-fill")["paint"]["fill-color"] == "#18344B"

    # Contour clutter ramp across styles
    for doc in (day, night):
        c_maj = _layer(doc, "contours")
        c_min = _layer(doc, "contours-minor")
        assert c_maj["minzoom"] == 12
        assert c_maj["paint"]["line-width"] == 1.2
        assert c_maj["paint"]["line-opacity"] == ["interpolate", ["linear"], ["zoom"], 12.0, 0.45, 13.5, 0.65, 15.0, 0.75]
        assert c_min["minzoom"] == 13.2
        assert c_min["paint"]["line-width"] == 0.6
        assert c_min["paint"]["line-opacity"] == ["interpolate", ["linear"], ["zoom"], 13.2, 0.0, 14.0, 0.35, 15.5, 0.52]

    # Glyphs + exact layer ordering parity across all 3 styles
    for doc in (day, night, aerial):
        assert doc["glyphs"] == "asset://glyphs/{fontstack}/{range}.pbf"
        ids = [l["id"] for l in doc["layers"]]
        assert ids == EXPECTED_LAYER_IDS
        assert len(ids) == len(EXPECTED_LAYER_IDS)
        assert ids.index("peaks-labels") > ids.index("pois-labels")
        for sym_id in (
            "contours-labels",
            "bowls-labels",
            "runs-labels",
            "lifts-labels",
            "pois-secondary-labels",
            "peaks-labels",
            "pois-labels",
        ):
            sym = _layer(doc, sym_id)
            assert sym["type"] == "symbol"
            assert len(sym["layout"]["text-font"]) == 1
            assert sym["layout"]["text-font"][0] in ("Roboto Regular", "Roboto Medium", "Roboto Bold")
        assert _layer(doc, "pois-secondary-labels")["minzoom"] == 14.2
        assert _layer(doc, "lifts-labels")["layout"]["text-offset"] == [0, -1.35]
        assert _layer(doc, "lifts-labels")["layout"]["text-padding"] == 10
        assert _layer(doc, "runs-labels")["layout"]["text-padding"] == 10
        assert _layer(doc, "runs-double-black-dash")["filter"] == ["==", ["get", "difficulty"], "double_black"]
        assert _layer(doc, "runs-double-black-dash")["paint"]["line-width"] == 1.2
        assert _layer(doc, "runs-double-black-dash")["paint"]["line-dasharray"] == [2.0, 2.5]
        assert "line-dasharray" not in _layer(doc, "lifts-gondola")["paint"]
        assert _layer(doc, "lifts")["paint"]["line-dasharray"] == [3.2, 2.2]
        assert _layer(doc, "lifts-surface")["paint"]["line-opacity"] < 0.85
        badges = _layer(doc, "runs-badges")
        assert badges["minzoom"] == 13.0
        assert badges["layout"]["symbol-placement"] == "line"
        assert badges["layout"]["symbol-spacing"] == 360
        assert badges["layout"]["icon-padding"] == 14
        assert badges["layout"]["icon-allow-overlap"] is False
        assert badges["layout"]["icon-rotation-alignment"] == "viewport"
        assert set(_match_colors_or_vals := {
            badges["layout"]["icon-image"][i]: badges["layout"]["icon-image"][i + 1]
            for i in range(2, len(badges["layout"]["icon-image"]) - 1, 2)
        }.values()) == {
            "diff-na-green",
            "diff-na-blue",
            "diff-na-black",
            "diff-na-double-black",
            "diff-na-park",
        }
        pois_lbl = _layer(doc, "pois-labels")
        assert '"!in"' not in json.dumps(pois_lbl["filter"])
        assert "ele" in json.dumps(_layer(doc, "peaks-labels")["layout"]["text-field"])
        assert '"Run "' in json.dumps(_layer(doc, "runs-labels")["layout"]["text-field"])

    # Daylight & Flatlight sprite IDs + double-black dash colors
    for doc in (day, night):
        assert _layer(doc, "lifts-arrows")["layout"]["icon-image"] == "lift-uphill-chevron"
        assert _layer(doc, "peaks-labels")["layout"]["icon-image"] == "peak-triangle"
        assert _layer(doc, "pois-labels")["layout"]["icon-image"] == "lodge-marker"
    assert _layer(day, "runs-double-black-dash")["paint"]["line-color"] == "#FFFFFF"
    assert _layer(night, "runs-double-black-dash")["paint"]["line-color"] == "#F59E0B"

    # Aerial style contract assertions
    assert _layer(aerial, "background")["paint"]["background-color"] == "#121922"
    for hidden_id in (
        "glacier-fill",
        "scree-fill",
        "bare-rock-fill",
        "trees",
        "trees-edge",
        "runs-corridor",
        "terrain-hillshade",
    ):
        assert _layer(aerial, hidden_id)["layout"]["visibility"] == "none"
    glacier_edge = _layer(aerial, "glacier-edge")
    assert glacier_edge.get("layout", {}).get("visibility", "visible") != "none"
    assert glacier_edge["paint"]["line-color"] == "#93D5FA"
    assert glacier_edge["paint"]["line-opacity"] == 0.55
    assert _layer(aerial, "runs-halo")["paint"]["line-color"] == "#FFFFFF"
    assert _layer(aerial, "runs-double-black-dash")["paint"]["line-color"] == "#F59E0B"
    aerial_strokes = _match_colors(aerial, "runs-stroke", "line-color")
    assert aerial_strokes["green"] == "#2EE07D"
    assert aerial_strokes["blue"] == "#3B82F6"
    assert aerial_strokes["black"] == "#141B24"
    assert aerial_strokes["snow_park"] == "#FF8533"
    assert _layer(aerial, "lifts-casing")["paint"]["line-color"] == "#0B1017"
    assert _layer(aerial, "lifts-casing")["paint"]["line-opacity"] == 0.88
    assert _layer(aerial, "lifts-gondola")["paint"]["line-color"] == "#7DD3FC"
    assert _layer(aerial, "lifts")["paint"]["line-color"] == "#E8EEF5"
    assert _layer(aerial, "lifts-arrows")["layout"]["icon-image"] == "lifts-arrows-aerial"
    assert _layer(aerial, "cliffs-casing")["layout"].get("visibility", "visible") != "none"
    assert _layer(aerial, "cliffs-casing")["paint"]["line-color"] == "#0B1017"
    assert _layer(aerial, "cliffs-line")["paint"]["line-color"] == "#F8FAFC"
    assert _layer(aerial, "cliffs-teeth")["paint"]["line-color"] == "#F8FAFC"
    assert _layer(aerial, "peaks-labels")["layout"]["icon-image"] == "peak-triangle-aerial"
    assert _layer(aerial, "pois-labels")["layout"]["icon-image"] == "lodge-marker-aerial"
    for sym_id in ("bowls-labels", "runs-labels", "lifts-labels", "pois-secondary-labels", "pois-labels", "peaks-labels"):
        p = _layer(aerial, sym_id)["paint"]
        assert p["text-halo-color"] == "#0B1017"
        assert p["text-halo-width"] == 2.8
        assert p["text-halo-blur"] == 0.35

    # NA intermediate ("red") renders Trail Blue; EU "red" renders Crimson Red (both stroke & labels)
    assert _match_colors(day, "runs-stroke", "line-color")["red"] == "#0E63E5"
    assert _match_colors(night, "runs-stroke", "line-color")["red"] == "#4E9AFF"
    assert _match_colors(aerial, "runs-stroke", "line-color")["red"] == "#3B82F6"
    assert _match_colors(day, "runs-labels", "text-color")["red"] == "#0E63E5"
    assert _match_colors(night, "runs-labels", "text-color")["red"] == "#4E9AFF"

    eu_day_p, eu_night_p, eu_aerial_p = write_all_styles(tmp_path / "styles_eu", "EU")
    eu_day = json.loads(eu_day_p.read_text(encoding="utf-8"))
    eu_night = json.loads(eu_night_p.read_text(encoding="utf-8"))
    eu_aerial = json.loads(eu_aerial_p.read_text(encoding="utf-8"))
    assert _match_colors(eu_day, "runs-stroke", "line-color")["red"] == "#D92626"
    assert _match_colors(eu_night, "runs-stroke", "line-color")["red"] == "#F25A5A"
    assert _match_colors(eu_aerial, "runs-stroke", "line-color")["red"] == "#FF4D4D"
    assert _match_colors(eu_day, "runs-labels", "text-color")["red"] == "#D92626"
    assert _match_colors(eu_night, "runs-labels", "text-color")["red"] == "#F25A5A"
    for eu_doc in (eu_day, eu_night, eu_aerial):
        eu_badge_expr = _layer(eu_doc, "runs-badges")["layout"]["icon-image"]
        eu_sprites = {eu_badge_expr[i + 1] for i in range(2, len(eu_badge_expr) - 1, 2)}
        assert eu_sprites == {
            "diff-eu-green",
            "diff-eu-blue",
            "diff-eu-red",
            "diff-eu-black",
            "diff-eu-park",
        }

    # Bundled Android style assets stay synced with styles.py (all 4 files including EU Aerial)
    android_out = write_android_styles(tmp_path / "android_out")
    assert len(android_out) == 4
    android_styles = Path(__file__).resolve().parent.parent.parent / "android" / "app" / "src" / "main" / "assets" / "styles"
    if android_styles.exists():
        assert json.loads((android_styles / "style_daylight.json").read_text(encoding="utf-8")) == day
        assert json.loads((android_styles / "style_flatlight.json").read_text(encoding="utf-8")) == night
        assert json.loads((android_styles / "style_aerial.json").read_text(encoding="utf-8")) == aerial
        eu_aerial_asset = json.loads((android_styles / "style_aerial_eu.json").read_text(encoding="utf-8"))
        assert eu_aerial_asset == eu_aerial
        assert eu_aerial_asset == json.loads(android_out[3].read_text(encoding="utf-8"))
        assert eu_aerial_asset["metadata"]["malamute:grading_system"] == "EU"
        assert _match_colors(eu_aerial_asset, "runs-stroke", "line-color")["red"] == "#FF4D4D"
        eu_asset_badge_expr = _layer(eu_aerial_asset, "runs-badges")["layout"]["icon-image"]
        assert {
            eu_asset_badge_expr[i + 1] for i in range(2, len(eu_asset_badge_expr) - 1, 2)
        } == {
            "diff-eu-green",
            "diff-eu-blue",
            "diff-eu-red",
            "diff-eu-black",
            "diff-eu-park",
        }


def test_high_lat_snapping_patched_footway_and_directional_split_lift(tmp_path: Path) -> None:
    from malamute_pack.dem import ElevationSampler
    from malamute_pack.graph_builder import build_graph_sqlite
    from malamute_pack.patches import CurationPatch

    xml_path = tmp_path / "polish.osm.xml"
    # At lat 70.0 deg (~cos=0.342), delta_lon=0.00072 deg is ~27.3m east-west (<30m)
    # Also includes a split uphill-only lift (201/202) and a patched footway (301).
    xml_path.write_text(
        """<?xml version="1.0" encoding="UTF-8"?>
<osm version="0.6" generator="malamute-test">
  <node id="1" lat="70.0020" lon="20.0000"/>
  <node id="2" lat="70.0000" lon="20.0000"/>
  <node id="3" lat="70.0000" lon="20.00072"/>
  <node id="4" lat="69.9980" lon="20.00072"/>
  <node id="10" lat="69.9980" lon="20.0000"><tag k="amenity" v="parking"/><tag k="name" v="Base"/></node>
  <node id="11" lat="70.0000" lon="20.0004"><tag k="aerialway" v="station"/><tag k="name" v="Mid"/></node>
  <node id="12" lat="70.0020" lon="20.0000"><tag k="aerialway" v="station"/><tag k="name" v="Summit"/></node>
  <node id="20" lat="69.9980" lon="20.0000"/>
  <node id="21" lat="69.9980" lon="20.00072"/>
  <way id="101">
    <nd ref="1"/><nd ref="2"/>
    <tag k="piste:type" v="downhill"/><tag k="piste:difficulty" v="intermediate"/><tag k="name" v="Upper"/>
  </way>
  <way id="102">
    <nd ref="3"/><nd ref="4"/>
    <tag k="piste:type" v="downhill"/><tag k="piste:difficulty" v="easy"/><tag k="name" v="Lower"/>
  </way>
  <way id="201">
    <nd ref="10"/><nd ref="11"/>
    <tag k="aerialway" v="gondola"/><tag k="name" v="Peak Gondola Lower"/><tag k="oneway" v="yes"/>
  </way>
  <way id="202">
    <nd ref="11"/><nd ref="12"/>
    <tag k="aerialway" v="gondola"/><tag k="name" v="Peak Gondola Upper"/><tag k="oneway" v="yes"/>
  </way>
  <way id="301">
    <nd ref="20"/><nd ref="21"/>
  </way>
</osm>
""",
        encoding="utf-8",
    )

    def _ele(lat: float, _lon: float) -> float:
        return 500.0 + (lat - 69.9980) * 100000.0

    osm_data = parse_osm_xml(xml_path)
    sampler = ElevationSampler(tmp_path / "dem", fallback_ele_fn=_ele)
    patches = [
        CurationPatch(
            patch_id="patch_footway",
            osm_type="way",
            osm_id=301,
            osm_safe=False,
            local_only=True,
            tag_deltas={"highway": "footway"},
        )
    ]
    db_path = tmp_path / "polish.sqlite"
    build_graph_sqlite(osm_data, sampler, db_path, patches=patches)

    conn = sqlite3.connect(db_path)
    try:
        # 1. High-latitude ~32m east-west piste endpoint snap succeeded (between lat=70.0 nodes)
        snap_edges = conn.execute(
            """
            SELECT e.edge_id
            FROM edges e
            JOIN nodes n1 ON e.from_node = n1.node_id
            JOIN nodes n2 ON e.to_node = n2.node_id
            WHERE e.logical_entity_id LIKE 'snap:%'
              AND ABS(n1.lat - 70.0) < 1e-6
              AND ABS(n2.lat - 70.0) < 1e-6
            """
        ).fetchall()
        assert len(snap_edges) == 2

        # 2. Patched highway=footway ingested as WALK_CONNECTOR
        fw_edges = conn.execute(
            "SELECT edge_id FROM edges WHERE logical_entity_id='footway:301' AND edge_kind='WALK_CONNECTOR'"
        ).fetchall()
        assert len(fw_edges) == 2

        # 3. Cross-way LIFT_STAY_ON is strictly directional (Lower -> Upper only) on uphill-only split lifts
        stay_edges = conn.execute(
            "SELECT from_node, to_node FROM edges WHERE logical_entity_id='lift_stay:11' AND edge_kind='LIFT_STAY_ON'"
        ).fetchall()
        assert len(stay_edges) == 1
        lower_ride_to = conn.execute(
            "SELECT to_node FROM edges WHERE logical_entity_id='lift:201' AND edge_kind='LIFT_RIDE'"
        ).fetchone()[0]
        upper_ride_from = conn.execute(
            "SELECT from_node FROM edges WHERE logical_entity_id='lift:202' AND edge_kind='LIFT_RIDE'"
        ).fetchone()[0]
        assert stay_edges[0] == (lower_ride_to, upper_ride_from)
    finally:
        conn.close()


def test_validator_zero_pois_still_checks_reachability(tmp_path: Path) -> None:
    from malamute_pack.validator import ValidationError

    # Strip all amenity/tourism/aerialway=station POI tags from mammoth.osm.xml -> 0 POIs
    no_poi_xml = tmp_path / "mammoth_no_poi.osm.xml"
    raw = (FIXTURES / "mammoth.osm.xml").read_text(encoding="utf-8")
    raw = (
        raw.replace('    <tag k="amenity" v="parking"/>\n', "")
        .replace('    <tag k="aerialway" v="station"/>\n', "")
    )
    no_poi_xml.write_text(raw, encoding="utf-8")

    skipack = build_pack_for_resort(
        "mammoth",
        no_poi_xml,
        tmp_path / "dem",
        tmp_path / "out",
        patch_file=None,
        fallback_ele_fn=_mammoth_ele,
    )
    res = validate_skipack(skipack)
    assert res["status"] == "VALID"
    assert res["stats"]["pois"] == 0

    # Break return path in graph.sqlite (delete all RUN edges) while pois is empty -> must fail reachability
    import hashlib
    broken_sp = tmp_path / "broken.skipack"
    extract_dir = tmp_path / "extracted"
    with zipfile.ZipFile(skipack, "r") as zf:
        zf.extractall(extract_dir)
    conn = sqlite3.connect(extract_dir / "graph.sqlite")
    try:
        conn.execute("DELETE FROM edges WHERE edge_kind='RUN'")
        conn.commit()
    finally:
        conn.close()
    h = hashlib.sha256()
    for payload in ("graph.sqlite", "vector.mbtiles", "terrain_dem.mbtiles", "style_daylight.json", "style_flatlight.json"):
        h.update((extract_dir / payload).read_bytes())
    m = json.loads((extract_dir / "manifest.json").read_text(encoding="utf-8"))
    m["pack_hash"] = h.hexdigest()[:12]
    (extract_dir / "manifest.json").write_text(json.dumps(m), encoding="utf-8")
    with zipfile.ZipFile(broken_sp, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        for p in extract_dir.iterdir():
            zf.write(p, arcname=p.name)

    with pytest.raises(ValidationError, match="Main SCC|No directed path"):
        validate_skipack(broken_sp)


def test_overpass_query_and_relation_parsing(tmp_path: Path) -> None:
    q = build_overpass_query((-119.07, 37.61, -118.99, 37.665))
    for needle in (
        'way["natural"~"wood|bare_rock|scree|glacier"]',
        'relation["natural"~"wood|bare_rock|scree|glacier"]["type"="multipolygon"]',
        'way["landuse"="forest"]',
        'relation["landuse"="forest"]["type"="multipolygon"]',
        'node["natural"="peak"]',
        'way["aerialway"="station"]',
        'way["amenity"~"restaurant|cafe|parking"]',
        'way["tourism"~"alpine_hut|information|chalet"]',
        'way["building"]["name"]',
    ):
        assert needle in q

    xml_str = """<?xml version="1.0" encoding="UTF-8"?>
<osm version="0.6" generator="malamute-test">
  <node id="1" lat="37.64" lon="-119.03"/>
  <node id="2" lat="37.65" lon="-119.03"/>
  <node id="3" lat="37.65" lon="-119.02"/>
  <node id="4" lat="37.64" lon="-119.02"/>
  <way id="10" version="2">
    <nd ref="1"/><nd ref="2"/><nd ref="3"/><nd ref="4"/><nd ref="1"/>
  </way>
  <relation id="99" version="3">
    <member type="way" ref="10" role="outer"/>
    <tag k="type" v="multipolygon"/>
    <tag k="landuse" v="forest"/>
  </relation>
</osm>
"""
    xml_path = tmp_path / "rel.osm.xml"
    gz_path = tmp_path / "rel.osm.xml.gz"
    xml_path.write_text(xml_str, encoding="utf-8")
    with gzip.open(gz_path, "wb") as f:
        f.write(xml_str.encode("utf-8"))

    for p in (xml_path, gz_path):
        parsed = parse_osm_xml(p)
        assert 99 in parsed.relations
        rel = parsed.relations[99]
        assert rel.version == 3
        assert rel.tags["landuse"] == "forest"
        assert len(rel.members) == 1
        assert rel.members[0].member_type == "way"
        assert rel.members[0].ref == 10
        assert rel.members[0].role == "outer"


def test_trees_landcover_cliffs_and_tiered_pois(tmp_path: Path) -> None:
    import subprocess
    from shapely.geometry import shape
    from malamute_pack.dem import ElevationSampler
    from malamute_pack.graph_builder import build_graph_sqlite
    from malamute_pack.tiles import build_vector_mbtiles

    bbox = (-119.05, 37.62, -119.01, 37.65)
    xml_path = tmp_path / "carto.osm.xml"
    xml_path.write_text(
        """<?xml version="1.0" encoding="UTF-8"?>
<osm version="0.6" generator="malamute-test">
  <!-- Lift & run backbone -->
  <node id="1" lat="37.645" lon="-119.035"><tag k="aerialway" v="station"/><tag k="name" v="Main Station"/></node>
  <node id="2" lat="37.630" lon="-119.035"><tag k="aerialway" v="station"/><tag k="name" v=""/></node>
  <node id="3" lat="37.6302" lon="-119.0348"/>
  <node id="4" lat="37.6448" lon="-119.0348"/>
  <way id="10">
    <nd ref="1"/><nd ref="2"/>
    <tag k="aerialway" v="chair_lift"/><tag k="name" v="Summit Express"/>
  </way>
  <way id="11">
    <nd ref="3"/><nd ref="4"/>
    <tag k="piste:type" v="downhill"/><tag k="piste:difficulty" v="easy"/><tag k="name" v="Broadway"/>
  </way>

  <!-- Cliff with explicit direction (west -> east) and a peak sharing a cliff vertex -->
  <node id="20" lat="37.635" lon="-119.038"/>
  <node id="22" lat="37.635" lon="-119.037"><tag k="natural" v="peak"/><tag k="name" v="Cliff Peak"/></node>
  <node id="21" lat="37.635" lon="-119.036"/>
  <way id="200">
    <nd ref="20"/><nd ref="22"/><nd ref="21"/>
    <tag k="natural" v="cliff"/>
  </way>

  <!-- Peaks & POIs (node + way deduplication + generic + secondary + lodge) -->
  <node id="30" lat="37.629" lon="-119.035"><tag k="natural" v="peak"/><tag k="name" v="Lincoln Peak"/><tag k="ele" v="3369"/></node>
  <node id="31" lat="37.631" lon="-119.035"><tag k="natural" v="peak"/><tag k="name" v="DEM Peak"/></node>
  <node id="32" lat="37.645" lon="-119.034"><tag k="amenity" v="toilets"/></node>
  <node id="33" lat="37.644" lon="-119.033"><tag k="amenity" v="cafe"/><tag k="name" v="Slope Coffee"/></node>
  <node id="34" lat="37.643" lon="-119.033"><tag k="amenity" v="restaurant"/><tag k="name" v="Canyon Lodge"/></node>
  <node id="35" lat="37.750" lon="-119.033"><tag k="amenity" v="restaurant"/><tag k="name" v="Far Off Resort Cafe"/></node>

  <!-- Same-name way building within 60m of node 34 (should deduplicate, not double-insert) -->
  <node id="40" lat="37.6430" lon="-119.0331"/>
  <node id="41" lat="37.6432" lon="-119.0331"/>
  <node id="42" lat="37.6432" lon="-119.0329"/>
  <node id="43" lat="37.6430" lon="-119.0329"/>
  <way id="400">
    <nd ref="40"/><nd ref="41"/><nd ref="42"/><nd ref="43"/><nd ref="40"/>
    <tag k="building" v="yes"/><tag k="name" v="Canyon Lodge"/>
  </way>

  <!-- Large restaurant polygon >= 250m2 without lodge keyword -> promoted to poi_tier=1 kind=lodge -->
  <node id="50" lat="37.6400" lon="-119.0320"/>
  <node id="51" lat="37.6403" lon="-119.0320"/>
  <node id="52" lat="37.6403" lon="-119.0316"/>
  <node id="53" lat="37.6400" lon="-119.0316"/>
  <way id="500">
    <nd ref="50"/><nd ref="51"/><nd ref="52"/><nd ref="53"/><nd ref="50"/>
    <tag k="amenity" v="restaurant"/><tag k="name" v="Mid Bistro"/>
  </way>

  <!-- Oversized forest multipolygon extending far outside bbox + inner clearing + dangling unclosed ring -->
  <node id="60" lat="37.50" lon="-119.20"/>
  <node id="61" lat="37.80" lon="-119.20"/>
  <node id="62" lat="37.80" lon="-118.80"/>
  <node id="63" lat="37.50" lon="-118.80"/>
  <node id="64" lat="37.632" lon="-119.040"/>
  <node id="65" lat="37.638" lon="-119.040"/>
  <node id="66" lat="37.638" lon="-119.030"/>
  <node id="67" lat="37.632" lon="-119.030"/>
  <node id="68" lat="37.641" lon="-119.041"/>
  <node id="69" lat="37.642" lon="-119.041"/>
  <way id="600"><nd ref="60"/><nd ref="61"/><nd ref="62"/><nd ref="63"/><nd ref="60"/></way>
  <way id="601"><nd ref="64"/><nd ref="65"/><nd ref="66"/><nd ref="67"/><nd ref="64"/></way>
  <way id="602"><nd ref="68"/><nd ref="69"/></way>
  <relation id="700">
    <member type="way" ref="600" role="outer"/>
    <member type="way" ref="601" role="inner"/>
    <member type="way" ref="602" role="outer"/>
    <tag k="type" v="multipolygon"/>
    <tag k="landuse" v="forest"/>
  </relation>

  <!-- Landcover glacier & bare_rock closed ways -->
  <node id="70" lat="37.622" lon="-119.045"/>
  <node id="71" lat="37.625" lon="-119.045"/>
  <node id="72" lat="37.625" lon="-119.041"/>
  <node id="73" lat="37.622" lon="-119.041"/>
  <way id="701">
    <nd ref="70"/><nd ref="71"/><nd ref="72"/><nd ref="73"/><nd ref="70"/>
    <tag k="natural" v="glacier"/>
  </way>
</osm>
""",
        encoding="utf-8",
    )

    osm_data = parse_osm_xml(xml_path)
    sampler = ElevationSampler(tmp_path / "dem", fallback_ele_fn=_mammoth_ele)
    db_path = tmp_path / "carto.sqlite"
    res = build_graph_sqlite(osm_data, sampler, db_path, bbox=bbox)
    feats = res["ski_features"]

    # Cliffs preserve OSM way direction
    cliffs = [f for f in feats if f["properties"]["layer_type"] == "cliffs"]
    assert len(cliffs) == 1
    assert cliffs[0]["geometry"]["coordinates"] == [[-119.038, 37.635], [-119.037, 37.635], [-119.036, 37.635]]

    # Trees clipped strictly to bbox and preserve inner hole
    trees = [f for f in feats if f["properties"]["layer_type"] == "trees"]
    assert len(trees) == 1
    tree_geom = shape(trees[0]["geometry"])
    minx, miny, maxx, maxy = tree_geom.bounds
    assert minx >= bbox[0] - 1e-6 and miny >= bbox[1] - 1e-6
    assert maxx <= bbox[2] + 1e-6 and maxy <= bbox[3] + 1e-6
    assert len(tree_geom.interiors) == 1

    # Landcover emits glacier
    landcover = [f for f in feats if f["properties"]["layer_type"] == "landcover"]
    assert len(landcover) == 1
    assert landcover[0]["properties"]["kind"] == "glacier"

    # POIs classification & deduplication
    pois = [f for f in feats if f["properties"]["layer_type"] == "pois"]
    by_name = {f["properties"]["name"]: f["properties"] for f in pois}
    assert by_name["Lincoln Peak"]["poi_tier"] == 1
    assert by_name["Lincoln Peak"]["kind"] == "peak"
    assert by_name["Lincoln Peak"]["ele"] == 3369
    assert by_name["DEM Peak"]["kind"] == "peak"
    assert isinstance(by_name["DEM Peak"]["ele"], int)
    assert by_name["Main Station"]["poi_tier"] == 1
    assert by_name["Main Station"]["kind"] == "lodge"
    assert by_name["Mid Bistro"]["poi_tier"] == 1
    assert by_name["Mid Bistro"]["kind"] == "lodge"
    assert by_name["Canyon Lodge"]["poi_tier"] == 1
    assert by_name["Slope Coffee"]["poi_tier"] == 2
    assert by_name["Toilets"]["poi_tier"] == 3
    assert "" not in by_name
    assert "Far Off Resort Cafe" not in by_name
    assert sum(1 for f in pois if f["properties"]["name"] == "Canyon Lodge") == 1

    # Generic POIs still exist in graph.sqlite (unnamed station POIs dropped), and cliff-vertex peaks anchor without crossing cliffs
    cliff_line = LineString(cliffs[0]["geometry"]["coordinates"])
    conn = sqlite3.connect(db_path)
    try:
        db_poi_rows = conn.execute("SELECT name, category FROM pois").fetchall()
        db_poi_names = {r[0] for r in db_poi_rows}
        db_poi_cats = {r[0]: r[1] for r in db_poi_rows}
        assert {"Toilets", "Lincoln Peak", "Cliff Peak", "Mid Bistro", "Canyon Lodge"}.issubset(db_poi_names)
        assert "Station" not in db_poi_names
        assert db_poi_cats["Canyon Lodge"] == "lodge"
        for (gwkb,) in conn.execute("SELECT geom_wkb FROM edges WHERE edge_kind='WALK_CONNECTOR'").fetchall():
            assert not wkb.loads(gwkb).intersects(cliff_line)
    finally:
        conn.close()

    # Vector MBTiles includes all layers and decodes cleanly
    vec_mb = tmp_path / "vector.mbtiles"
    build_vector_mbtiles(bbox, feats, {"type": "FeatureCollection", "features": []}, tmp_path / "tiles", vec_mb)
    dec = subprocess.run(["tippecanoe-decode", str(vec_mb), "12", "693", "1585"], capture_output=True, text=True, check=True)
    decoded = json.loads(dec.stdout)
    decoded_layers = {lyr["properties"]["layer"] for lyr in decoded["features"]}
    assert {"trees", "landcover", "cliffs", "runs", "lifts", "pois"}.issubset(decoded_layers)


def test_manifest_sha256_pack_hash_validation_and_osm_cache_skip(tmp_path: Path, monkeypatch) -> None:
    from click.testing import CliRunner
    from malamute_pack.cli import main as cli_main
    from malamute_pack.osm import fetch_osm_xml
    from malamute_pack.validator import ValidationError

    build_dir = tmp_path / "build"
    sp = build_pack_for_resort(
        "mammoth",
        FIXTURES / "mammoth.osm.xml",
        tmp_path / "dem",
        build_dir,
        patch_file=None,
        fallback_ele_fn=_mammoth_ele,
    )
    manifest_out = build_dir / "manifest.json"
    runner = CliRunner()
    res = runner.invoke(cli_main, ["manifest", "--build-dir", str(build_dir), "--out", str(manifest_out)])
    assert res.exit_code == 0, res.output
    manifest_doc = json.loads(manifest_out.read_text(encoding="utf-8"))
    assert len(manifest_doc["packs"]) == 1
    entry = manifest_doc["packs"][0]
    assert entry["file"] == "mammoth.skipack"
    assert entry["size_bytes"] == sp.stat().st_size
    assert len(entry["sha256"]) == 64
    assert entry["stats"]["runs"] > 0
    assert entry["stats"]["lifts"] > 0

    # Tampered pack_hash must fail validate_skipack
    tampered = tmp_path / "tampered.skipack"
    ext = tmp_path / "ext"
    with zipfile.ZipFile(sp, "r") as zf:
        zf.extractall(ext)
    m = json.loads((ext / "manifest.json").read_text(encoding="utf-8"))
    m["pack_hash"] = "000000000000"
    (ext / "manifest.json").write_text(json.dumps(m), encoding="utf-8")
    with zipfile.ZipFile(tampered, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        for p in ext.iterdir():
            zf.write(p, arcname=p.name)
    with pytest.raises(ValidationError, match="pack_hash mismatch"):
        validate_skipack(tampered)

    # Cached OSM file with <osm skips network
    cached_osm = tmp_path / "cached.osm.xml"
    cached_osm.write_text('<?xml version="1.0"?><osm version="0.6"></osm>', encoding="utf-8")
    monkeypatch.setattr("httpx.Client", lambda *a, **kw: (_ for _ in ()).throw(AssertionError("should not fetch")))
    assert fetch_osm_xml((-119.07, 37.61, -118.99, 37.665), cached_osm) == cached_osm


def test_footway_interior_nodes_no_snap_chords_and_component_bridging(tmp_path: Path) -> None:
    import rustworkx as rx
    from malamute_pack.dem import ElevationSampler
    from malamute_pack.graph_builder import build_graph_sqlite

    # Curved U-bend footway 1 (nodes 1-2-3-4-5, all <= 25m apart) plus disconnected
    # footway 2 (nodes 10-11) starting 15m from node 5.
    xml_path = tmp_path / "footway_chords.osm.xml"
    xml_path.write_text(
        """<?xml version="1.0" encoding="UTF-8"?>
<osm version="0.6" generator="malamute-test">
  <node id="1" lat="50.11400" lon="-122.95500"/>
  <node id="2" lat="50.11412" lon="-122.95492"/>
  <node id="3" lat="50.11416" lon="-122.95480"/>
  <node id="4" lat="50.11410" lon="-122.95472"/>
  <node id="5" lat="50.11400" lon="-122.95476"/>
  <node id="10" lat="50.11400" lon="-122.95455"/>
  <node id="11" lat="50.11400" lon="-122.95420"/>
  <way id="1001">
    <nd ref="1"/><nd ref="2"/><nd ref="3"/><nd ref="4"/><nd ref="5"/>
    <tag k="highway" v="footway"/>
  </way>
  <way id="1002">
    <nd ref="10"/><nd ref="11"/>
    <tag k="highway" v="footway"/>
  </way>
</osm>
""",
        encoding="utf-8",
    )

    osm_data = parse_osm_xml(xml_path)
    sampler = ElevationSampler(tmp_path / "dem", fallback_ele_fn=lambda _lat, _lon: 675.0)
    db_path = tmp_path / "fw.sqlite"
    build_graph_sqlite(osm_data, sampler, db_path)

    conn = sqlite3.connect(db_path)
    try:
        edges = conn.execute(
            "SELECT from_node, to_node, logical_entity_id, length_m, base_duration_s FROM edges"
        ).fetchall()
    finally:
        conn.close()

    fw1_nodes = {u for u, v, lid, _, _ in edges if lid == "footway:1001"} | {
        v for u, v, lid, _, _ in edges if lid == "footway:1001"
    }
    fw2_nodes = {u for u, v, lid, _, _ in edges if lid == "footway:1002"} | {
        v for u, v, lid, _, _ in edges if lid == "footway:1002"
    }
    assert len(fw1_nodes) == 5
    assert len(fw2_nodes) == 2

    # 1. Zero snap:* chords inside the same footway component
    same_comp_snaps = [
        (u, v, lid)
        for u, v, lid, _, _ in edges
        if lid.startswith("snap:") and u in fw1_nodes and v in fw1_nodes
    ]
    assert same_comp_snaps == []

    # 2. Disconnected footway component bridges via snap:* priced strictly slower than footway:* (<= 1.0 m/s)
    bridge_snaps = [
        (u, v, lid, length_m, dur_s)
        for u, v, lid, length_m, dur_s in edges
        if lid.startswith("snap:")
        and ((u in fw1_nodes and v in fw2_nodes) or (u in fw2_nodes and v in fw1_nodes))
    ]
    assert len(bridge_snaps) >= 2
    for _, _, _, length_m, dur_s in bridge_snaps:
        assert dur_s >= round(max(0.05, length_m / 1.0), 2) - 1e-6

    # 3. Shortest path across curved footway 1 uses footway:1001 exclusively (0 snap:* shortcuts)
    g = rx.PyDiGraph()
    n2i = {nid: g.add_node(nid) for nid in fw1_nodes | fw2_nodes}
    for u, v, lid, _, dur_s in edges:
        g.add_edge(n2i[u], n2i[v], (dur_s, lid))
    # Find endpoints of footway 1 (degree 1 in footway:1001)
    fw1_deg = {nid: 0 for nid in fw1_nodes}
    for u, v, lid, _, _ in edges:
        if lid == "footway:1001":
            fw1_deg[u] += 1
    end_a, end_b = [nid for nid, deg in fw1_deg.items() if deg == 1]
    path = rx.dijkstra_shortest_paths(g, n2i[end_a], n2i[end_b], weight_fn=lambda d: d[0])[n2i[end_b]]
    for a, b in zip(path, path[1:]):
        best = min([d for _, v, d in g.out_edges(a) if v == b], key=lambda x: x[0])
        assert best[1] == "footway:1001"


def test_validator_enforces_minzoom_8_and_offline_style_urls(tmp_path: Path) -> None:
    import hashlib
    from malamute_pack.validator import ValidationError

    sp = build_pack_for_resort(
        "mammoth",
        FIXTURES / "mammoth.osm.xml",
        tmp_path / "dem",
        tmp_path / "out",
        patch_file=None,
        fallback_ele_fn=_mammoth_ele,
    )
    assert validate_skipack(sp)["status"] == "VALID"

    def _repack_mutated(mutate_fn, out_name: str) -> Path:
        ext = tmp_path / f"ext_{out_name}"
        with zipfile.ZipFile(sp, "r") as zf:
            zf.extractall(ext)
        mutate_fn(ext)
        h = hashlib.sha256()
        for payload in (
            "graph.sqlite",
            "vector.mbtiles",
            "terrain_dem.mbtiles",
            "style_daylight.json",
            "style_flatlight.json",
        ):
            h.update((ext / payload).read_bytes())
        m = json.loads((ext / "manifest.json").read_text(encoding="utf-8"))
        m["pack_hash"] = h.hexdigest()[:12]
        (ext / "manifest.json").write_text(json.dumps(m), encoding="utf-8")
        out_sp = tmp_path / f"{out_name}.skipack"
        with zipfile.ZipFile(out_sp, "w", compression=zipfile.ZIP_DEFLATED) as zf:
            for p in ext.iterdir():
                zf.write(p, arcname=p.name)
        return out_sp

    # 1. Inject remote https:// URL into style_flatlight.json sprite -> rejected
    def _add_remote_sprite(ext: Path) -> None:
        doc = json.loads((ext / "style_flatlight.json").read_text(encoding="utf-8"))
        doc["sprite"] = "https://example.com/sprite"
        (ext / "style_flatlight.json").write_text(json.dumps(doc), encoding="utf-8")

    with pytest.raises(ValidationError, match="disallowed remote URL"):
        validate_skipack(_repack_mutated(_add_remote_sprite, "remote_sprite"))

    # 2. Inject remote http:// URL into style_daylight.json source -> rejected
    def _add_remote_source(ext: Path) -> None:
        doc = json.loads((ext / "style_daylight.json").read_text(encoding="utf-8"))
        doc["sources"]["aerial-remote"] = {"type": "raster", "tiles": ["http://example.com/{z}/{x}/{y}.png"]}
        (ext / "style_daylight.json").write_text(json.dumps(doc), encoding="utf-8")

    with pytest.raises(ValidationError, match="disallowed remote URL"):
        validate_skipack(_repack_mutated(_add_remote_source, "remote_source"))

    # 3. Raise terrain_dem.mbtiles minzoom to 10 -> rejected
    def _raise_dem_minzoom(ext: Path) -> None:
        conn = sqlite3.connect(ext / "terrain_dem.mbtiles")
        try:
            conn.execute("UPDATE metadata SET value='10' WHERE name='minzoom'")
            conn.commit()
        finally:
            conn.close()

    with pytest.raises(ValidationError, match="minzoom"):
        validate_skipack(_repack_mutated(_raise_dem_minzoom, "dem_min10"))

    # 4. Raise vector.mbtiles minzoom to 10 -> rejected
    def _raise_vec_minzoom(ext: Path) -> None:
        conn = sqlite3.connect(ext / "vector.mbtiles")
        try:
            conn.execute("UPDATE metadata SET value='10' WHERE name='minzoom'")
            conn.commit()
        finally:
            conn.close()

    with pytest.raises(ValidationError, match="minzoom"):
        validate_skipack(_repack_mutated(_raise_vec_minzoom, "vec_min10"))


def test_parallel_fetch_terrarium_tiles_cache_and_retries(tmp_path: Path, monkeypatch) -> None:
    import threading
    import time
    import httpx
    from malamute_pack.dem import fetch_terrarium_tiles, tiles_for_bbox

    bbox = (-119.070, 37.610, -118.990, 37.665)
    zooms = [8, 9, 10, 11, 12]
    expected_tiles = [
        (z, x, y)
        for z in zooms
        for _, x, y in tiles_for_bbox(bbox, z)
    ]
    assert len(expected_tiles) >= 6

    # Pre-seed one cached tile so cache-hit skip is preserved without overwriting
    cached_z, cached_x, cached_y = expected_tiles[0]
    cached_path = tmp_path / str(cached_z) / str(cached_x) / f"{cached_y}.png"
    cached_path.parent.mkdir(parents=True, exist_ok=True)
    cached_path.write_bytes(b"CACHED_PNG_SENTINEL")

    retry_z, retry_x, retry_y = expected_tiles[1]
    retry_suffix = f"/terrarium/{retry_z}/{retry_x}/{retry_y}.png"

    lock = threading.Lock()
    counts: dict[str, int] = {}
    in_flight = 0
    max_in_flight = 0
    entered = 0
    barrier = threading.Barrier(2, timeout=2.0)

    def handler(request: httpx.Request) -> httpx.Response:
        nonlocal in_flight, max_in_flight, entered
        wait_barrier = False
        with lock:
            in_flight += 1
            max_in_flight = max(max_in_flight, in_flight)
            attempt = counts.get(request.url.path, 0) + 1
            counts[request.url.path] = attempt
            if entered < 2:
                entered += 1
                wait_barrier = True
        try:
            if wait_barrier:
                barrier.wait()
            if request.url.path.endswith(retry_suffix) and attempt == 1:
                return httpx.Response(503, text="transient error")
            return httpx.Response(200, content=f"PNG:{request.url.path}".encode("utf-8"))
        finally:
            with lock:
                in_flight -= 1

    orig_client = httpx.Client
    transport = httpx.MockTransport(handler)
    monkeypatch.setattr(
        "malamute_pack.dem.httpx.Client",
        lambda *args, **kwargs: orig_client(*args, transport=transport, **kwargs),
    )
    monkeypatch.setattr("malamute_pack.dem.time.sleep", lambda _s: None)

    paths = fetch_terrarium_tiles(bbox, zooms, tmp_path, max_workers=8)
    assert len(paths) == len(expected_tiles)
    assert paths == [tmp_path / str(z) / str(x) / f"{y}.png" for z, x, y in expected_tiles]

    # Cached tile untouched and never requested over network
    assert cached_path.read_bytes() == b"CACHED_PNG_SENTINEL"
    assert f"/elevation-tiles-prod/terrarium/{cached_z}/{cached_x}/{cached_y}.png" not in counts
    # Retry target fetched twice (initial 503 + retry 200)
    assert counts[f"/elevation-tiles-prod{retry_suffix}"] == 2
    # Verified concurrent execution across worker threads
    assert max_in_flight >= 2
    for z, x, y in expected_tiles[1:]:
        p = tmp_path / str(z) / str(x) / f"{y}.png"
        assert p.read_bytes() == f"PNG:/elevation-tiles-prod/terrarium/{z}/{x}/{y}.png".encode("utf-8")

    # Second call with all tiles cached performs zero network requests
    counts.clear()
    paths2 = fetch_terrarium_tiles(bbox, zooms, tmp_path, max_workers=8)
    assert paths2 == paths
    assert counts == {}


def test_resort_registry_and_fixture_integrity() -> None:
    from malamute_pack.resorts import RESORTS, get_resort

    expected_ids = {
        "mammoth",
        "palisades",
        "whistler",
        "heavenly",
        "northstar",
        "kirkwood",
        "sugar_bowl",
        "sierra_at_tahoe",
        "mt_rose",
        "crystal_mountain",
        "snoqualmie",
        "alpental",
        "stevens_pass",
        "mt_baker",
        "mt_bachelor",
    }
    assert set(RESORTS.keys()) == expected_ids

    for rid in sorted(expected_ids):
        cfg = get_resort(rid.upper())
        assert cfg.resort_id == rid
        min_lon, min_lat, max_lon, max_lat = cfg.bbox
        assert -135.0 <= min_lon < max_lon <= -110.0
        assert 34.0 <= min_lat < max_lat <= 55.0
        assert cfg.grading_system == "NA"
        assert 0 < cfg.max_pack_bytes <= 12 * 1024 * 1024

        gz_path = FIXTURES / f"{rid}.osm.xml.gz"
        assert gz_path.exists(), f"Missing fixture {gz_path}"
        assert gz_path.stat().st_size > 10_000
        raw = gzip.decompress(gz_path.read_bytes())
        assert b"<osm " in raw[:1024]
        assert b"</osm>" in raw[-512:]

        osm_data = parse_osm_xml(gz_path)
        piste_cnt = sum(
            1 for w in osm_data.ways.values() if w.tags.get("piste:type") in ("downhill", "snow_park")
        )
        lift_cnt = sum(
            1
            for w in osm_data.ways.values()
            if w.tags.get("aerialway") not in (None, "pylon", "station", "goods")
        )
        poi_cnt = sum(
            1
            for n in osm_data.nodes.values()
            if (
                n.tags.get("amenity")
                or n.tags.get("tourism")
                or n.tags.get("aerialway")
                or n.tags.get("natural") == "peak"
            )
        )
        assert piste_cnt > 0 and lift_cnt > 0 and poi_cnt > 0

        patch_path = PATCHES / f"{rid}.yaml"
        if patch_path.exists():
            validate_patches(load_patches(patch_path), osm_data)


def test_undulating_multileg_uphill_lift_and_connection_pistes(tmp_path: Path) -> None:
    import hashlib
    from malamute_pack.validator import ValidationError

    # Synthetic Mt. Baker bbox resort with:
    # 1) Multi-leg oneway=yes lift dipping -10m to midstation before climbing +250m to summit
    # 2) Upper run -> piste:type=connection -> Lower run
    # 3) A way carrying both piste:type=connection and highway=footway (ingested only as WALK_CONNECTOR)
    xml_path = tmp_path / "baker_undulating.osm.xml"
    xml_path.write_text(
        """<?xml version="1.0" encoding="UTF-8"?>
<osm version="0.6" generator="malamute-test">
  <node id="1" lat="48.8620" lon="-121.6790"><tag k="aerialway" v="station"/><tag k="name" v="Base"/></node>
  <node id="2" lat="48.8584" lon="-121.6780"><tag k="aerialway" v="station"/><tag k="name" v="Mid"/></node>
  <node id="3" lat="48.8535" lon="-121.6765"><tag k="aerialway" v="station"/><tag k="name" v="Top"/></node>
  <node id="4" lat="48.8565" lon="-121.6775"/>
  <node id="5" lat="48.8595" lon="-121.6783"/>
  <node id="6" lat="48.8620" lon="-121.6789"><tag k="amenity" v="parking"/><tag k="name" v="Lot"/></node>
  <way id="101">
    <nd ref="1"/><nd ref="2"/><nd ref="3"/>
    <tag k="aerialway" v="chair_lift"/><tag k="name" v="Chair 1"/><tag k="oneway" v="yes"/>
  </way>
  <way id="201">
    <nd ref="3"/><nd ref="4"/>
    <tag k="piste:type" v="downhill"/><tag k="piste:difficulty" v="advanced"/><tag k="name" v="Upper"/>
  </way>
  <way id="202">
    <nd ref="4"/><nd ref="5"/>
    <tag k="piste:type" v="connection"/><tag k="piste:difficulty" v="easy"/><tag k="name" v="Mid Traverse"/>
  </way>
  <way id="203">
    <nd ref="5"/><nd ref="1"/>
    <tag k="piste:type" v="downhill"/><tag k="piste:difficulty" v="easy"/><tag k="name" v="Lower"/>
  </way>
  <way id="204">
    <nd ref="1"/><nd ref="6"/>
    <tag k="piste:type" v="connection"/><tag k="highway" v="footway"/>
  </way>
</osm>
""",
        encoding="utf-8",
    )

    def _undulating_ele(lat: float, _lon: float) -> float:
        if lat >= 48.8605:
            return 1288.0
        if lat >= 48.8575:
            return 1278.0  # -10m midstation dip relative to Base
        if lat >= 48.8555:
            return 1390.0
        return 1528.0

    sp = build_pack_for_resort(
        "mt_baker",
        xml_path,
        tmp_path / "dem",
        tmp_path / "out",
        patch_file=None,
        fallback_ele_fn=_undulating_ele,
    )
    res = validate_skipack(sp)
    assert res["status"] == "VALID"

    ext = tmp_path / "ext"
    with zipfile.ZipFile(sp, "r") as zf:
        zf.extractall(ext)

    conn = sqlite3.connect(ext / "graph.sqlite")
    try:
        lift_rides = conn.execute(
            "SELECT ele_delta_m, base_duration_s, length_m FROM edges WHERE logical_entity_id='lift:101' AND edge_kind='LIFT_RIDE' ORDER BY edge_id"
        ).fetchall()
        assert len(lift_rides) == 2
        assert lift_rides[0][0] == pytest.approx(-10.0, abs=0.1)
        assert lift_rides[1][0] == pytest.approx(250.0, abs=0.1)
        # Forward leg across dip is NOT 3x penalized (4.5 m/s nominal speed)
        assert lift_rides[0][1] == pytest.approx(lift_rides[0][2] / 4.5, rel=0.05)

        conn_edges = conn.execute(
            "SELECT edge_kind, is_catwalk FROM edges WHERE logical_entity_id='piste:202'"
        ).fetchall()
        assert conn_edges == [("RUN", 1)]

        # Way 204 (both piste:type=connection & highway=footway) is ONLY WALK_CONNECTOR, not RUN
        assert conn.execute(
            "SELECT COUNT(*) FROM edges WHERE logical_entity_id='piste:204'"
        ).fetchone()[0] == 0
        assert conn.execute(
            "SELECT COUNT(*) FROM edges WHERE logical_entity_id='footway:204' AND edge_kind='WALK_CONNECTOR'"
        ).fetchone()[0] == 2

        # Negative test: net-downhill uphill-only lift still fails ValidationError
        conn.execute("UPDATE edges SET ele_delta_m=-200.0 WHERE logical_entity_id='lift:101' AND edge_kind='LIFT_RIDE'")
        conn.commit()
    finally:
        conn.close()

    h = hashlib.sha256()
    for payload in ("graph.sqlite", "vector.mbtiles", "terrain_dem.mbtiles", "style_daylight.json", "style_flatlight.json"):
        h.update((ext / payload).read_bytes())
    m = json.loads((ext / "manifest.json").read_text(encoding="utf-8"))
    m["pack_hash"] = h.hexdigest()[:12]
    (ext / "manifest.json").write_text(json.dumps(m), encoding="utf-8")
    broken_sp = tmp_path / "broken_lift.skipack"
    with zipfile.ZipFile(broken_sp, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        for p in ext.iterdir():
            zf.write(p, arcname=p.name)

    with pytest.raises(ValidationError, match="Downhill LIFT_RIDE"):
        validate_skipack(broken_sp)


def _repack_skipack_with_sqlite(src_skipack: Path, out_skipack: Path, mutate_conn_fn) -> Path:
    import hashlib

    ext = out_skipack.parent / f"ext_{out_skipack.stem}"
    ext.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(src_skipack, "r") as zf:
        zf.extractall(ext)
    conn = sqlite3.connect(ext / "graph.sqlite")
    try:
        mutate_conn_fn(conn)
        conn.commit()
    finally:
        conn.close()

    h = hashlib.sha256()
    for payload in (
        "graph.sqlite",
        "vector.mbtiles",
        "terrain_dem.mbtiles",
        "style_daylight.json",
        "style_flatlight.json",
    ):
        h.update((ext / payload).read_bytes())
    m = json.loads((ext / "manifest.json").read_text(encoding="utf-8"))
    m["pack_hash"] = h.hexdigest()[:12]
    (ext / "manifest.json").write_text(json.dumps(m), encoding="utf-8")
    with zipfile.ZipFile(out_skipack, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        for p in ext.iterdir():
            zf.write(p, arcname=p.name)
    return out_skipack


def test_linter_synthetic_topology_and_metadata_issues(tmp_path: Path) -> None:
    from click.testing import CliRunner
    from malamute_pack.cli import main as cli_main
    from malamute_pack.linter import lint_skipack, should_fail

    # 1. Clean baseline synthetic resort with bidirectional gondola + named lodge + downhill return
    clean_xml = tmp_path / "clean.osm.xml"
    clean_xml.write_text(
        """<?xml version="1.0" encoding="UTF-8"?>
<osm version="0.6" generator="malamute-test">
  <node id="1" lat="37.6510" lon="-119.0350"><tag k="aerialway" v="station"/><tag k="name" v="Base Station"/></node>
  <node id="2" lat="37.6400" lon="-119.0350"><tag k="aerialway" v="station"/><tag k="name" v="Summit Station"/></node>
  <node id="3" lat="37.6510" lon="-119.0349"><tag k="tourism" v="chalet"/><tag k="name" v="Alpine Base Chalet"/></node>
  <way id="101">
    <nd ref="1"/><nd ref="2"/>
    <tag k="aerialway" v="gondola"/><tag k="name" v="Summit Gondola"/><tag k="oneway" v="no"/>
  </way>
  <way id="201">
    <nd ref="2"/><nd ref="1"/>
    <tag k="piste:type" v="downhill"/><tag k="piste:difficulty" v="easy"/><tag k="name" v="Home Run"/>
  </way>
</osm>
""",
        encoding="utf-8",
    )
    clean_sp = build_pack_for_resort(
        "mammoth",
        clean_xml,
        tmp_path / "dem",
        tmp_path / "clean_out",
        patch_file=None,
        fallback_ele_fn=_mammoth_ele,
    )
    clean_report = lint_skipack(clean_sp)
    assert clean_report.counts["ERROR"] == 0
    assert clean_report.counts["WARN"] == 0
    assert clean_report.primary_lodge is not None
    assert clean_report.primary_lodge["name"] == "Alpine Base Chalet"

    # 2. Mutate clean pack to inject:
    #    - mid-mountain easy dead-end trap (>60m above base, >250m from escape -> ERROR)
    #    - disconnected island with named lift >=30m climb -> ERROR
    #    - stranded lift top & base (>350m from trails) -> ERROR
    #    - reversed uphill one-way RUN (+28m) -> WARN
    #    - unknown difficulty -> WARN
    #    - unnamed RUN > 120m -> INFO
    #    - disconnected POI & distant POI (>250m) -> WARN
    #    - non-downloading gondola -> WARN
    def _inject_issues(conn: sqlite3.Connection) -> None:
        ins_edge = (
            "INSERT INTO edges (edge_id, from_node, to_node, logical_entity_id, edge_kind, name, "
            "piste_ref, difficulty, base_duration_s, length_m, ele_delta_m, avg_grade, "
            "is_catwalk, is_surface_lift, allow_download, geom_wkb) VALUES "
        )
        conn.execute("UPDATE edges SET allow_download=0 WHERE logical_entity_id='lift:101'")
        # Dead-end trap: node 2 (summit ~3058m) -> node 9001 (~2850m, ~600m east, no out edges)
        conn.execute(
            "INSERT INTO nodes VALUES (9001, 37.6460, -119.0260, 2850.0, 'PISTE')"
        )
        conn.execute(
            ins_edge + "(9001, 2, 9001, 'piste:9001', 'RUN', 'Dead End Chute', '', 'blue', 40.0, 850.0, -208.0, -0.24, 0, 0, 0, X'')"
        )
        # Reversed uphill one-way RUN (+28m) + unknown difficulty + unnamed >120m
        conn.execute(
            "INSERT INTO nodes VALUES (9002, 37.6500, -119.0355, 2710.0, 'PISTE')"
        )
        conn.execute(
            "INSERT INTO nodes VALUES (9003, 37.6490, -119.0355, 2738.0, 'PISTE')"
        )
        conn.execute(
            ins_edge + "(9002, 9002, 9003, 'piste:9002', 'RUN', 'Run 9002', '', 'unknown', 25.0, 180.0, 28.0, 0.15, 0, 0, 0, X'')"
        )
        conn.execute(
            ins_edge + "(9003, 9003, 1, 'piste:9003', 'RUN', 'Return Link', '', 'green', 15.0, 120.0, -38.0, -0.31, 0, 0, 0, X'')"
        )
        # Named unreachable run start
        conn.execute(
            "INSERT INTO nodes VALUES (9004, 37.6390, -119.0350, 3100.0, 'PISTE')"
        )
        conn.execute(
            ins_edge + "(9004, 9004, 2, 'piste:9004', 'RUN', 'Unreachable Summit Entry', '', 'black', 12.0, 110.0, -42.0, -0.38, 0, 0, 0, X'')"
        )
        # Disconnected island with stranded named lift (lift:9900, base 9100 -> top 9102, >350m away)
        conn.execute("INSERT INTO nodes VALUES (9100, 37.6300, -119.0100, 2800.0, 'GROUND_STATION')")
        conn.execute("INSERT INTO nodes VALUES (9101, 37.6300, -119.0100, 2800.0, 'CABIN_STATION')")
        conn.execute("INSERT INTO nodes VALUES (9102, 37.6240, -119.0100, 2950.0, 'CABIN_STATION')")
        conn.execute("INSERT INTO nodes VALUES (9103, 37.6240, -119.0100, 2950.0, 'GROUND_STATION')")
        conn.execute(
            ins_edge + "(9100, 9100, 9101, 'lift:9900', 'LIFT_BOARD', 'Ghost Lift', '', 'lift', 1.0, 1.0, 0.0, 0.0, 0, 0, 0, X'')"
        )
        conn.execute(
            ins_edge + "(9101, 9101, 9102, 'lift:9900', 'LIFT_RIDE', 'Ghost Lift', '', 'lift', 140.0, 670.0, 150.0, 0.22, 0, 0, 0, X'')"
        )
        conn.execute(
            ins_edge + "(9102, 9102, 9103, 'lift:9900', 'LIFT_ALIGHT', 'Ghost Lift', '', 'lift', 5.0, 1.0, 0.0, 0.0, 0, 0, 0, X'')"
        )
        # Disconnected POI (anchored on island) & far off-mountain POI (>250m)
        conn.execute(
            "INSERT INTO pois VALUES (901, 'Island Hut', 'lodge', 37.6300, -119.0100, 9100)"
        )
        conn.execute(
            "INSERT INTO pois VALUES (902, 'Remote Parking', 'parking', 37.6560, -119.0350, 1)"
        )
        # Remove Alpine Base Chalet to verify MISSING_PRIMARY_LODGE warning
        conn.execute("DELETE FROM pois WHERE name='Alpine Base Chalet'")

    broken_sp = _repack_skipack_with_sqlite(
        clean_sp, tmp_path / "broken_lint.skipack", _inject_issues
    )
    report = lint_skipack(broken_sp)
    codes_by_sev = {(f.code, f.severity) for f in report.findings}
    assert ("MID_MOUNTAIN_DEAD_END", "ERROR") in codes_by_sev
    assert ("GRAPH_ISLAND", "ERROR") in codes_by_sev
    assert ("STRANDED_LIFT_TOP", "ERROR") in codes_by_sev
    assert ("STRANDED_LIFT_BASE", "ERROR") in codes_by_sev
    assert ("GONDOLA_NO_DOWNLOAD", "WARN") in codes_by_sev
    assert ("UPHILL_DOWNHILL_RUN", "WARN") in codes_by_sev
    assert ("UNKNOWN_DIFFICULTY", "WARN") in codes_by_sev
    assert ("UNREACHABLE_RUN_START", "WARN") in codes_by_sev
    assert ("INACCESSIBLE_POI", "WARN") in codes_by_sev
    assert ("POI_HIGH_WALK_DIST", "WARN") in codes_by_sev
    assert ("MISSING_PRIMARY_LODGE", "WARN") in codes_by_sev
    assert ("UNNAMED_MAJOR_ENTITY", "INFO") in codes_by_sev
    assert should_fail([report], "error") is True
    assert should_fail([report], "warn") is True
    assert should_fail([report], "none") is False

    # CLI checks: JSON format & fail-on behavior
    runner = CliRunner()
    res_json = runner.invoke(
        cli_main, ["lint", str(broken_sp), "--format", "json", "--fail-on", "none"]
    )
    assert res_json.exit_code == 0, res_json.output
    parsed_json = json.loads(res_json.output)
    assert parsed_json["summary"]["total_packs"] == 1
    assert parsed_json["summary"]["total_errors"] >= 4
    assert parsed_json["reports"][0]["resort_id"] == "mammoth"

    res_fail = runner.invoke(
        cli_main, ["lint", str(broken_sp), "--format", "text", "--fail-on", "error"]
    )
    assert res_fail.exit_code == 1
    assert "MID_MOUNTAIN_DEAD_END" in res_fail.output

    res_clean = runner.invoke(
        cli_main, ["lint", str(clean_sp), "--format", "text", "--fail-on", "warn"]
    )
    assert res_clean.exit_code == 0, res_clean.output
    assert "Alpine Base Chalet" in res_clean.output


def test_linter_across_built_packs(tmp_path: Path) -> None:
    from malamute_pack.linter import lint_skipack, should_fail

    # Always exercise the clean-checkout offline fallback (even when compiler/build/ exists locally)
    # so local pytest catches synthetic-elevation regressions before CI.
    packs: list[Path] = [
        build_pack_for_resort(
            "mammoth",
            FIXTURES / "mammoth.osm.xml.gz",
            tmp_path / "dem",
            tmp_path / "out",
            patch_file=PATCHES / "mammoth.yaml",
            fallback_ele_fn=_mammoth_ele,
        )
    ]
    build_dir = Path(__file__).resolve().parent.parent / "build"
    packs.extend(sorted(build_dir.glob("*.skipack")))

    for sp in packs:
        rep = lint_skipack(sp)
        assert rep.counts["ERROR"] == 0, f"{sp.name} had errors: {rep.findings}"
        assert rep.main_scc_ratio >= 0.50
        assert rep.primary_lodge is not None, f"{sp.name} missing primary lodge"
        assert should_fail([rep], "error") is False


def test_resolve_difficulty_na_vs_eu() -> None:
    from malamute_pack.graph_builder import resolve_difficulty

    assert resolve_difficulty("novice", "downhill", "NA") == "green"
    assert resolve_difficulty("easy", "downhill", "NA") == "green"
    assert resolve_difficulty("intermediate", "downhill", "NA") == "red"
    assert resolve_difficulty(None, "downhill", "NA") == "red"
    assert resolve_difficulty("advanced", "downhill", "NA") == "black"
    for raw in ("expert", "freeride", "extreme"):
        assert resolve_difficulty(raw, "downhill", "NA") == "double_black"
    assert resolve_difficulty("easy", "snow_park", "NA") == "snow_park"

    assert resolve_difficulty("novice", "downhill", "EU") == "green"
    assert resolve_difficulty("easy", "downhill", "EU") == "blue"
    assert resolve_difficulty("intermediate", "downhill", "EU") == "red"
    assert resolve_difficulty(None, "downhill", "EU") == "red"


def test_coalesced_run_lift_counts_and_hub_plaza_portals(tmp_path: Path) -> None:
    from malamute_pack.dem import ElevationSampler
    from malamute_pack.graph_builder import build_graph_sqlite, compute_coalesced_run_lift_counts

    # Two close same-name+diff runs (<=50m) + far same-name run (>50m) + unnamed Run 999
    # + two close lifts sharing name + HUB_PLAZA cluster + >=50m rolling catwalk check
    xml_path = tmp_path / "hub_plaza.osm.xml"
    xml_path.write_text(
        """<?xml version="1.0" encoding="UTF-8"?>
<osm version="0.6" generator="malamute-test">
  <!-- Lift A + Lift B + Day Lodge + footway within <=140m hub cluster -->
  <node id="1" lat="38.9420" lon="-119.8964"/>
  <node id="2" lat="38.9400" lon="-119.8964"/>
  <node id="3" lat="38.9421" lon="-119.8961"/>
  <node id="4" lat="38.9401" lon="-119.8961"/>
  <node id="5" lat="38.94205" lon="-119.89625"><tag k="amenity" v="restaurant"/><tag k="name" v="East Peak Lodge"/></node>
  <!-- Run segments: upper & lower "Blue Jay" within 25m (coalesced to 1), far "Blue Jay" >200m (separate), unnamed "Run 999" (excluded) -->
  <node id="10" lat="38.9400" lon="-119.8963"/>
  <node id="11" lat="38.9410" lon="-119.8963"/>
  <node id="12" lat="38.94115" lon="-119.8963"/>
  <node id="13" lat="38.9420" lon="-119.8963"/>
  <node id="14" lat="38.9380" lon="-119.8940"/>
  <node id="15" lat="38.9370" lon="-119.8940"/>
  <!-- Short <50m flat segment on steep way vs >=50m flat bench -->
  <node id="20" lat="38.9415" lon="-119.8950"/>
  <node id="21" lat="38.9413" lon="-119.8950"/>
  <node id="22" lat="38.9405" lon="-119.8950"/>
  <!-- Disconnected unnamed Lift 44 (excluded) -->
  <node id="30" lat="38.9420" lon="-119.8955"/>
  <node id="31" lat="38.9405" lon="-119.8955"/>
  <way id="101"><nd ref="1"/><nd ref="2"/><tag k="aerialway" v="chair_lift"/><tag k="name" v="Comet Express"/></way>
  <way id="102"><nd ref="3"/><nd ref="4"/><tag k="aerialway" v="chair_lift"/><tag k="name" v="Comet Express"/></way>
  <way id="103"><nd ref="30"/><nd ref="31"/><tag k="aerialway" v="chair_lift"/></way>
  <way id="201"><nd ref="11"/><nd ref="10"/><tag k="piste:type" v="downhill"/><tag k="piste:difficulty" v="easy"/><tag k="name" v="Blue Jay"/></way>
  <way id="202"><nd ref="13"/><nd ref="12"/><tag k="piste:type" v="downhill"/><tag k="piste:difficulty" v="easy"/><tag k="name" v="Blue Jay"/></way>
  <way id="203"><nd ref="14"/><nd ref="15"/><tag k="piste:type" v="downhill"/><tag k="piste:difficulty" v="easy"/><tag k="name" v="Blue Jay"/></way>
  <way id="204"><nd ref="20"/><nd ref="21"/><nd ref="22"/><tag k="piste:type" v="downhill"/><tag k="piste:difficulty" v="advanced"/></way>
  <way id="301"><nd ref="1"/><nd ref="3"/><tag k="highway" v="footway"/></way>
</osm>
""",
        encoding="utf-8",
    )

    def _ele(lat: float, _lon: float) -> float:
        if 38.9412 <= lat <= 38.9416:
            return 2600.0  # short ~22m flat lip between 20 and 21, followed by steep drop to 22
        return 2600.0 + (38.9420 - lat) * 50000.0

    osm_data = parse_osm_xml(xml_path)
    sampler = ElevationSampler(tmp_path / "dem", fallback_ele_fn=_ele)
    db_path = tmp_path / "hub.sqlite"
    build_graph_sqlite(osm_data, sampler, db_path, grading_system="NA")

    conn = sqlite3.connect(db_path)
    try:
        hubs = conn.execute("SELECT node_id FROM nodes WHERE node_kind='HUB_PLAZA'").fetchall()
        assert len(hubs) >= 1
        plaza_edges = conn.execute("SELECT edge_id FROM edges WHERE logical_entity_id LIKE 'plaza:%'").fetchall()
        assert len(plaza_edges) >= 2
        lodge_cat = conn.execute("SELECT category FROM pois WHERE name='East Peak Lodge'").fetchone()
        assert lodge_cat == ("lodge",)

        # Coalesced counts: upper+lower "Blue Jay" coalesce to 1, far "Blue Jay" is 2nd, unnamed Run 204 excluded -> 2 runs;
        # two close "Comet Express" lifts coalesce to 1, unnamed Lift 103 excluded -> 1 lift.
        runs, lifts = compute_coalesced_run_lift_counts(conn)
        assert runs == 2
        assert lifts == 1

        # NA easy -> green, advanced -> black
        diffs = {r[0]: r[1] for r in conn.execute("SELECT logical_entity_id, difficulty FROM edges WHERE edge_kind='RUN'").fetchall()}
        assert diffs["piste:201"] == "green"
        assert diffs["piste:204"] == "black"

        # Short ~22m flat segment on steep >=50m run 204 uses >=50m rolling window -> NOT falsely catwalk
        catwalks = [r[0] for r in conn.execute("SELECT is_catwalk FROM edges WHERE logical_entity_id='piste:204'").fetchall()]
        assert catwalks == [0, 0]
    finally:
        conn.close()


def test_anchor_poi_keeps_clustered_lodge_on_hub_plaza_and_160m_centroid_radius(tmp_path: Path) -> None:
    from malamute_pack.dem import ElevationSampler
    from malamute_pack.graph_builder import build_graph_sqlite

    # 1. Clustered lodge sits ~65m from HUB_PLAZA centroid (between Comet & Meteor stations),
    #    while a bare RUN node passes only ~15m from the lodge (d_best + 10m < d_hub).
    #    _anchor_poi_node must keep the lodge anchored to HUB_PLAZA (NOT detach onto bare RUN).
    # 2. A third lift station ("Dipper Express") sits ~145m from the initial centroid
    #    (between 140m and 160m centroid radius, <=240m pairwise, <=8m vertical) and must
    #    cluster into the same HUB_PLAZA.
    xml_path = tmp_path / "hub_anchor_160.osm.xml"
    xml_path.write_text(
        """<?xml version="1.0" encoding="UTF-8"?>
<osm version="0.6" generator="malamute-test">
  <!-- Clustered base stations at lat 38.94200, lon -119.89640 / -119.89620 -->
  <node id="1" lat="38.94200" lon="-119.89640"/>
  <node id="2" lat="38.94000" lon="-119.89640"/>
  <node id="3" lat="38.94200" lon="-119.89620"/>
  <node id="4" lat="38.94000" lon="-119.89620"/>
  <!-- Dipper Express ground station ~145.7m south of centroid (lat 38.94084) -->
  <node id="5" lat="38.94084" lon="-119.89630"/>
  <node id="6" lat="38.93870" lon="-119.89630"/>
  <!-- Lodge POI ~70m north of HUB_PLAZA centroid, while bare RUN node 11 is only ~13.3m away -->
  <node id="7" lat="38.94245" lon="-119.89630"><tag k="amenity" v="restaurant"/><tag k="name" v="Alpine Chalet"/></node>
  <node id="10" lat="38.94320" lon="-119.89630"/>
  <node id="11" lat="38.94257" lon="-119.89630"/>
  <node id="12" lat="38.94198" lon="-119.89630"/>
  <!-- Return run from Dipper top to Comet/Meteor/Dipper base so all share main_scc -->
  <node id="13" lat="38.93870" lon="-119.89620"/>
  <way id="101"><nd ref="1"/><nd ref="2"/><tag k="aerialway" v="chair_lift"/><tag k="name" v="Comet Express"/></way>
  <way id="102"><nd ref="3"/><nd ref="4"/><tag k="aerialway" v="chair_lift"/><tag k="name" v="Meteor Express"/></way>
  <way id="103"><nd ref="5"/><nd ref="6"/><tag k="aerialway" v="chair_lift"/><tag k="name" v="Dipper Express"/></way>
  <way id="201"><nd ref="10"/><nd ref="11"/><nd ref="12"/><tag k="piste:type" v="downhill"/><tag k="piste:difficulty" v="easy"/><tag k="name" v="Home Run"/></way>
  <way id="202"><nd ref="2"/><nd ref="1"/><tag k="piste:type" v="downhill"/><tag k="piste:difficulty" v="easy"/><tag k="name" v="Comet Return"/></way>
  <way id="203"><nd ref="4"/><nd ref="3"/><tag k="piste:type" v="downhill"/><tag k="piste:difficulty" v="easy"/><tag k="name" v="Meteor Return"/></way>
  <way id="204"><nd ref="6"/><nd ref="13"/><nd ref="5"/><tag k="piste:type" v="downhill"/><tag k="piste:difficulty" v="easy"/><tag k="name" v="Dipper Return"/></way>
</osm>
""",
        encoding="utf-8",
    )

    def _ele(lat: float, _lon: float) -> float:
        # Keep hub area (lat >= 38.94080) flat at 2600m (<= 8m vertical), lift tops higher at 2800m
        if lat >= 38.94250:
            return 2640.0
        if lat >= 38.94080:
            return 2600.0
        return 2800.0

    osm_data = parse_osm_xml(xml_path)
    sampler = ElevationSampler(tmp_path / "dem", fallback_ele_fn=_ele)
    db_path = tmp_path / "hub160.sqlite"
    build_graph_sqlite(osm_data, sampler, db_path, grading_system="NA")

    conn = sqlite3.connect(db_path)
    try:
        lodge_anchor = conn.execute(
            "SELECT anchor_node_id FROM pois WHERE name='Alpine Chalet'"
        ).fetchone()[0]
        # Lodge anchor connects directly via poi_walk:* to a HUB_PLAZA node, NOT a bare PISTE node
        neighbor_kinds = {
            r[0]
            for r in conn.execute(
                """
                SELECT n.node_kind
                FROM edges e
                JOIN nodes n ON e.to_node = n.node_id
                WHERE e.from_node = ? AND e.logical_entity_id LIKE 'poi_walk:%'
                """,
                (lodge_anchor,),
            ).fetchall()
        }
        assert neighbor_kinds == {"HUB_PLAZA"}, f"Expected Alpine Chalet on HUB_PLAZA, got {neighbor_kinds}"

        # Dipper Express ground station (145m away) clustered into the same HUB_PLAZA
        hub_id = conn.execute(
            "SELECT to_node FROM edges WHERE from_node = ? AND logical_entity_id LIKE 'poi_walk:%'",
            (lodge_anchor,),
        ).fetchone()[0]
        plaza_stations = {
            r[0]
            for r in conn.execute(
                """
                SELECT e2.name
                FROM edges e1
                JOIN edges e2 ON e1.to_node = e2.from_node
                WHERE e1.from_node = ? AND e1.logical_entity_id LIKE 'plaza:%'
                  AND e2.edge_kind = 'LIFT_BOARD'
                """,
                (hub_id,),
            ).fetchall()
        }
        assert {"Comet Express", "Meteor Express", "Dipper Express"}.issubset(plaza_stations), (
            f"Expected Dipper Express clustered into plaza with Comet & Meteor, got {plaza_stations}"
        )
    finally:
        conn.close()


def test_mogul_gladed_piste_name_and_option_a_wood_guard(tmp_path: Path) -> None:
    import rustworkx as rx
    from malamute_pack.dem import ElevationSampler
    from malamute_pack.graph_builder import build_graph_sqlite

    bbox = (-119.05, 37.62, -119.01, 37.65)
    xml_path = tmp_path / "glade_wood.osm.xml"
    xml_path.write_text(
        """<?xml version="1.0" encoding="UTF-8"?>
<osm version="0.6" generator="malamute-test">
  <!-- Lift + main groomed run (2 -> 1) -->
  <node id="1" lat="37.6450" lon="-119.0350"><tag k="aerialway" v="station"/><tag k="name" v="Base"/></node>
  <node id="2" lat="37.6300" lon="-119.0350"><tag k="aerialway" v="station"/><tag k="name" v="Summit"/></node>
  <way id="10"><nd ref="1"/><nd ref="2"/><tag k="aerialway" v="chair_lift"/><tag k="name" v="Chair 1"/></way>
  <way id="101"><nd ref="2"/><nd ref="1"/><tag k="piste:type" v="downhill"/><tag k="piste:difficulty" v="intermediate"/><tag k="piste:grooming" v="classic"/><tag k="name" v="Mainline"/></way>

  <!-- Two non-gladed groomed branches separated by 20m across a natural=wood polygon (must NOT snap!) -->
  <node id="10" lat="37.6380" lon="-119.0350"/>
  <node id="11" lat="37.6410" lon="-119.0348"/>
  <node id="12" lat="37.6380" lon="-119.0345"/>
  <node id="13" lat="37.6410" lon="-119.0343"/>
  <way id="102"><nd ref="2"/><nd ref="10"/><nd ref="11"/><tag k="piste:type" v="downhill"/><tag k="piste:difficulty" v="easy"/><tag k="name" v="Groomed West"/></way>
  <way id="103"><nd ref="12"/><nd ref="13"/><nd ref="1"/><tag k="piste:type" v="downhill"/><tag k="piste:difficulty" v="easy"/><tag k="name" v="Groomed East"/></way>

  <!-- Wood barrier polygon covering area between Groomed West & East AND between Mainline & Powder Glades -->
  <node id="20" lat="37.6370" lon="-119.03475"/>
  <node id="21" lat="37.6420" lon="-119.03475"/>
  <node id="22" lat="37.6420" lon="-119.03380"/>
  <node id="23" lat="37.6370" lon="-119.03380"/>
  <way id="500">
    <nd ref="20"/><nd ref="21"/><nd ref="22"/><nd ref="23"/><nd ref="20"/>
    <tag k="natural" v="wood"/>
  </way>

  <!-- piste:name-only mogul;gladed run starting ~65m east of Mainline midpoint, across wood (polyline snap!) -->
  <node id="30" lat="37.6382" lon="-119.03425"/>
  <node id="31" lat="37.6448" lon="-119.03425"/>
  <way id="104">
    <nd ref="30"/><nd ref="31"/>
    <tag k="piste:type" v="downhill"/>
    <tag k="piste:difficulty" v="advanced"/>
    <tag k="piste:grooming" v="mogul;gladed"/>
    <tag k="piste:name" v="Powder Glades"/>
  </way>

  <!-- Crossing run splitting Powder Glades (tests is_mogul / is_gladed propagation through splits_by_eid) -->
  <node id="32" lat="37.6420" lon="-119.0346"/>
  <node id="33" lat="37.6420" lon="-119.0340"/>
  <way id="105">
    <nd ref="32"/><nd ref="33"/>
    <tag k="piste:type" v="downhill"/>
    <tag k="piste:difficulty" v="advanced"/>
    <tag k="name" v="Cross Cut"/>
  </way>

  <!-- gladed=no overrides piste:grooming=gladed -->
  <node id="40" lat="37.6330" lon="-119.0340"/>
  <node id="41" lat="37.6340" lon="-119.0340"/>
  <way id="106">
    <nd ref="40"/><nd ref="41"/>
    <tag k="piste:type" v="downhill"/>
    <tag k="piste:difficulty" v="advanced"/>
    <tag k="piste:grooming" v="gladed"/>
    <tag k="gladed" v="no"/>
    <tag k="name" v="No Glade Override"/>
  </way>

  <!-- Orphaned gladed run starting 15m before crossing Mainline (tests 4c directed check) -->
  <node id="50" lat="37.6360" lon="-119.0352"/>
  <node id="51" lat="37.6361" lon="-119.0348"/>
  <node id="52" lat="37.6448" lon="-119.0351"/>
  <way id="107">
    <nd ref="50"/><nd ref="51"/><nd ref="52"/>
    <tag k="piste:type" v="downhill"/>
    <tag k="piste:difficulty" v="advanced"/>
    <tag k="gladed" v="yes"/>
    <tag k="name" v="Orphan Glades"/>
  </way>

  <!-- area=yes mogul bowl -->
  <node id="60" lat="37.6305" lon="-119.0360"/>
  <node id="61" lat="37.6305" lon="-119.0351"/>
  <node id="62" lat="37.6320" lon="-119.0351"/>
  <node id="63" lat="37.6320" lon="-119.0360"/>
  <way id="108">
    <nd ref="60"/><nd ref="61"/><nd ref="62"/><nd ref="63"/><nd ref="60"/>
    <tag k="piste:type" v="downhill"/>
    <tag k="piste:difficulty" v="advanced"/>
    <tag k="piste:grooming" v="mogul"/>
    <tag k="area" v="yes"/>
    <tag k="name" v="Mogul Bowl"/>
  </way>
</osm>
""",
        encoding="utf-8",
    )

    osm_data = parse_osm_xml(xml_path)
    sampler = ElevationSampler(tmp_path / "dem", fallback_ele_fn=_mammoth_ele)
    db_path = tmp_path / "glade.sqlite"
    build_graph_sqlite(osm_data, sampler, db_path, bbox=bbox)

    conn = sqlite3.connect(db_path)
    try:
        # 1. piste:name fallback & split propagation for is_mogul / is_gladed
        pg_edges = conn.execute(
            "SELECT name, is_mogul, is_gladed FROM edges WHERE logical_entity_id='piste:104'"
        ).fetchall()
        assert len(pg_edges) >= 2, "Powder Glades must split at Cross Cut intersection"
        assert all(r == ("Powder Glades", 1, 1) for r in pg_edges)

        # 2. gladed=no overrides piste:grooming=gladed
        ng_edges = conn.execute(
            "SELECT is_mogul, is_gladed FROM edges WHERE logical_entity_id='piste:106'"
        ).fetchall()
        assert ng_edges == [(0, 0)]

        # 3. Bowl & BOWL_EDGE flags
        bowl_row = conn.execute(
            "SELECT name, is_mogul, is_gladed FROM bowls WHERE logical_entity_id='piste:108'"
        ).fetchone()
        assert bowl_row == ("Mogul Bowl", 1, 0)
        bowl_edges = conn.execute(
            "SELECT is_mogul, is_gladed FROM edges WHERE logical_entity_id='piste:108' AND edge_kind='BOWL_EDGE'"
        ).fetchall()
        assert len(bowl_edges) > 0 and all(r == (1, 0) for r in bowl_edges)

        # 4. Option A wood guard blocks non-gladed snap:* between Groomed West (node 11) and Groomed East (node 13)
        non_gladed_wood_snaps = conn.execute(
            """
            SELECT e.logical_entity_id
            FROM edges e
            JOIN edges w ON (w.from_node = e.from_node OR w.to_node = e.from_node)
            JOIN edges ea ON (ea.from_node = e.to_node OR ea.to_node = e.to_node)
            WHERE e.logical_entity_id LIKE 'snap:%'
              AND e.edge_kind = 'WALK_CONNECTOR'
              AND ((w.name = 'Groomed West' AND ea.name = 'Groomed East')
                   OR (w.name = 'Groomed East' AND ea.name = 'Groomed West'))
            """
        ).fetchall()
        assert non_gladed_wood_snaps == []

        # 5. Powder Glades & Orphan Glades are both reachable from Mainline (main_scc) via RUN connectors
        nodes = {r[0] for r in conn.execute("SELECT node_id FROM nodes").fetchall()}
        all_edges = conn.execute("SELECT from_node, to_node FROM edges").fetchall()
        g = rx.PyDiGraph()
        n2i = {nid: g.add_node(nid) for nid in nodes}
        for u, v in all_edges:
            g.add_edge(n2i[u], n2i[v], None)
        main_scc = set(max(rx.strongly_connected_components(g), key=len))
        main_nids = {nid for nid, idx in n2i.items() if idx in main_scc}

        pg_from = conn.execute(
            "SELECT from_node FROM edges WHERE logical_entity_id='piste:104'"
        ).fetchall()
        assert any(r[0] in main_nids for r in pg_from)
        og_top = conn.execute(
            "SELECT e.from_node FROM edges e JOIN nodes n ON e.from_node=n.node_id WHERE e.logical_entity_id='piste:107' ORDER BY n.ele_m DESC LIMIT 1"
        ).fetchone()[0]
        assert og_top in main_nids
    finally:
        conn.close()


def test_linter_length_weighted_unreachable_and_canyon_cluster(tmp_path: Path) -> None:
    from malamute_pack.linter import lint_skipack, should_fail

    clean_sp = build_pack_for_resort(
        "mammoth",
        FIXTURES / "mammoth.osm.xml",
        tmp_path / "dem",
        tmp_path / "clean_out",
        patch_file=None,
        fallback_ele_fn=_mammoth_ele,
    )

    def _inject_apron_and_canyon(conn: sqlite3.Connection) -> None:
        # 10% exit apron reachable: 8001 (290m, unreachable) -> node 1 (in main_scc) -> node 8003 (25m, reachable from main_scc!)
        base_id = conn.execute(
            "SELECT from_node FROM edges WHERE edge_kind='LIFT_BOARD' ORDER BY from_node LIMIT 1"
        ).fetchone()[0]
        b_lat, b_lon, b_ele = conn.execute(
            "SELECT lat, lon, ele_m FROM nodes WHERE node_id=?", (base_id,)
        ).fetchone()
        conn.execute(
            "INSERT INTO nodes VALUES (8001, ?, ?, ?, 'PISTE')",
            (b_lat - 0.0025, b_lon + 0.0005, b_ele + 190.0),
        )
        conn.execute(
            "INSERT INTO nodes VALUES (8003, ?, ?, ?, 'PISTE')",
            (b_lat + 0.00022, b_lon + 0.0001, b_ele - 5.0),
        )
        conn.execute(
            "INSERT INTO edges VALUES (8001, 8001, ?, 'piste:8001', 'RUN', 'Exit Apron Chute', '', 'double_black', 20.0, 290.0, -190.0, -0.65, 0, 0, 0, X'', 0, 1)",
            (base_id,),
        )
        conn.execute(
            "INSERT INTO edges VALUES (8002, ?, 8003, 'piste:8001', 'RUN', 'Exit Apron Chute', '', 'double_black', 2.0, 25.0, -5.0, -0.20, 0, 0, 0, X'', 0, 1)",
            (base_id,),
        )
        # Add 5 more gladed unreachable chutes within 350m draining to base_id -> 6 gladed cluster ERROR!
        for k in range(5):
            nid = 8100 + k
            eid = 8100 + k
            conn.execute(
                "INSERT INTO nodes VALUES (?, ?, ?, ?, 'PISTE')",
                (nid, b_lat - 0.0024 + k * 0.00015, b_lon + 0.0007, b_ele + 185.0),
            )
            conn.execute(
                "INSERT INTO edges VALUES (?, ?, ?, ?, 'RUN', ?, '', 'double_black', 25.0, 300.0, -185.0, -0.61, 0, 0, 0, X'', 0, 1)",
                (eid, nid, base_id, f"piste:{eid}", f"Canyon Chute {k}"),
            )

    canyon_sp = _repack_skipack_with_sqlite(
        clean_sp, tmp_path / "canyon_cluster.skipack", _inject_apron_and_canyon
    )
    rep = lint_skipack(canyon_sp)
    apron_finding = next(
        f for f in rep.findings if f.code == "UNREACHABLE_RUN_START" and f.entity_id == "piste:8001"
    )
    assert apron_finding.metrics["gap_kind"] == "unreachable_run"
    assert apron_finding.metrics["reachable_fraction"] < 0.15
    assert any(
        f.code == "UNROUTABLE_CANYON_CLUSTER" and f.severity == "ERROR"
        for f in rep.findings
    )
    assert any(f.code == "MISSING_BOWL_COVERAGE" for f in rep.findings)
    assert should_fail([rep], "error") is True

    # Verify un-patched Heavenly (only when Heavenly's local z14 DEM tiles are cached) triggers UNROUTABLE_CANYON_CLUSTER ERROR
    from malamute_pack.dem import tiles_for_bbox
    from malamute_pack.resorts import get_resort

    dem_cache = Path(__file__).resolve().parent.parent / "cache" / "dem"
    heavenly_z14_tiles = tiles_for_bbox(get_resort("heavenly").bbox, 14)
    has_heavenly_dem = dem_cache.is_dir() and all(
        (dem_cache / str(z) / str(x) / f"{y}.png").is_file()
        for z, x, y in heavenly_z14_tiles
    )
    if has_heavenly_dem:
        unpatched_heavenly = build_pack_for_resort(
            "heavenly",
            FIXTURES / "heavenly.osm.xml.gz",
            dem_cache,
            tmp_path / "unpatched",
            patch_file=None,
        )
        # Strip synthetic glade connectors on Killebrew Canyon or verify Killebrew cluster without patch:
        def _drop_killebrew_gate(conn: sqlite3.Connection) -> None:
            conn.execute(
                """DELETE FROM edges WHERE logical_entity_id LIKE 'snap:%'
                   AND (from_node IN (SELECT from_node FROM edges WHERE name IN ('Outer Limits','The Fingers','Ramarah''s','Stateline','Pipeline','Meadows','Boundry Chutes'))
                        OR to_node IN (SELECT from_node FROM edges WHERE name IN ('Outer Limits','The Fingers','Ramarah''s','Stateline','Pipeline','Meadows','Boundry Chutes')))"""
            )
        broken_killebrew = _repack_skipack_with_sqlite(
            unpatched_heavenly, tmp_path / "broken_killebrew.skipack", _drop_killebrew_gate
        )
        krep = lint_skipack(broken_killebrew)
        assert any(
            f.code == "UNROUTABLE_CANYON_CLUSTER" and f.severity == "ERROR"
            for f in krep.findings
        )


def test_stage_4g_non_planar_exclusion_and_replaced_eids_wave_deferral(tmp_path: Path) -> None:
    from malamute_pack.dem import ElevationSampler
    from malamute_pack.graph_builder import build_graph_sqlite

    bbox = (-119.05, 37.62, -119.01, 37.65)
    xml_path = tmp_path / "stage4g.osm.xml"
    xml_path.write_text(
        """<?xml version="1.0" encoding="UTF-8"?>
<osm version="0.6" generator="malamute-test">
  <node id="1" lat="37.6450" lon="-119.0350"><tag k="aerialway" v="station"/><tag k="name" v="Base"/></node>
  <node id="2" lat="37.6300" lon="-119.0350"><tag k="aerialway" v="station"/><tag k="name" v="Summit"/></node>
  <way id="10"><nd ref="1"/><nd ref="2"/><tag k="aerialway" v="chair_lift"/><tag k="name" v="Chair 1"/></way>

  <!-- Primary reachable feeder run (2 -> 1) -->
  <node id="3" lat="37.6375" lon="-119.0350"/>
  <way id="101"><nd ref="2"/><nd ref="3"/><nd ref="1"/><tag k="piste:type" v="downhill"/><tag k="piste:difficulty" v="intermediate"/><tag k="name" v="Primary Feeder"/></way>

  <!-- Non-planar bridge way running close east of glade chutes (~25m away, must NOT be split!) -->
  <node id="4" lat="37.6345" lon="-119.0347"/>
  <node id="5" lat="37.6365" lon="-119.0347"/>
  <way id="102"><nd ref="2"/><nd ref="4"/><nd ref="5"/><nd ref="1"/><tag k="piste:type" v="downhill"/><tag k="piste:difficulty" v="easy"/><tag k="bridge" v="yes"/><tag k="name" v="Bridge Span"/></way>

  <!-- Farther secondary reachable feeder run (~140m east of chutes) -->
  <node id="6" lat="37.6340" lon="-119.0332"/>
  <way id="103"><nd ref="2"/><nd ref="6"/><nd ref="1"/><tag k="piste:type" v="downhill"/><tag k="piste:difficulty" v="intermediate"/><tag k="name" v="Far East Run"/></way>

  <!-- Two gladed chutes (~35m from Primary Feeder edge 2->3, ~140m from Far East Run).
       Chute A splits Primary Feeder in wave 0; Chute B must defer to wave 1 and snap to the
       newly split Primary Feeder segment (~35m), NOT take the ~140m Far East Run in wave 0. -->
  <node id="20" lat="37.6335" lon="-119.03465"/>
  <node id="21" lat="37.6370" lon="-119.03465"/>
  <way id="201"><nd ref="20"/><nd ref="21"/><tag k="piste:type" v="downhill"/><tag k="piste:difficulty" v="black"/><tag k="gladed" v="yes"/><tag k="name" v="Glade A"/></way>

  <node id="22" lat="37.6345" lon="-119.03460"/>
  <node id="23" lat="37.6372" lon="-119.03460"/>
  <way id="202"><nd ref="22"/><nd ref="23"/><tag k="piste:type" v="downhill"/><tag k="piste:difficulty" v="black"/><tag k="gladed" v="yes"/><tag k="name" v="Glade B"/></way>
</osm>
""",
        encoding="utf-8",
    )
    osm_data = parse_osm_xml(xml_path)
    sampler = ElevationSampler(tmp_path / "dem", fallback_ele_fn=_mammoth_ele)
    db_path = tmp_path / "stage4g.sqlite"
    build_graph_sqlite(osm_data, sampler, db_path, bbox=bbox)

    conn = sqlite3.connect(db_path)
    try:
        # 1. Bridge Span (piste:102) must NOT be split mid-span by stage 4g
        bridge_edges = conn.execute(
            "SELECT edge_id, from_node, to_node FROM edges WHERE logical_entity_id='piste:102'"
        ).fetchall()
        assert len(bridge_edges) == 3, f"Bridge Span should retain its 3 original segments without 4g splitting, got {bridge_edges}"
        # Specifically ensure Bridge Span's interior non-planar nodes (those not touched by lifts/portals) have zero snap:* edges
        interior_bridge = conn.execute(
            """SELECT DISTINCT n.node_id FROM nodes n
               JOIN edges e ON (e.from_node = n.node_id OR e.to_node = n.node_id)
               WHERE e.logical_entity_id = 'piste:102'
                 AND n.node_id NOT IN (SELECT from_node FROM edges WHERE logical_entity_id = 'lift:10')
                 AND n.node_id NOT IN (SELECT to_node FROM edges WHERE logical_entity_id = 'lift:10')
                 AND n.node_id IN (SELECT from_node FROM edges WHERE logical_entity_id LIKE 'snap:%'
                                   UNION SELECT to_node FROM edges WHERE logical_entity_id LIKE 'snap:%')"""
        ).fetchall()
        assert interior_bridge == [], f"Non-planar bridge interior nodes must never receive snap:* connectors: {interior_bridge}"

        # 2. Both Glade A & Glade B reach main_scc and their entry connectors stay short (< 80m from Primary Feeder, NOT ~140m from Far East Run)
        for glade_lid in ("piste:201", "piste:202"):
            top_nid = conn.execute(
                "SELECT e.from_node FROM edges e JOIN nodes n ON e.from_node=n.node_id WHERE e.logical_entity_id=? ORDER BY n.ele_m DESC LIMIT 1",
                (glade_lid,),
            ).fetchone()[0]
            in_snaps = conn.execute(
                "SELECT length_m FROM edges WHERE to_node=? AND logical_entity_id LIKE 'snap:%'",
                (top_nid,),
            ).fetchall()
            assert in_snaps, f"Expected incoming snap connector for {glade_lid}"
            assert all(r[0] < 80.0 for r in in_snaps), f"{glade_lid} snapped to worse far edge instead of deferring wave: {in_snaps}"
    finally:
        conn.close()


def test_synthetic_patch_validation_walk_speed_and_linter_unnamed(tmp_path: Path) -> None:
    from malamute_pack.dem import ElevationSampler
    from malamute_pack.graph_builder import build_graph_sqlite
    from malamute_pack.linter import _is_unnamed
    from malamute_pack.patches import PatchConfigError

    # 1. _is_unnamed matches ^Run \d+$ / ^Lift \d+$ only, never real trails named "Lift Line"
    assert _is_unnamed("") is True
    assert _is_unnamed("Run 12345") is True
    assert _is_unnamed("Lift 99") is True
    assert _is_unnamed("Lift Line") is False
    assert _is_unnamed("Run Out") is False

    # 2. Invalid synthetic patch edge_kind / difficulty / endpoint_coords rejected at load_patches
    bad_kind_yaml = tmp_path / "bad_kind.yaml"
    bad_kind_yaml.write_text(
        """patches:
  bad_kind:
    local_only: true
    osm_type: synthetic
    from_osm_node: 1
    to_osm_node: 2
    endpoint_coords:
      - [37.650, -119.035]
      - [37.649, -119.035]
    edge_kind: LIFT_RIDE
    difficulty: black
""",
        encoding="utf-8",
    )
    with pytest.raises(PatchConfigError):
        load_patches(bad_kind_yaml)

    bad_diff_yaml = tmp_path / "bad_diff.yaml"
    bad_diff_yaml.write_text(
        """patches:
  bad_diff:
    local_only: true
    osm_type: synthetic
    from_osm_node: 1
    to_osm_node: 2
    endpoint_coords:
      - [37.650, -119.035]
      - [37.649, -119.035]
    edge_kind: RUN
    difficulty: triple_black
""",
        encoding="utf-8",
    )
    with pytest.raises(PatchConfigError):
        load_patches(bad_diff_yaml)

    bad_ep_yaml = tmp_path / "bad_ep.yaml"
    bad_ep_yaml.write_text(
        """patches:
  bad_ep:
    local_only: true
    osm_type: synthetic
    from_osm_node: 1
    to_osm_node: 2
    endpoint_coords:
      - [37.650, -119.035]
    edge_kind: RUN
    difficulty: black
""",
        encoding="utf-8",
    )
    with pytest.raises(PatchConfigError):
        load_patches(bad_ep_yaml)

    # 3. Missing piste_osm_node_to_graph_node endpoint raises ValueError instead of silent continue;
    #    valid WALK_CONNECTOR synthetic patch computes duration at 1.2 m/s
    xml_path = tmp_path / "synth_walk.osm.xml"
    xml_path.write_text(
        """<?xml version="1.0" encoding="UTF-8"?>
<osm version="0.6" generator="malamute-test">
  <node id="1" lat="37.6450" lon="-119.0350"><tag k="aerialway" v="station"/><tag k="name" v="Base"/></node>
  <node id="2" lat="37.6400" lon="-119.0350"><tag k="aerialway" v="station"/><tag k="name" v="Mid"/></node>
  <node id="3" lat="37.6420" lon="-119.0350"/>
  <node id="4" lat="37.6420" lon="-119.0345"/>
  <node id="999" lat="37.6430" lon="-119.0340"/>
  <way id="10"><nd ref="1"/><nd ref="2"/><tag k="aerialway" v="chair_lift"/><tag k="name" v="Chair 1"/></way>
  <way id="101"><nd ref="2"/><nd ref="3"/><nd ref="1"/><tag k="piste:type" v="downhill"/><tag k="piste:difficulty" v="easy"/><tag k="name" v="Main"/></way>
  <way id="102"><nd ref="2"/><nd ref="4"/><nd ref="1"/><tag k="piste:type" v="downhill"/><tag k="piste:difficulty" v="easy"/><tag k="name" v="Side"/></way>
</osm>
""",
        encoding="utf-8",
    )
    osm_data = parse_osm_xml(xml_path)
    sampler = ElevationSampler(tmp_path / "dem", fallback_ele_fn=_mammoth_ele)

    missing_yaml = tmp_path / "missing_ep.yaml"
    missing_yaml.write_text(
        """patches:
  missing_ep:
    local_only: true
    osm_type: synthetic
    from_osm_node: 3
    to_osm_node: 999
    endpoint_coords:
      - [37.6420, -119.0350]
      - [37.6430, -119.0340]
    edge_kind: WALK_CONNECTOR
    difficulty: walk
""",
        encoding="utf-8",
    )
    missing_patches = load_patches(missing_yaml)
    validate_patches(missing_patches, osm_data)
    with pytest.raises(ValueError, match="piste_osm_node_to_graph_node"):
        build_graph_sqlite(osm_data, sampler, tmp_path / "missing.sqlite", patches=missing_patches)

    walk_yaml = tmp_path / "walk_patch.yaml"
    walk_yaml.write_text(
        """patches:
  walk_link:
    local_only: true
    osm_type: synthetic
    from_osm_node: 3
    to_osm_node: 4
    endpoint_coords:
      - [37.6420, -119.0350]
      - [37.6420, -119.0345]
    edge_kind: WALK_CONNECTOR
    difficulty: walk
    logical_entity_id: "snap:walk-test"
""",
        encoding="utf-8",
    )
    walk_patches = load_patches(walk_yaml)
    validate_patches(walk_patches, osm_data)
    walk_db = tmp_path / "walk.sqlite"
    build_graph_sqlite(osm_data, sampler, walk_db, patches=walk_patches)
    conn = sqlite3.connect(walk_db)
    try:
        row = conn.execute(
            "SELECT length_m, base_duration_s, edge_kind FROM edges WHERE logical_entity_id='snap:walk-test'"
        ).fetchone()
        assert row is not None
        length_m, dur_s, kind = row
        assert kind == "WALK_CONNECTOR"
        assert abs(dur_s - round(length_m / 1.2, 2)) <= 0.05
    finally:
        conn.close()


def test_unified_synthetic_connector_exclusion_in_counts_manifest_and_linter(tmp_path: Path) -> None:
    from malamute_pack.dem import ElevationSampler
    from malamute_pack.graph_builder import build_graph_sqlite, compute_coalesced_run_lift_counts
    from malamute_pack.linter import lint_graph_sqlite

    xml_path = tmp_path / "unified_predicates.osm.xml"
    xml_path.write_text(
        """<?xml version="1.0" encoding="UTF-8"?>
<osm version="0.6" generator="malamute-test">
  <node id="1" lat="37.6510" lon="-119.0350"><tag k="aerialway" v="station"/><tag k="name" v="Base"/></node>
  <node id="2" lat="37.6400" lon="-119.0350"><tag k="aerialway" v="station"/><tag k="name" v="Summit"/></node>
  <node id="3" lat="37.6455" lon="-119.0345"/>
  <node id="4" lat="37.6455" lon="-119.0340"/>
  <way id="101"><nd ref="1"/><nd ref="2"/><tag k="aerialway" v="chair_lift"/><tag k="name" v="Chair 1"/></way>
  <way id="201"><nd ref="2"/><nd ref="3"/><nd ref="1"/><tag k="piste:type" v="downhill"/><tag k="piste:difficulty" v="easy"/><tag k="name" v="Lift Line"/></way>
  <way id="202"><nd ref="2"/><nd ref="4"/><nd ref="1"/><tag k="piste:type" v="downhill"/><tag k="piste:difficulty" v="advanced"/><tag k="name" v="Connector"/></way>
</osm>
""",
        encoding="utf-8",
    )
    osm_data = parse_osm_xml(xml_path)
    sampler = ElevationSampler(tmp_path / "dem", fallback_ele_fn=_mammoth_ele)
    db_path = tmp_path / "unified.sqlite"
    res = build_graph_sqlite(osm_data, sampler, db_path)
    # "Chair 1" -> 1 lift, "Lift Line" -> 1 run, "Connector" (even with piste:202 ID) -> excluded!
    assert res["stats"]["runs"] == 1
    assert res["stats"]["lifts"] == 1

    conn = sqlite3.connect(db_path)
    try:
        conn.execute(
            """INSERT INTO edges (edge_id, from_node, to_node, logical_entity_id, edge_kind, name,
                                  piste_ref, difficulty, base_duration_s, length_m, ele_delta_m, avg_grade,
                                  is_catwalk, is_surface_lift, allow_download, geom_wkb)
               VALUES (9999, 2, 3, 'snap:custom-gate', 'RUN', 'Gate Spur', '', 'double_black',
                       30.0, 250.0, -50.0, -0.2, 0, 0, 0, X''),
                      (9998, 3, 1, 'snap:long-conn', 'RUN', 'Connector', '', 'black',
                       35.0, 300.0, -50.0, -0.17, 0, 0, 0, X'')"""
        )
        conn.commit()
        runs, lifts = compute_coalesced_run_lift_counts(conn)
        assert (runs, lifts) == (1, 1)
    finally:
        conn.close()

    rep = lint_graph_sqlite(db_path, manifest={"resort_id": "test", "name": "Test"})
    # Synthetic snap:* Connector must not trigger UNNAMED_MAJOR_ENTITY or UNREACHABLE_RUN_START
    assert not any(
        f.entity_id in ("snap:custom-gate", "snap:long-conn") for f in rep.findings
    )

    # Built .skipack internal manifest.json includes stats.runs and stats.lifts directly
    built_sp = build_pack_for_resort(
        "mammoth",
        FIXTURES / "mammoth.osm.xml.gz",
        tmp_path / "dem_m",
        tmp_path / "out_m",
        patch_file=PATCHES / "mammoth.yaml",
        fallback_ele_fn=_mammoth_ele,
    )
    with zipfile.ZipFile(built_sp, "r") as zf:
        inner_manifest = json.loads(zf.read("manifest.json").decode("utf-8"))
    assert inner_manifest["stats"]["runs"] > 0
    assert inner_manifest["stats"]["lifts"] > 0


def test_gladed_exit_connector_preserves_harder_difficulty_and_mogul(tmp_path: Path) -> None:
    from malamute_pack.dem import ElevationSampler
    from malamute_pack.graph_builder import _piste_speed_mps, build_graph_sqlite

    bbox = (-119.05, 37.62, -119.01, 37.65)
    xml_path = tmp_path / "glade_exit_diff.osm.xml"
    xml_path.write_text(
        """<?xml version="1.0" encoding="UTF-8"?>
<osm version="0.6" generator="malamute-test">
  <node id="1" lat="37.6450" lon="-119.0350"><tag k="aerialway" v="station"/><tag k="name" v="Base"/></node>
  <node id="2" lat="37.6300" lon="-119.0350"><tag k="aerialway" v="station"/><tag k="name" v="Summit"/></node>
  <node id="3" lat="37.6410" lon="-119.0350"/>
  <node id="5" lat="37.6400" lon="-119.03435"/>
  <way id="101"><nd ref="1"/><nd ref="2"/><tag k="aerialway" v="chair_lift"/><tag k="name" v="Chair 1"/></way>
  <way id="201"><nd ref="2"/><nd ref="3"/><nd ref="1"/><tag k="piste:type" v="downhill"/><tag k="piste:difficulty" v="intermediate"/><tag k="name" v="Blue Egress"/></way>
  <way id="202">
    <nd ref="2"/><nd ref="5"/>
    <tag k="piste:type" v="downhill"/>
    <tag k="piste:difficulty" v="expert"/>
    <tag k="piste:grooming" v="mogul;gladed"/>
    <tag k="name" v="Expert Glade"/>
  </way>
</osm>
""",
        encoding="utf-8",
    )
    osm_data = parse_osm_xml(xml_path)
    sampler = ElevationSampler(tmp_path / "dem", fallback_ele_fn=_mammoth_ele)
    db_path = tmp_path / "glade_exit.sqlite"
    build_graph_sqlite(osm_data, sampler, db_path, bbox=bbox)

    conn = sqlite3.connect(db_path)
    try:
        exits = conn.execute(
            """SELECT from_node, to_node, edge_kind, difficulty, is_mogul, is_gladed, is_catwalk, length_m, base_duration_s
               FROM edges
               WHERE logical_entity_id LIKE 'snap:%' AND edge_kind='RUN' AND is_gladed=1"""
        ).fetchall()
        assert len(exits) == 1, f"Expected 1 gladed RUN exit connector, got {exits}"
        _, _, ekind, diff, is_mog, is_glad, is_cw, length_m, dur_s = exits[0]
        assert ekind == "RUN"
        assert diff == "double_black"
        assert is_mog == 1
        assert is_glad == 1
        expected_spd = _piste_speed_mps("double_black", bool(is_cw))
        assert abs(dur_s - round(length_m / expected_spd, 2)) <= 0.05
    finally:
        conn.close()
