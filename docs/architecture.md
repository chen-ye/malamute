# Architecture & Pack Compiler

Technical overview of Malamute's offline `.skipack` compiler (`compiler/`), immutable binary/SQLite archive contract, curation patch workflow, and Android Kotlin application architecture (`android/`).

---

## System Topology

Malamute splits geospatial preprocessing from on-mountain mobile routing so the Android client performs zero online graph builds or raw OSM parsing at runtime:

```
Offline Build Time (compiler/)                    Android Runtime (android/)
───────────────────────────────                    ───────────────────────────────────────
Raw OSM XML (with meta)                            PackRepository / PackExtractor
  + AWS Terrarium DEM (z8..z14)                      ├─ packs/prerelease manifest.json (HTTPS)
  + Per-Resort YAML Curation Patches                 └─ SHA-256 verify + atomic unpack
        │                                                  │
        ▼                                                  ▼
malamute-pack (Python 3.12+)                       filesDir/packs/<resort_id>/<pack_hash>/
  ├─ graph_builder.py -> graph.sqlite                ├─ SkiGraphStore (immutable SkiGraph)
  ├─ dem.py           -> terrain_dem.mbtiles         │     └─ + GraphOverlay (avoid / hold / closed)
  ├─ tiles.py         -> vector.mbtiles              ├─ SkiRouter (A* + VirtualEdgeSplitter)
  ├─ styles.py        -> style_{daylight,flatlight}  ├─ SkiMapView (MapLibre Native 13.8.0)
  └─ linter.py        -> topology & chalet lint      └─ SkiNavigationSession (Ferrostar 0.60.0)
        │                                                  ├─ SkiCueScheduler + AndroidCueSpeaker
        ▼                                                  ├─ BtMediaButtonController (optional)
<resort_id>.skipack (<= 12 MiB ZIP)                        └─ MalamuteNavService + GarminNotificationManager
  + manifest.json (15 NA resorts via packs.yml)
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
│   ├── rider-guide.md                   # End-user rider handbook (packs, controls, smartwatch setup)
│   ├── architecture.md                  # This document
│   ├── development.md                   # Prerequisites, tests, signing, screenshots & CI
│   └── screenshots/                     # 6 verified Pixel_10 showcase PNGs
├── compiler/                            # Python uv-managed .skipack compiler & curation suite
│   ├── pyproject.toml                   # Python 3.12/3.13, shapely, pygeoops, rustworkx, contourpy
│   ├── malamute_pack/
│   │   ├── cli.py                       # Click CLI: fetch, build, validate, lint, export-osc, manifest
│   │   ├── resorts.py                   # 15-resort registry (Tahoe, Mammoth, Cascades, Oregon, Whistler)
│   │   ├── osm.py                       # Overpass API XML (out meta) fetcher & parser
│   │   ├── patches.py                   # Dual-anchored YAML patch validator & .osc exporter
│   │   ├── graph_builder.py             # Station gadget, bridge isolation, CDT bowls, SCC snapping
│   │   ├── dem.py                       # Terrarium DEM tile packager & z14 contourpy extractor
│   │   ├── tiles.py                     # tippecanoe / tile-join / pmtiles vector MBTiles builder
│   │   ├── styles.py                    # Offline Daylight & Storm/Night MapLibre v8 style builder
│   │   ├── validator.py                 # Automated archive, style, MBTiles & reachability gate
│   │   └── linter.py                    # Graph topology, dead-end, stranded-lift & chalet linter
│   ├── fixtures/                        # Pinned raw OSM XML (.osm.xml.gz) for all 15 resorts
│   ├── patches/                         # Per-resort curation patches (<resort_id>.yaml)
│   └── tests/                           # 33-test pytest topology, linter & .osc round-trip suite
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
│           │   ├── nav/                 # Ferrostar session, TTS, BT media, watch alerts, GPX sim
│           │   ├── pack/                # PackExtractor, PackRepository, PackModels
│           │   ├── settings/            # MalamuteSettings & SharedPreferences store
│           │   └── ui/                  # Dolomiti Alpenglow theme, MalamuteSegmentedControl & screens/sheets
│           ├── test/                    # JVM unit tests (xerial sqlite-jdbc, Robolectric)
│           └── androidTest/             # Instrumentation map, replay, UI & screenshot tests
├── .github/workflows/
│   ├── ci.yml                           # Screenshot check, pytest, core pack build/lint, Android unit/lint/APK
│   ├── packs.yml                        # Matrix compiler/linter publishing 15 packs + manifest to `packs` release
│   └── release.yml                      # Signed release & rolling prerelease APK publisher (ObtainX compatible)
└── scripts/
    ├── diagnose_route.py                # Read-only Kotlin/Python route trace, hub dump & pack audit CLI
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
| `manifest.json` | `resort_id`, `name`, `pack_hash` (`SHA-256[:12]` over the 5 payload files below in canonical order), `bbox` `[minLon, minLat, maxLon, maxLat]`, `grading_system` (`NA` \| `EU`), `dem_tile_size` (`256`), and `stats` (`nodes`, `edges`, `runs`, `lifts`, `bowls`, `pois`). |
| `graph.sqlite` | Routing database containing `nodes`, `edges`, `bowls`, and `pois`. |
| `vector.mbtiles` | `z8..z14` ski runs, lifts, bowls, POIs, trees, landcover, cliffs, `z12..z14` 10 m / 50 m contours, plus optional `pmtiles extract` basemap features sharing `logical_entity_id` with `graph.sqlite`. |
| `terrain_dem.mbtiles` | `z8..z13` AWS Terrarium PNG tiles (`tileSize = 256`, TMS `tile_row`) providing seamless offline GPU hillshade across overview and active zoom levels. |
| `style_daylight.json` | Offline Alpine Daylight MapLibre v8 style (34 ordered layers, `mbtiles:///` placeholder sources, `asset://glyphs/{fontstack}/{range}.pbf`, zero `http(s)://` URLs). |
| `style_flatlight.json` | Offline Storm / Flat-Light (`NIGHT`) MapLibre v8 style sharing the exact 34-layer order and offline constraints. |

