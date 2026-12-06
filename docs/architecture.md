# Architecture & Pack Compiler

Technical overview of Malamute's offline `.skipack` compiler (`compiler/`), immutable binary/SQLite archive contract, curation patch workflow, and Android Kotlin application architecture (`android/`).

---

## System Topology

Malamute splits geospatial preprocessing from on-mountain mobile routing so the Android client performs zero online graph builds or raw OSM parsing at runtime:

```
Offline Build Time (compiler/)                    Android Runtime (android/)
───────────────────────────────                    ───────────────────────────────────────
Raw OSM XML (with meta)                            PackRepository / PackExtractor
  + AWS Terrarium DEM (z8..z14)                      ├─ GitHub Releases manifest.json (HTTPS)
  + Per-Resort YAML Curation Patches                 └─ SHA-256 verify + atomic unpack
        │                                                  │
        ▼                                                  ▼
malamute-pack (Python 3.12+)                       filesDir/packs/<resort_id>/<pack_hash>/
  ├─ graph_builder.py -> graph.sqlite                ├─ SkiGraphStore (immutable SkiGraph)
  ├─ dem.py           -> terrain_dem.mbtiles         │     └─ + GraphOverlay (avoid / hold / closed)
  ├─ tiles.py         -> vector.mbtiles              ├─ SkiRouter (A* + VirtualEdgeSplitter)
  └─ styles.py        -> style_{daylight,flatlight}  ├─ SkiMapView (MapLibre Native 13.8.0)
        │                                            └─ SkiNavigationSession (Ferrostar 0.60.0)
        ▼                                                  ├─ SkiCueScheduler + AndroidCueSpeaker
<resort_id>.skipack (<= 12 MiB ZIP)                        ├─ BtMediaButtonController (optional)
  + manifest.json                                          └─ MalamuteNavService + GarminNotificationManager
```

---

## Repository Layout

```
malamute/
├── README.md                            # User-facing overview, visual tour, install, quick start
├── DESIGN.md                            # Dolomiti Alpenglow design tokens & UI contracts
├── PRODUCT.md                           # Product specification, accessibility & non-goals
├── LICENSE                              # MIT license
├── docs/
│   ├── PLAN.md                          # M1–M5 engineering & verification plan
│   ├── rider-guide.md                   # End-user rider handbook (packs, controls, Garmin setup)
│   ├── architecture.md                  # This document
│   ├── development.md                   # Prerequisites, tests, signing, screenshots & CI
│   └── screenshots/                     # 6 verified Pixel_10 showcase PNGs
├── compiler/                            # Python uv-managed .skipack compiler & curation suite
│   ├── pyproject.toml                   # Python 3.12/3.13, shapely, pygeoops, rustworkx, contourpy
│   ├── malamute_pack/
│   │   ├── cli.py                       # Click CLI: fetch, build, validate, export-osc, manifest
│   │   ├── resorts.py                   # Resort registry (mammoth, palisades, whistler)
│   │   ├── osm.py                       # Overpass API XML (out meta) fetcher & parser
│   │   ├── patches.py                   # Dual-anchored YAML patch validator & .osc exporter
│   │   ├── graph_builder.py             # Station gadget, bridge isolation, CDT bowls, SCC snapping
│   │   ├── dem.py                       # Terrarium DEM tile packager & z14 contourpy extractor
│   │   ├── tiles.py                     # tippecanoe / tile-join / pmtiles vector MBTiles builder
│   │   ├── styles.py                    # Offline Daylight & Storm/Night MapLibre v8 style builder
│   │   └── validator.py                 # Automated archive, style, MBTiles & reachability gate
│   ├── fixtures/                        # Pinned raw OSM XML (.osm.xml.gz) for deterministic tests
│   ├── patches/                         # Per-resort curation patches (<resort_id>.yaml)
│   └── tests/                           # pytest 3-resort topology & .osc round-trip suite
├── android/                             # Native Kotlin + Jetpack Compose Android app
│   ├── gradle/libs.versions.toml        # AGP 8.9.2, Kotlin 2.3.21, Ferrostar 0.60.0, MapLibre 13.8.0
│   └── app/
│       ├── build.gradle.kts             # compileSdk 36, minSdk 28, JVM 21, release signing config
│       └── src/
│           ├── main/AndroidManifest.xml # Permissions, TTS <queries>, MalamuteNavService
│           ├── main/java/com/malamute/ski/
│           │   ├── MainActivity.kt      # Root Compose shell, SAF/GPX pickers, lock-screen wiring
│           │   ├── graph/               # SkiGraph, SkiGraphStore, GraphOverlay, WkbReader
│           │   ├── routing/             # SkiRouter, VirtualEdgeSplitter, RouteStepBuilder, Search
│           │   ├── map/                 # SkiMapView (2D MapLibre, world basemap, aerial raster)
│           │   ├── nav/                 # Ferrostar session, TTS, BT media, Garmin watch, GPX sim
│           │   ├── pack/                # PackExtractor, PackRepository, PackModels
│           │   ├── settings/            # MalamuteSettings & SharedPreferences store
│           │   └── ui/                  # Dolomiti Alpenglow theme & Compose screens/sheets
│           ├── test/                    # JVM unit tests (xerial sqlite-jdbc, Robolectric)
│           └── androidTest/             # Instrumentation map, replay, UI & screenshot tests
└── scripts/
    ├── install-debug.sh                 # Same-key local APK builder/installer (1Password optional)
    └── capture-screenshots.sh           # Pixel_10 screenshot generator & offline --check CI gate
```

