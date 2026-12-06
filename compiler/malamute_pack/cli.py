"""Click CLI for malamute-pack."""

from __future__ import annotations

import hashlib
import json
import sqlite3
import tempfile
import zipfile
from pathlib import Path

import click

from .dem import (
    ElevationSampler,
    build_terrain_dem_mbtiles,
    extract_contours_geojson,
    fetch_terrarium_tiles,
)
from .graph_builder import build_graph_sqlite
from .linter import format_lint_json, format_lint_text, lint_skipack, should_fail
from .osm import fetch_osm_xml, parse_osm_xml
from .patches import export_osc as do_export_osc
from .patches import load_patches, validate_patches
from .resorts import RESORTS, get_resort
from .styles import write_styles
from .tiles import build_vector_mbtiles
from .validator import validate_skipack


def build_pack_for_resort(
    resort_id: str,
    osm_xml: Path,
    dem_cache: Path,
    out_dir: Path,
    patch_file: Path | None = None,
    pmtiles_source: str | None = None,
    fallback_ele_fn=None,
) -> Path:
    cfg = get_resort(resort_id)
    osm_data = parse_osm_xml(osm_xml)
    patches = load_patches(patch_file) if patch_file and patch_file.exists() else []
    if patches:
        validate_patches(patches, osm_data)

    sampler = ElevationSampler(dem_cache, fallback_ele_fn=fallback_ele_fn)

    out_dir.mkdir(parents=True, exist_ok=True)
    out_skipack = out_dir / f"{cfg.resort_id}.skipack"

    with tempfile.TemporaryDirectory() as tmp:
        work = Path(tmp)
        graph_sqlite = work / "graph.sqlite"
        graph_res = build_graph_sqlite(osm_data, sampler, graph_sqlite, patches=patches, bbox=cfg.bbox)

        contours_gj = extract_contours_geojson(cfg.bbox, sampler)
        vector_mb = work / "vector.mbtiles"
        build_vector_mbtiles(
            cfg.bbox,
            graph_res["ski_features"],
            contours_gj,
            work / "tiles_tmp",
            vector_mb,
            pmtiles_source=pmtiles_source,
        )

        terrain_mb = work / "terrain_dem.mbtiles"
        build_terrain_dem_mbtiles(cfg.bbox, dem_cache, terrain_mb, fallback_ele_fn=fallback_ele_fn)

        day_style, night_style = write_styles(work, cfg.grading_system)

        h = hashlib.sha256()
        h.update(graph_sqlite.read_bytes())
        h.update(vector_mb.read_bytes())
        h.update(terrain_mb.read_bytes())
        h.update(day_style.read_bytes())
        h.update(night_style.read_bytes())
        pack_hash = h.hexdigest()[:12]

        manifest = {
            "resort_id": cfg.resort_id,
            "name": cfg.name,
            "pack_hash": pack_hash,
            "bbox": list(cfg.bbox),
            "grading_system": cfg.grading_system,
            "dem_tile_size": 256,
            "stats": graph_res["stats"],
        }
        manifest_path = work / "manifest.json"
        manifest_path.write_text(json.dumps(manifest, indent=2), encoding="utf-8")

        with zipfile.ZipFile(out_skipack, "w", compression=zipfile.ZIP_DEFLATED) as zf:
            for f in (manifest_path, graph_sqlite, vector_mb, terrain_mb, day_style, night_style):
                zf.write(f, arcname=f.name)

    return out_skipack


@click.group()
def main() -> None:
    """Malamute offline .skipack compiler CLI."""


@main.command()
@click.argument("resort_id")
@click.option("--cache-dir", type=click.Path(path_type=Path), default=Path("cache"))
@click.option("--force", is_flag=True, default=False, help="Re-fetch OSM XML even if cached.")
def fetch(resort_id: str, cache_dir: Path, force: bool) -> None:
    """Fetch raw OSM XML (with meta) and AWS Terrarium DEM z8..z14 tiles."""
    cfg = get_resort(resort_id)
    osm_out = cache_dir / "osm" / f"{cfg.resort_id}.osm.xml"
    dem_out = cache_dir / "dem"
    click.echo(f"Fetching OSM XML for {cfg.name}...")
    fetch_osm_xml(cfg.bbox, osm_out, force=force)
    click.echo(f"Fetching Terrarium DEM z8..z14 for {cfg.name}...")
    fetch_terrarium_tiles(cfg.bbox, [8, 9, 10, 11, 12, 13, 14], dem_out)
    click.echo("Fetch complete.")