*(Online `AERIAL` styles—`style_aerial.json` for `NA` and `style_aerial_eu.json` for `EU`—live in Android app assets so the 6-file `.skipack` manifest schema stays invariant.)*

### `graph.sqlite` Schema & Topology Guarantees

- **`nodes(node_id, lat, lon, ele_m, node_kind)`**: `node_kind` is one of `PISTE`, `BOWL_PORTAL`, `BOWL_INTERIOR`, `GROUND_STATION`, `CABIN_STATION`, `HUB_PLAZA`, or `POI`.
- **`edges(edge_id, from_node, to_node, logical_entity_id, edge_kind, name, piste_ref, difficulty, base_duration_s, length_m, ele_delta_m, avg_grade, is_catwalk, is_surface_lift, allow_download, geom_wkb, is_mogul, is_gladed)`**: `edge_kind` is one of `RUN`, `BOWL_EDGE`, `LIFT_BOARD`, `LIFT_RIDE`, `LIFT_ALIGHT`, `LIFT_STAY_ON`, or `WALK_CONNECTOR`. `is_mogul` and `is_gladed` are parsed from `piste:grooming` tokens (`mogul`, `gladed`) and `gladed=yes|no` overrides.
  - **Station gadget:** Multi-leg lifts split only at terminals and `aerialway=station` nodes (never at `aerialway=pylon`). `GROUND_STATION` ↔ `CABIN_STATION` edges (`LIFT_BOARD` / `LIFT_ALIGHT`) separate boarding queue costs from `LIFT_RIDE` ride durations; `LIFT_STAY_ON` links allow riding straight through mid-stations (`15 s`, zero queue wait). Downhill `LIFT_RIDE` edges (`allow_download = 1`) emit only when OSM `oneway=no` or a patch sets `allow_download: true`.
  - **Non-planar crossings:** 2D piste intersections split only when `effective_layer(a) == effective_layer(b)` and neither edge is a `bridge=yes` / `tunnel=yes`.
  - **Bowls & cliffs:** `area=yes` ski bowls triangulate via Constrained Delaunay Triangulation (`shapely`), subtracting 5 m-buffered `natural=cliff` barriers.
  - **Snapping, wood-guard & strong connectivity:** Ingests `highway=footway`, clusters base/mid hubs into `HUB_PLAZA` nodes, snaps lift plazas within ~120 m and endpoints within ~30 m under Option A `natural=wood`/`landuse=forest` guards (blocking non-gladed off-trail wood hops), applies `local_only` synthetic connectors and multi-wave `<= 185 m` gladed polyline snapping (`non_planar_nodes`-safe), bridges disconnected components, and anchors tiered `pois` (`1` peaks/lodges, `2` dining/parking/info, `3` generic) to `main_scc`.