---

## `.skipack` Archive & SQLite Graph Contract

Every `<resort_id>.skipack` is a `ZIP_DEFLATED` archive capped at `12 MiB` globally (`8 MiB` for Mammoth and Palisades; `12 MiB` for Whistler). On Android, `PackExtractor` validates entry count (`<= 32`), zip-slip path safety, uncompressed size (`<= 64 MiB`), and SHA-256 content hash, then extracts atomically into an immutable directory:

```
filesDir/packs/<resort_id>/<pack_hash>/
```

Using a hash-scoped immutable directory prevents SQLite handle corruption during pack upgrades.

### Required Payload Files (6 Entries)

| File | Role & Contract |
|---|---|
| `manifest.json` | `resort_id`, `name`, `pack_hash` (`SHA-256[:12]` over the 5 payload files below in canonical order), `bbox` `[minLon, minLat, maxLon, maxLat]`, `grading_system` (`NA` \| `EU`), `dem_tile_size` (`256`), and `stats` (`nodes`, `edges`, `bowls`, `pois`). |
| `graph.sqlite` | Routing database containing `nodes`, `edges`, `bowls`, and `pois`. |
| `vector.mbtiles` | `z8..z14` ski runs, lifts, bowls, POIs, trees, landcover, cliffs, `z12..z14` 10 m / 50 m contours, plus optional `pmtiles extract` basemap features sharing `logical_entity_id` with `graph.sqlite`. |
| `terrain_dem.mbtiles` | `z8..z13` AWS Terrarium PNG tiles (`tileSize = 256`, TMS `tile_row`) providing seamless offline GPU hillshade across overview and active zoom levels. |
| `style_daylight.json` | Offline Alpine Daylight MapLibre v8 style (34 ordered layers, `mbtiles:///` placeholder sources, `asset://glyphs/{fontstack}/{range}.pbf`, zero `http(s)://` URLs). |
| `style_flatlight.json` | Offline Storm / Flat-Light (`NIGHT`) MapLibre v8 style sharing the exact 34-layer order and offline constraints. |

*(Online `AERIAL` styles—`style_aerial.json` for `NA` and `style_aerial_eu.json` for `EU`—live in Android app assets so the 6-file `.skipack` manifest schema stays invariant.)*