@main.command()
@click.argument("resort_id")
@click.option("--osm-xml", type=click.Path(exists=True, path_type=Path), required=True)
@click.option("--dem-cache", type=click.Path(path_type=Path), default=Path("cache/dem"))
@click.option("--out-dir", type=click.Path(path_type=Path), default=Path("build"))
@click.option("--patches", type=click.Path(path_type=Path), default=None)
@click.option("--pmtiles-source", type=str, default=None)
def build(
    resort_id: str,
    osm_xml: Path,
    dem_cache: Path,
    out_dir: Path,
    patches: Path | None,
    pmtiles_source: str | None,
) -> None:
    """Compile a .skipack archive for RESORT_ID."""
    if patches is None:
        default_patch = Path(__file__).resolve().parent.parent / "patches" / f"{resort_id.lower()}.yaml"
        if default_patch.exists():
            patches = default_patch
    out = build_pack_for_resort(resort_id, osm_xml, dem_cache, out_dir, patches, pmtiles_source)
    click.echo(f"Built {out} ({out.stat().st_size} bytes)")


@main.command()
@click.argument("skipack_path", type=click.Path(exists=True, path_type=Path))
def validate(skipack_path: Path) -> None:
    """Validate a .skipack archive."""
    res = validate_skipack(skipack_path)
    click.echo(json.dumps(res, indent=2))


@main.command()
@click.argument("paths", nargs=-1, required=True, type=click.Path(exists=True, path_type=Path))
@click.option(
    "--format",
    "fmt",
    type=click.Choice(["text", "json"], case_sensitive=False),
    default="text",
    show_default=True,
    help="Output report format.",
)
@click.option(
    "--fail-on",
    type=click.Choice(["none", "error", "warn"], case_sensitive=False),
    default="error",
    show_default=True,
    help="Exit non-zero when findings reach this severity.",
)
def lint(paths: tuple[Path, ...], fmt: str, fail_on: str) -> None:
    """Lint compiled .skipack archives for graph topology and metadata issues."""
    targets: list[Path] = []
    for p in paths:
        if p.is_dir():
            targets.extend(sorted(p.glob("*.skipack")))
        else:
            targets.append(p)
    if not targets:
        raise click.ClickException("No .skipack files matched the given paths.")

    reports = [lint_skipack(p) for p in targets]
    if fmt.lower() == "json":
        click.echo(format_lint_json(reports))
    else:
        click.echo(format_lint_text(reports))

    if should_fail(reports, fail_on):
        raise SystemExit(1)


@main.command("export-osc")
@click.argument("osm_xml", type=click.Path(exists=True, path_type=Path))
@click.argument("patch_yaml", type=click.Path(exists=True, path_type=Path))
@click.argument("out_osc", type=click.Path(path_type=Path))
def export_osc_cmd(osm_xml: Path, patch_yaml: Path, out_osc: Path) -> None:
    """Export osm_safe=true curation patches to full-element .osc."""
    out = do_export_osc(osm_xml, patch_yaml, out_osc)
    click.echo(f"Exported {out}")


@main.command()
@click.option("--build-dir", type=click.Path(exists=True, path_type=Path), default=Path("build"))
@click.option("--out", type=click.Path(path_type=Path), default=Path("build/manifest.json"))
def manifest(build_dir: Path, out: Path) -> None:
    """Generate GitHub Releases index manifest.json from built .skipack files."""
    packs = []
    for rid in sorted(RESORTS):
        sp = build_dir / f"{rid}.skipack"
        if not sp.exists():
            continue
        with tempfile.TemporaryDirectory() as tmp:
            with zipfile.ZipFile(sp, "r") as zf:
                m = json.loads(zf.read("manifest.json").decode("utf-8"))
                graph_path = Path(zf.extract("graph.sqlite", path=tmp))
            conn = sqlite3.connect(graph_path)
            try:
                runs, lifts = conn.execute(
                    """SELECT
                      COUNT(DISTINCT CASE WHEN edge_kind IN ('RUN', 'BOWL_EDGE') AND logical_entity_id NOT LIKE 'snap:%' THEN logical_entity_id END),
                      COUNT(DISTINCT CASE WHEN edge_kind IN ('LIFT_RIDE', 'LIFT_BOARD') AND logical_entity_id LIKE 'lift:%' THEN logical_entity_id END)
                    FROM edges"""
                ).fetchone()
            finally:
                conn.close()
        stats = m.setdefault("stats", {})
        stats["runs"] = int(runs or 0)
        stats["lifts"] = int(lifts or 0)
        m["file"] = sp.name
        m["size_bytes"] = sp.stat().st_size
        m["sha256"] = hashlib.sha256(sp.read_bytes()).hexdigest()
        packs.append(m)
    out.write_text(json.dumps({"packs": packs}, indent=2), encoding="utf-8")
    click.echo(f"Wrote {out} ({len(packs)} packs)")