- **`bowls(bowl_id, logical_entity_id, name, difficulty, poly_wkb, is_mogul, is_gladed)`**: Polygon containment surfaces for off-line bowl pin drops.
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

# 4. Lint compiled .skipack archives (files or directories) for graph topology and metadata issues
uv run malamute-pack lint build/*.skipack [--format text|json] [--fail-on none|error|warn]

# 5. Export osm_safe: true curation patches to JOSM / osmChange .osc v0.6 (blocks local_only: true)
uv run malamute-pack export-osc cache/osm/<resort_id>.osm.xml patches/<resort_id>.yaml out.osc

# 6. Generate static manifest.json release catalog from compiled .skipack archives
uv run malamute-pack manifest --build-dir build --out build/manifest.json
```

### Graph Topology & Metadata Linter (`malamute_pack/linter.py`)

`malamute-pack lint` accepts one or more `.skipack` paths or directories (`uv run malamute-pack lint build/*.skipack --format text|json --fail-on none|error|warn`, defaulting to `--format text --fail-on error`) and audits compiled `graph.sqlite` topology before publication:

- **SCC coverage & islands:** Flags empty graphs (`EMPTY_GRAPH`), `< 50%` main strongly connected component coverage (`LOW_MAIN_SCC_COVERAGE`), and weakly connected ski components outside `main_wcc` (`GRAPH_ISLAND`, promoted to `ERROR` for `>= 100` nodes or named lifts climbing `>= 30 m`).
- **Dead ends, unreachable runs & canyon clusters:** Detects terminal sink nodes/SCCs `> 60 m` above base with no escape back to `main_scc`, lift boarding, or base POIs (`MID_MOUNTAIN_DEAD_END`, promoted to `ERROR` on green/blue runs `> 250 m` from escape), named runs or bowls whose summit entry is unreachable from `main_scc` (`UNREACHABLE_RUN_START`, distinguishing `summit_gap` vs. `unreachable_run` via length-weighted reachable fraction), clustered unroutable runs (`UNROUTABLE_CANYON_CLUSTER`, `ERROR` when `>= 6` gladed runs drain back to main/cluster scale `>= 12`), and missing `area=yes` bowl polygons (`MISSING_BOWL_COVERAGE`).
- **Stranded lifts & gondola download:** Checks lift top stations for outgoing trail/walk connectivity (`STRANDED_LIFT_TOP`), lift base stations for incoming connectivity from `main_scc` (`STRANDED_LIFT_BASE`, both `ERROR` on major named lifts `>= 50 m` climb and `> 350 m` isolated), and gondolas/trams lacking `allow_download = 1` (`GONDOLA_NO_DOWNLOAD`).
- **POIs & primary base chalet:** Identifies POIs anchored outside `main_scc` (`INACCESSIBLE_POI`), POIs `> 250 m` from their anchor ski/walk node (`POI_HIGH_WALK_DIST`), and resorts missing an accessible named base lodge/chalet within `250 m` (`MISSING_PRIMARY_LODGE` / `PRIMARY_LODGE`).
- **Direction & metadata anomalies:** Flags one-way downhill `RUN` edges climbing `> +15 m` uphill (`UPHILL_DOWNHILL_RUN`), missing/`unknown` trail difficulty (`UNKNOWN_DIFFICULTY`), and unnamed `RUN` / `LIFT_RIDE` entities exceeding `120 m` (`UNNAMED_MAJOR_ENTITY`).

Both `.github/workflows/ci.yml` and `.github/workflows/packs.yml` enforce `uv run malamute-pack lint ... --format text --fail-on error` automatically on resort pack builds.

### Building Core Test Packs & All Supported Resorts

Several Android unit and instrumentation tests read core `.skipack` files (`mammoth`, `palisades`, `whistler`, `heavenly`) from `compiler/build/`. To build, validate, and lint them locally from `compiler/`:

```bash
cd compiler
uv sync --extra dev --frozen

python3 -c '
import gzip
from pathlib import Path
Path("cache/osm").mkdir(parents=True, exist_ok=True)
for rid in ("mammoth", "palisades", "whistler", "heavenly"):
    gz = Path(f"fixtures/{rid}.osm.xml.gz").read_bytes()
    Path(f"cache/osm/{rid}.osm.xml").write_bytes(gzip.decompress(gz))
'

for rid in mammoth palisades whistler heavenly; do
  uv run malamute-pack fetch "$rid" --cache-dir cache
  uv run malamute-pack build "$rid" --osm-xml "cache/osm/${rid}.osm.xml" --dem-cache cache/dem --out-dir build --patches "patches/${rid}.yaml"
  uv run malamute-pack validate "build/${rid}.skipack"
done

uv run malamute-pack lint build/mammoth.skipack build/palisades.skipack build/whistler.skipack build/heavenly.skipack --format text --fail-on error
uv run malamute-pack manifest --build-dir build --out build/manifest.json
```

(In CI, `.github/workflows/packs.yml` builds, validates, and lints all `15` resorts in `RESORTS` in parallel and publishes the full `manifest.json` + `.skipack` assets to the `packs` GitHub Release.)

### Supported Resort Registry & Adding New Resorts

Built-in resorts live in `compiler/malamute_pack/resorts.py` (`RESORTS`):

| ID | Resort Name | BBox `(min_lon, min_lat, max_lon, max_lat)` | Grading | Size Cap | Built Stats (`manifest.json`) |
|---|---|---|---|---|---|
| `mammoth` | Mammoth Mountain | `(-119.070, 37.610, -118.990, 37.665)` | `NA` | `8 MiB` | `3,074` nodes · `4,659` edges · `0` bowls · `43` POIs (`2,786,559 B`) |
| `palisades` | Palisades Tahoe | `(-120.295, 39.155, -120.215, 39.210)` | `NA` | `8 MiB` | `4,006` nodes · `6,420` edges · `13` bowls · `61` POIs (`3,266,717 B`) |
| `heavenly` | Heavenly Mountain Resort | `(-119.946, 38.911, -119.878, 38.970)` | `NA` | `8 MiB` | `3,817` nodes · `5,766` edges · `0` bowls · `118` POIs (`3,054,781 B`) |
| `northstar` | Northstar California | `(-120.172, 39.235, -120.115, 39.281)` | `NA` | `8 MiB` | `1,881` nodes · `2,821` edges · `1` bowl · `45` POIs (`1,500,365 B`) |
| `kirkwood` | Kirkwood Mountain Resort | `(-120.091, 38.655, -120.041, 38.696)` | `NA` | `8 MiB` | `921` nodes · `1,195` edges · `0` bowls · `52` POIs (`2,067,724 B`) |
| `sugar_bowl` | Sugar Bowl Resort | `(-120.357, 39.285, -120.314, 39.316)` | `NA` | `8 MiB` | `1,325` nodes · `2,057` edges · `10` bowls · `25` POIs (`1,719,192 B`) |
| `sierra_at_tahoe` | Sierra-at-Tahoe | `(-120.103, 38.785, -120.049, 38.807)` | `NA` | `8 MiB` | `721` nodes · `1,040` edges · `3` bowls · `17` POIs (`1,750,344 B`) |
| `mt_rose` | Mt. Rose Ski Tahoe | `(-119.898, 39.308, -119.868, 39.3302)` | `NA` | `8 MiB` | `939` nodes · `1,096` edges · `2` bowls · `12` POIs (`1,263,748 B`) |
| `crystal_mountain` | Crystal Mountain | `(-121.511, 46.907, -121.465, 46.965)` | `NA` | `8 MiB` | `1,389` nodes · `1,868` edges · `8` bowls · `50` POIs (`2,066,895 B`) |
| `snoqualmie` | The Summit at Snoqualmie | `(-121.431, 47.379, -121.393, 47.428)` | `NA` | `8 MiB` | `1,519` nodes · `2,139` edges · `6` bowls · `58` POIs (`1,573,210 B`) |
| `alpental` | Alpental | `(-121.464, 47.432, -121.416, 47.460)` | `NA` | `8 MiB` | `1,176` nodes · `1,625` edges · `6` bowls · `18` POIs (`1,587,241 B`) |
| `stevens_pass` | Stevens Pass | `(-121.113, 47.723, -121.065, 47.748)` | `NA` | `8 MiB` | `1,306` nodes · `2,403` edges · `12` bowls · `22` POIs (`1,419,315 B`) |
| `mt_baker` | Mt. Baker Ski Area | `(-121.688, 48.844, -121.644, 48.867)` | `NA` | `8 MiB` | `729` nodes · `1,032` edges · `1` bowl · `49` POIs (`1,410,365 B`) |
| `mt_bachelor` | Mt. Bachelor | `(-121.725, 43.957, -121.643, 44.020)` | `NA` | `8 MiB` | `3,163` nodes · `4,547` edges · `15` bowls · `24` POIs (`2,185,649 B`) |
| `whistler` | Whistler Blackcomb | `(-123.005, 50.045, -122.875, 50.130)` | `NA` | `12 MiB` | `21,157` nodes · `34,166` edges · `71` bowls · `264` POIs (`4,485,699 B`) |

To add a new resort:

1. Add a `ResortConfig` entry in `compiler/malamute_pack/resorts.py` (`resort_id`, `name`, `bbox`, `grading_system`, `max_pack_bytes`).
2. Run `malamute-pack fetch`, `build`, `validate`, and `lint`.
3. If upstream OSM needs trail refs or bidirectional lift overrides (`oneway: "no"`), author a patch YAML in `compiler/patches/<resort_id>.yaml`.

### Curation Patches (`compiler/patches/*.yaml`)

Each patch entry enforces mutually exclusive `osm_safe: true` or `local_only: true` flags, `osm_type` (`way`, `node`, or `synthetic`), `osm_id`, `expected_version` / `expected_tags`, and geometric anchors (`endpoint_coords` / `bbox` within `50.0 m`). Synthetic canyon/gate connectors (`osm_type: synthetic` with `from_osm_node` / `to_osm_node`) must set `local_only: true`. Upstream splits or stale geometry fail fast with `PatchWaySplitError` or `StalePatchError` instead of silently mispatching. `export-osc` exports only `osm_safe: true` changes into full-element `.osc` XML and hard-blocks `local_only: true`.

---

## Android Package Architecture (`com.malamute.ski`)

Pinned core libraries in `android/gradle/libs.versions.toml` and `android/app/build.gradle.kts`:
- **Kotlin** `2.3.21` · **AGP** `8.9.2` · **Compose BOM** `2026.12.00` (`material3:1.5.0`) · **SDK** `minSdk 28` / `compileSdk 36` / `targetSdk 36`
- **Ferrostar** `0.60.0` (`ferrostar-core`, `ferrostar-ui-compose`, `ferrostar-ui-formatters`)
- **MapLibre** `maplibre-compose-android:0.13.1` with forced `org.maplibre.gl:android-sdk-opengl:13.8.0`

| Package | Responsibility & Key Types |
|---|---|
| `graph/` | Loads immutable `SkiGraph` from `graph.sqlite` (`androidx.sqlite:sqlite-bundled` on Android, `xerial:sqlite-jdbc` in JVM tests) via `SkiGraphStore` + `WkbReader`. `GraphOverlay` maintains immutable runtime separation across personal `avoidedEntityIds`, temporary live holds, official live closures, and queue wait overrides. |
| `routing/` | `VirtualEdgeSplitter` snaps GPS/pin origins and destinations exclusively onto surface edges (`RUN`, `WALK_CONNECTOR`, `BOWL_EDGE`) and `area=yes` bowl polygons. `SkiRouter` runs admissible A* passes for `FASTEST`, `EASIER`, and `FEWEST_LIFTS` (*No Flats*). `RouteStepBuilder` coalesces curve bends, excludes synthetic connectors from competing-fork checks, surfaces diverging branches (`DivergingBranch`), and powers `DestinationSearch` (including pasted GPS coordinate parsing). |
| `map/` | `SkiMapView` wraps MapLibre Native `13.8.0` (`pitch = 0.0` locked) across `FOLLOW_COURSE_UP`, `FOLLOW_NORTH_UP`, `FOLLOW_BASE_DOWN`, and `FREE_PAN` camera modes plus `DAYLIGHT`, `AERIAL`, and `FLAT_LIGHT` lighting modes. Injects runtime out-of-resort OpenFreeMap vector + AWS Terrarium DEM layers (masked over active resort `bbox`) and runtime Esri `aerial-imagery` raster underlays strictly beneath offline ski vector layers, alongside hit-testing via `logical_entity_id`. |
| `nav/` | `SkiNavigationSession` integrates `FerrostarCore` (configured with `OfflineOnlyHttpClientProvider` and `spokenInstructionObserver = null`) via `SkiRouteAdapter` (`CustomRouteProvider`), `SkiLocationProvider` (raw speed tee + `[0, 360)` bearing normalization), `HardwareLocationDataSource` (`ResortBoundedLocationSource`), `SkiRouteDeviationDetector`, and `SkiRouteDeviationHandler` (`DoNothing` on lifts; `Cabin(i+1)` mid-lift rerouting). Host-owned `SkiCueScheduler` + `AndroidCueSpeaker` drive `TextToSpeech` (`USAGE_ASSISTANCE_NAVIGATION_GUIDANCE`, `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`, `180 ms` BT wake silence, `10 s` watchdog, PCM mute earcons). `MalamuteNavService` + `GarminNotificationManager` + `GarminAlertFormatter` enforce the 2-channel notification split (`malamute_nav_status` static FGS vs. `malamute_watch_turns` `<= 26` / `<= 55` char discrete alerts). `BtMediaButtonController` registers an optional `MediaSession` only when enabled. `SkiRouteSimulator` and `GpxReplayLocationProvider` drive `STEP_PREVIEW` and `HIGH_FIDELITY_SIM` / `.gpx` replay. |
| `pack/` | `PackRepository` syncs the GitHub Releases `packs` `manifest.json` catalog (with `prerelease` fallback, HTTPS redirect downgrade protection, and `32 MB` size limit) and verifies SHA-256 checksums before delegating to `PackExtractor` for safe zip extraction and `mbtiles:///` style templating. |
| `settings/` | `MalamutePreferencesStore` persists `MalamuteSettings` (watch alerts/format, lock-screen nav, BT capture, manifest URL, lighting mode, preview mode, sim speed, world basemap toggle, `showDifficultyOnRoute`, `dimOffRouteTrails`) and normalized `RiderProfile` (`riderType`, `maxDifficulty`, `avoidCatwalks`, `avoidSurfaceLifts`, `avoidMoguls`, `avoidGlades`, `queueWaitPreset`, `unitSystem`) in `SharedPreferences`. |
| `ui/` | Implements the *Dolomiti Alpenglow* palette (`theme/`), keeping map/nav screens in manual `DAY`/`AERIAL`/`NIGHT` while utility screens follow `isSystemInDarkTheme()`. Houses `NavigationScreen`, `RoutePreviewSheet`, `SettingsAndWatchScreen`, `MalamuteSegmentedControl`, `MaxDifficultySegmentedBar`, `SkiFeatureIcons`, `PackManagerSheet`, `SearchOverlay`, `AvoidedItemsSheet`, `AvoidUndoSnackbar`, `DifficultyBadge`, `SkiManeuverArrow`, `RouteTimelineStepList`, `MapControlRailButton`, and `UnitFormatter`. |