### `graph.sqlite` Schema & Topology Guarantees

- **`nodes(node_id, lat, lon, ele_m, node_kind)`**: `node_kind` is one of `PISTE`, `BOWL_PORTAL`, `BOWL_INTERIOR`, `GROUND_STATION`, `CABIN_STATION`, or `POI`.
- **`edges(edge_id, from_node, to_node, logical_entity_id, edge_kind, name, piste_ref, difficulty, base_duration_s, length_m, ele_delta_m, avg_grade, is_catwalk, is_surface_lift, allow_download, geom_wkb)`**: `edge_kind` is one of `RUN`, `BOWL_EDGE`, `LIFT_BOARD`, `LIFT_RIDE`, `LIFT_ALIGHT`, `LIFT_STAY_ON`, or `WALK_CONNECTOR`.
  - **Station gadget:** Multi-leg lifts split only at terminals and `aerialway=station` nodes (never at `aerialway=pylon`). `GROUND_STATION` ↔ `CABIN_STATION` edges (`LIFT_BOARD` / `LIFT_ALIGHT`) separate boarding queue costs from `LIFT_RIDE` ride durations; `LIFT_STAY_ON` links allow riding straight through mid-stations (`15 s`, zero queue wait). Downhill `LIFT_RIDE` edges (`allow_download = 1`) emit only when OSM `oneway=no` or a patch sets `allow_download: true`.
  - **Non-planar crossings:** 2D piste intersections split only when `effective_layer(a) == effective_layer(b)` and neither edge is a `bridge=yes` / `tunnel=yes`.
  - **Bowls & cliffs:** `area=yes` ski bowls triangulate via Constrained Delaunay Triangulation (`shapely`), subtracting 5 m-buffered `natural=cliff` barriers.
  - **Snapping & strong connectivity:** Ingests `highway=footway`, snaps lift plazas within ~150 m and endpoints within ~35 m, bridges disconnected components, and anchors tiered `pois` (`1` peaks/lodges, `2` dining/parking/info, `3` generic) to the main strongly connected component (`main_scc`).
- **`bowls(bowl_id, logical_entity_id, name, difficulty, poly_wkb)`**: Polygon containment surfaces for off-line bowl pin drops.
- **`pois(poi_id, name, category, lat, lon, anchor_node_id)`**: Searchable mountain landmarks linked to `main_scc`.

---

## `.skipack` Pack Compiler CLI (`malamute-pack`)

The Python package in `compiler/` (Python `3.12`/`3.13`, `uv`-managed) provides the `malamute-pack` CLI:

### Subcommands

```bash
# 1. Fetch Overpass raw XML (out meta) + AWS Terrarium DEM tiles (z8..z14)
uv run malamute-pack fetch <resort_id> [--cache-dir cache] [--force]

# 2. Build <out-dir>/<resort_id>.skipack from OSM XML, DEM cache, and optional YAML patches
uv run malamute-pack build <resort_id> \
  --osm-xml cache/osm/<resort_id>.osm.xml \
  --dem-cache cache/dem \
  --out-dir build \
  [--patches patches/<resort_id>.yaml] \
  [--pmtiles-source <url-or-path>]

# 3. Run automated archive, style, MBTiles, cliff, SCC, and reachability validation
uv run malamute-pack validate build/<resort_id>.skipack

# 4. Export osm_safe: true curation patches to JOSM / osmChange .osc v0.6 (blocks local_only: true)
uv run malamute-pack export-osc cache/osm/<resort_id>.osm.xml patches/<resort_id>.yaml out.osc

# 5. Generate static manifest.json release catalog from compiled .skipack archives
uv run malamute-pack manifest --build-dir build --out build/manifest.json
```

### Building All Supported Resort Packs from Fixtures

Several Android unit and instrumentation tests read `.skipack` files from `compiler/build/`. To build and validate all 3 pinned resorts locally from `compiler/`:

```bash
cd compiler
uv sync --extra dev --frozen

python3 -c '
import gzip
from pathlib import Path
Path("cache/osm").mkdir(parents=True, exist_ok=True)
for rid in ("mammoth", "palisades", "whistler"):
    gz = Path(f"fixtures/{rid}.osm.xml.gz").read_bytes()
    Path(f"cache/osm/{rid}.osm.xml").write_bytes(gzip.decompress(gz))
'

for rid in mammoth palisades whistler; do
  uv run malamute-pack fetch "$rid" --cache-dir cache
  uv run malamute-pack build "$rid" --osm-xml "cache/osm/${rid}.osm.xml" --dem-cache cache/dem --out-dir build --patches "patches/${rid}.yaml"
  uv run malamute-pack validate "build/${rid}.skipack"
done

uv run malamute-pack manifest --build-dir build --out build/manifest.json
```

### Supported Resort Registry & Adding New Resorts

Built-in resorts live in `compiler/malamute_pack/resorts.py` (`RESORTS`):

| ID | Resort Name | BBox `(min_lon, min_lat, max_lon, max_lat)` | Grading | Size Cap | Built Stats (`manifest.json`) |
|---|---|---|---|---|---|
| `mammoth` | Mammoth Mountain | `(-119.070, 37.610, -118.990, 37.665)` | `NA` | `8 MiB` | `3,100` nodes · `6,724` edges · `0` bowls · `80` POIs (`2,862,130 B`) |
| `palisades` | Palisades Tahoe | `(-120.295, 39.155, -120.215, 39.210)` | `NA` | `8 MiB` | `4,279` nodes · `14,492` edges · `13` bowls · `94` POIs (`3,553,687 B`) |
| `whistler` | Whistler Blackcomb | `(-123.005, 50.045, -122.875, 50.130)` | `NA` | `12 MiB` | `21,211` nodes · `61,148` edges · `71` bowls · `276` POIs (`5,477,216 B`) |

To add a new resort:

1. Add a `ResortConfig` entry in `compiler/malamute_pack/resorts.py` (`resort_id`, `name`, `bbox`, `grading_system`, `max_pack_bytes`).
2. Run `malamute-pack fetch`, `build`, and `validate`.
3. If upstream OSM needs trail refs or bidirectional lift overrides (`oneway: "no"`), author a patch YAML in `compiler/patches/<resort_id>.yaml`.

### Curation Patches (`compiler/patches/*.yaml`)

Each patch entry enforces mutually exclusive `osm_safe: true` or `local_only: true` flags, `osm_type`/`osm_id`, `expected_version` / `expected_tags`, and geometric anchors (`endpoint_coords` / `bbox` within `50.0 m`). Upstream splits or stale geometry fail fast with `PatchWaySplitError` or `StalePatchError` instead of silently mispatching. `export-osc` exports only `osm_safe: true` changes into full-element `.osc` XML and hard-blocks `local_only: true`.

---

## Android Package Architecture (`com.malamute.ski`)

Pinned core libraries in `android/gradle/libs.versions.toml` and `android/app/build.gradle.kts`:
- **Kotlin** `2.3.21` · **AGP** `8.9.2` · **Compose BOM** `2025.05.00` · **SDK** `minSdk 28` / `compileSdk 36` / `targetSdk 36`
- **Ferrostar** `0.60.0` (`ferrostar-core`, `ferrostar-ui-compose`, `ferrostar-ui-formatters`)
- **MapLibre** `maplibre-compose-android:0.13.1` with forced `org.maplibre.gl:android-sdk-opengl:13.8.0`

| Package | Responsibility & Key Types |
|---|---|
| `graph/` | Loads immutable `SkiGraph` from `graph.sqlite` (`androidx.sqlite:sqlite-bundled` on Android, `xerial:sqlite-jdbc` in JVM tests) via `SkiGraphStore` + `WkbReader`. `GraphOverlay` maintains immutable runtime separation across personal `avoidedEntityIds`, temporary live holds, official live closures, and queue wait overrides. |
| `routing/` | `VirtualEdgeSplitter` snaps GPS/pin origins and destinations exclusively onto surface edges (`RUN`, `WALK_CONNECTOR`, `BOWL_EDGE`) and `area=yes` bowl polygons. `SkiRouter` runs admissible A* passes for `FASTEST`, `EASIER`, and `FEWEST_LIFTS` (*No Flats*). `RouteStepBuilder` coalesces curve bends, excludes synthetic connectors from competing-fork checks, surfaces diverging branches (`DivergingBranch`), and powers `DestinationSearch` (including pasted GPS coordinate parsing). |
| `map/` | `SkiMapView` wraps MapLibre Native `13.8.0` (`pitch = 0.0` locked) across `FOLLOW_COURSE_UP`, `FOLLOW_NORTH_UP`, `FOLLOW_BASE_DOWN`, and `FREE_PAN` camera modes plus `DAYLIGHT`, `AERIAL`, and `FLAT_LIGHT` lighting modes. Injects runtime out-of-resort OpenFreeMap vector + AWS Terrarium DEM layers (masked over active resort `bbox`) and runtime Esri `aerial-imagery` raster underlays strictly beneath offline ski vector layers, alongside hit-testing via `logical_entity_id`. |
| `nav/` | `SkiNavigationSession` integrates `FerrostarCore` (configured with `OfflineOnlyHttpClientProvider` and `spokenInstructionObserver = null`) via `SkiRouteAdapter` (`CustomRouteProvider`), `SkiLocationProvider` (raw speed tee + `[0, 360)` bearing normalization), `HardwareLocationDataSource` (`ResortBoundedLocationSource`), `SkiRouteDeviationDetector`, and `SkiRouteDeviationHandler` (`DoNothing` on lifts; `Cabin(i+1)` mid-lift rerouting). Host-owned `SkiCueScheduler` + `AndroidCueSpeaker` drive `TextToSpeech` (`USAGE_ASSISTANCE_NAVIGATION_GUIDANCE`, `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`, `180 ms` BT wake silence, `10 s` watchdog, PCM mute earcons). `MalamuteNavService` + `GarminNotificationManager` + `GarminAlertFormatter` enforce the 2-channel notification split (`malamute_nav_status` static FGS vs. `malamute_watch_turns` `<= 26` / `<= 55` char discrete alerts). `BtMediaButtonController` registers an optional `MediaSession` only when enabled. `SkiRouteSimulator` and `GpxReplayLocationProvider` drive `STEP_PREVIEW` and `HIGH_FIDELITY_SIM` / `.gpx` replay. |
| `pack/` | `PackRepository` syncs GitHub Releases `manifest.json` (with `prerelease` fallback, HTTPS redirect downgrade protection, and `32 MB` size limit) and verifies SHA-256 checksums before delegating to `PackExtractor` for safe zip extraction and `mbtiles:///` style templating. |
| `settings/` | `MalamutePreferencesStore` persists `MalamuteSettings` (watch alerts/format, lock-screen nav, BT capture, manifest URL, lighting mode, preview mode, sim speed, world basemap toggle) and `RiderProfile` in `SharedPreferences`. |
| `ui/` | Implements the *Dolomiti Alpenglow* palette (`theme/`), keeping map/nav screens in manual `DAY`/`AERIAL`/`NIGHT` while utility screens follow `isSystemInDarkTheme()`. Houses `NavigationScreen`, `RoutePreviewSheet`, `SettingsAndWatchScreen`, `PackManagerSheet`, `RiderProfileSheet`, `SearchOverlay`, `AvoidedItemsSheet`, `AvoidUndoSnackbar`, `DifficultyBadge`, `SkiManeuverArrow`, `RouteTimelineStepList`, `MapControlRailButton`, and `UnitFormatter`. |
