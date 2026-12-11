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
│   └── tests/                           # 41-test pytest topology, linter & .osc round-trip suite
├── android/                             # Native Kotlin + Jetpack Compose Android app
│   ├── gradle/libs.versions.toml        # AGP 9.5.3, Kotlin 2.4.21, Ferrostar 0.60.0, MapLibre 13.8.0
│   └── app/
│       ├── build.gradle.kts             # compileSdk 37 (minor 1), minSdk 28, JVM 21 bytecode, release signing config
│       └── src/
│           ├── main/AndroidManifest.xml # Permissions, TTS <queries>, MalamuteNavService, FileProvider
│           ├── main/res/xml/file_paths.xml # FileProvider cache-path scoped to diagnostics/
│           ├── main/java/com/malamute/ski/
│           │   ├── MainActivity.kt      # Root Compose shell, startup/nav permission prompts, SAF/GPX pickers, lock-screen wiring
│           │   ├── diag/                # NavDiagnosticsLogger (512 KB bounded JSONL ring buffer + export)
│           │   ├── graph/               # SkiGraph, SkiGraphStore, GraphOverlay, WkbReader
│           │   ├── routing/             # SkiRouter, VirtualEdgeSplitter, RouteStepBuilder, Search
│           │   ├── map/                 # SkiMapView (2D MapLibre, BreadcrumbTeal layer, world basemap, aerial raster)
│           │   ├── nav/                 # Ferrostar session, GuidedLapCoordinator, LocationJumpGuard, RiderMotionTracker, BreadcrumbTracker, TTS, BT media, watch alerts, FGS, GPX sim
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

Every `<resort_id>.skipack` is a `ZIP_DEFLATED` archive capped at `12 MiB` globally (`8 MiB` for the 14 non-Whistler resorts; `12 MiB` for Whistler). On Android, `PackExtractor` validates entry count (`<= 32`), zip-slip path safety, uncompressed size (`<= 64 MiB`), and SHA-256 content hash, then extracts atomically into an immutable directory:

```
filesDir/packs/<resort_id>/<pack_hash>/
```

Using a hash-scoped immutable directory prevents SQLite handle corruption during pack upgrades.

### Required Payload Files (6 Entries)

| File | Role & Contract |
|---|---|
| `manifest.json` | `resort_id`, `name`, `pack_hash` (`SHA-256[:12]` over the 5 payload files below in canonical order), `bbox` `[minLon, minLat, maxLon, maxLat]`, optional `viewport_hint` (`center_lat`, `center_lon`, `bearing_deg`, `width_m`, `height_m`, `corners`), `grading_system` (`NA` \| `EU`), `dem_tile_size` (`256`), and `stats` (`nodes`, `edges`, `runs`, `lifts`, `bowls`, `pois`). |
| `graph.sqlite` | Routing database containing `nodes`, `edges`, `bowls`, and `pois`. |
| `vector.mbtiles` | `z8..z14` ski runs (`is_mogul`, `is_gladed`, `lit`, `max_grade`), lifts, bowls, 16-category tiered `pois` (`poi_tier`, `has_toilets`, `is_named`, `parent_poi_id`), trees, landcover, cliffs, `z12..z14` 10 m / 50 m / 100 m (`nth_line`) contours, plus optional `pmtiles extract` basemap features sharing `logical_entity_id` with `graph.sqlite`. |
| `terrain_dem.mbtiles` | `z8..z13` AWS Terrarium PNG tiles (`tileSize = 256`, TMS `tile_row`) providing seamless offline GPU hillshade and Horn 3×3 pin elevation/slope/aspect sampling. |
| `style_daylight.json` | Offline Alpine Daylight MapLibre v8 style (42 ordered layers, `mbtiles:///` placeholder sources, `asset://glyphs/{fontstack}/{range}.pbf`, zero `http(s)://` URLs). |
| `style_flatlight.json` | Offline Storm / Flat-Light (`NIGHT`) MapLibre v8 style sharing the exact 42-layer order and offline constraints. |

*(Online `AERIAL` styles—`style_aerial.json` for `NA` and `style_aerial_eu.json` for `EU`—live in Android app assets so the 6-file `.skipack` manifest schema stays invariant.)*

### `graph.sqlite` Schema & Topology Guarantees

- **`nodes(node_id, lat, lon, ele_m, node_kind)`**: `node_kind` is one of `PISTE`, `BOWL_PORTAL`, `BOWL_INTERIOR`, `GROUND_STATION`, `CABIN_STATION`, `HUB_PLAZA`, or `POI`.
- **`edges(edge_id, from_node, to_node, logical_entity_id, edge_kind, name, piste_ref, difficulty, base_duration_s, length_m, ele_delta_m, avg_grade, is_catwalk, is_surface_lift, allow_download, geom_wkb, is_mogul, is_gladed, is_lit, max_grade)`**: `edge_kind` is one of `RUN`, `BOWL_EDGE`, `LIFT_BOARD`, `LIFT_RIDE`, `LIFT_ALIGHT`, `LIFT_STAY_ON`, or `WALK_CONNECTOR`. `is_mogul`, `is_gladed`, `is_lit`, and `max_grade` capture grooming/night-lit tags and 25 m-resampled max slope grade (with `PRAGMA table_info` backward-compatible defaults on legacy packs).
  - **Station gadget:** Multi-leg lifts split only at terminals and `aerialway=station` nodes (never at `aerialway=pylon`). `GROUND_STATION` ↔ `CABIN_STATION` edges (`LIFT_BOARD` / `LIFT_ALIGHT`) separate boarding queue costs from `LIFT_RIDE` ride durations; `LIFT_STAY_ON` links allow riding straight through mid-stations (`15 s`, zero queue wait). Downhill `LIFT_RIDE` edges (`allow_download = 1`) emit only when OSM `oneway=no` or a patch sets `allow_download: true`.
  - **Non-planar crossings:** 2D piste intersections split only when `effective_layer(a) == effective_layer(b)` and neither edge is a `bridge=yes` / `tunnel=yes`.
  - **Bowls & cliffs:** `area=yes` ski bowls triangulate via Constrained Delaunay Triangulation (`shapely`), subtracting 5 m-buffered `natural=cliff` barriers.
  - **Snapping, wood-guard & strong connectivity:** Ingests `highway=footway`, clusters base/mid hubs into `HUB_PLAZA` nodes, snaps lift plazas within ~120 m and endpoints within ~30 m under Option A `natural=wood`/`landuse=forest` guards (blocking non-gladed off-trail wood hops), applies `local_only` synthetic connectors and multi-wave `<= 185 m` gladed polyline snapping (`non_planar_nodes`-safe), bridges disconnected components, and anchors tiered `pois` (`1` peaks/lodges/named safety, `2` dining/parking/info/services, `3` generic/toilets) to `main_scc`.
- **`bowls(bowl_id, logical_entity_id, name, difficulty, poly_wkb, is_mogul, is_gladed, is_lit)`**: Polygon containment surfaces for off-line bowl pin drops and fill patterns.
- **`pois(poi_id, name, category, lat, lon, anchor_node_id, poi_tier, has_toilets, is_named, ele_m, parent_poi_id, service_flags)`**: Canonical 16-category searchable landmarks (`peak`, `lodge`, `patrol`, `first_aid`, `shelter`, `restaurant`, `cafe`, `bar`, `ticket`, `rental`, `ski_school`, `shuttle`, `viewpoint`, `parking`, `information`, `toilets`) linked to `main_scc`, with 12-bit consolidated `service_flags` and `parent_poi_id` colocation (with Kotlin fallback colocation in `SkiGraph` when reading legacy packs).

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

Several Android unit and instrumentation tests read core `.skipack` files (`mammoth`, `palisades`, `whistler`, `heavenly`, `stevens_pass`, `northstar`) from `compiler/build/`. To build, validate, and lint them locally from `compiler/`:

```bash
cd compiler
uv sync --extra dev --frozen

python3 -c '
import gzip
from pathlib import Path
Path("cache/osm").mkdir(parents=True, exist_ok=True)
for rid in ("mammoth", "palisades", "whistler", "heavenly", "stevens_pass", "northstar"):
    gz = Path(f"fixtures/{rid}.osm.xml.gz").read_bytes()
    Path(f"cache/osm/{rid}.osm.xml").write_bytes(gzip.decompress(gz))
'

for rid in mammoth palisades whistler heavenly stevens_pass northstar; do
  uv run malamute-pack fetch "$rid" --cache-dir cache
  patch_args=()
  if [ -f "patches/${rid}.yaml" ]; then
    patch_args=(--patches "patches/${rid}.yaml")
  fi
  uv run malamute-pack build "$rid" --osm-xml "cache/osm/${rid}.osm.xml" --dem-cache cache/dem --out-dir build "${patch_args[@]}"
  uv run malamute-pack validate "build/${rid}.skipack"
done

uv run malamute-pack lint build/mammoth.skipack build/palisades.skipack build/whistler.skipack build/heavenly.skipack build/stevens_pass.skipack build/northstar.skipack --format text --fail-on error
uv run malamute-pack manifest --build-dir build --out build/manifest.json
```

(In CI, `.github/workflows/packs.yml` builds, validates, and lints all `15` resorts in `RESORTS` in parallel and publishes the full `manifest.json` + `.skipack` assets to the `packs` GitHub Release.)

### Supported Resort Registry & Adding New Resorts

Built-in resorts live in `compiler/malamute_pack/resorts.py` (`RESORTS`):

| ID | Resort Name | BBox `(min_lon, min_lat, max_lon, max_lat)` | Grading | Size Cap | Built Stats (`manifest.json`) |
|---|---|---|---|---|---|
| `mammoth` | Mammoth Mountain | `(-119.070, 37.610, -118.990, 37.6650)` | `NA` | `8 MiB` | `3,072` nodes · `4,603` edges · `0` bowls · `40` POIs (`2,824,927 B`) |
| `palisades` | Palisades Tahoe | `(-120.295, 39.155, -120.215, 39.2100)` | `NA` | `8 MiB` | `3,995` nodes · `6,313` edges · `13` bowls · `54` POIs (`3,314,049 B`) |
| `heavenly` | Heavenly Mountain Resort | `(-119.946, 38.911, -119.878, 38.9700)` | `NA` | `8 MiB` | `3,806` nodes · `5,700` edges · `0` bowls · `108` POIs (`3,094,154 B`) |
| `northstar` | Northstar California | `(-120.172, 39.235, -120.115, 39.2810)` | `NA` | `8 MiB` | `1,873` nodes · `2,767` edges · `1` bowl · `37` POIs (`1,525,061 B`) |
| `kirkwood` | Kirkwood Mountain Resort | `(-120.091, 38.655, -120.041, 38.6960)` | `NA` | `8 MiB` | `899` nodes · `1,125` edges · `0` bowls · `30` POIs (`2,081,413 B`) |
| `sugar_bowl` | Sugar Bowl Resort | `(-120.357, 39.285, -120.314, 39.3160)` | `NA` | `8 MiB` | `1,329` nodes · `2,041` edges · `10` bowls · `31` POIs (`1,743,176 B`) |
| `sierra_at_tahoe` | Sierra-at-Tahoe | `(-120.103, 38.785, -120.049, 38.8070)` | `NA` | `8 MiB` | `723` nodes · `1,018` edges · `3` bowls · `19` POIs (`1,764,332 B`) |
| `mt_rose` | Mt. Rose Ski Tahoe | `(-119.898, 39.308, -119.868, 39.3302)` | `NA` | `8 MiB` | `941` nodes · `1,084` edges · `2` bowls · `14` POIs (`1,281,344 B`) |
| `crystal_mountain` | Crystal Mountain | `(-121.511, 46.907, -121.465, 46.9650)` | `NA` | `8 MiB` | `1,380` nodes · `1,831` edges · `8` bowls · `40` POIs (`2,091,281 B`) |
| `snoqualmie` | The Summit at Snoqualmie | `(-121.431, 47.379, -121.393, 47.4280)` | `NA` | `8 MiB` | `1,517` nodes · `2,097` edges · `6` bowls · `57` POIs (`1,597,596 B`) |
| `alpental` | Alpental | `(-121.464, 47.432, -121.416, 47.4600)` | `NA` | `8 MiB` | `1,177` nodes · `1,614` edges · `6` bowls · `19` POIs (`1,607,763 B`) |
| `stevens_pass` | Stevens Pass | `(-121.113, 47.723, -121.065, 47.7480)` | `NA` | `8 MiB` | `1,264` nodes · `2,331` edges · `12` bowls · `22` POIs (`1,441,337 B`) |
| `mt_baker` | Mt. Baker Ski Area | `(-121.688, 48.844, -121.644, 48.8670)` | `NA` | `8 MiB` | `708` nodes · `968` edges · `1` bowl · `28` POIs (`1,424,428 B`) |
| `mt_bachelor` | Mt. Bachelor | `(-121.725, 43.957, -121.643, 44.0200)` | `NA` | `8 MiB` | `3,155` nodes · `4,501` edges · `15` bowls · `16` POIs (`2,219,084 B`) |
| `whistler` | Whistler Blackcomb | `(-123.005, 50.045, -122.875, 50.1300)` | `NA` | `12 MiB` | `21,130` nodes · `34,190` edges · `71` bowls · `230` POIs (`4,666,231 B`) |

To add a new resort:

1. Add a `ResortConfig` entry in `compiler/malamute_pack/resorts.py` (`resort_id`, `name`, `bbox`, `grading_system`, `max_pack_bytes`).
2. Run `malamute-pack fetch`, `build`, `validate`, and `lint`.
3. If upstream OSM needs trail refs or bidirectional lift overrides (`oneway: "no"`), author a patch YAML in `compiler/patches/<resort_id>.yaml`.

### Curation Patches (`compiler/patches/*.yaml`)

Each patch entry enforces mutually exclusive `osm_safe: true` or `local_only: true` flags, `osm_type` (`way`, `node`, or `synthetic`), `osm_id`, `expected_version` / `expected_tags`, and geometric anchors (`endpoint_coords` / `bbox` within `50.0 m`). Synthetic canyon/gate connectors (`osm_type: synthetic` with `from_osm_node` / `to_osm_node`) must set `local_only: true`. Upstream splits or stale geometry fail fast with `PatchWaySplitError` or `StalePatchError` instead of silently mispatching. `export-osc` exports only `osm_safe: true` changes into full-element `.osc` XML and hard-blocks `local_only: true`.

---

## Android Package Architecture (`com.malamute.ski`)

Pinned core libraries in `android/gradle/libs.versions.toml` and `android/app/build.gradle.kts`:
- **Kotlin** `2.4.21` · **AGP** `9.5.3` · **Gradle** `9.9.3` · **Compose BOM** `2026.12.00` (`material3:1.5.0`) · **SDK** `minSdk 28` / `compileSdk 37` (minor `1`) / `targetSdk 36`
- **Ferrostar** `0.60.0` (`ferrostar-core`, `ferrostar-ui-compose`, `ferrostar-ui-formatters`)
- **MapLibre** `maplibre-compose-android:0.13.1` with forced `org.maplibre.gl:android-sdk-opengl:13.8.0`

| Package | Responsibility & Key Types |
|---|---|
| `diag/` | `NavDiagnosticsLogger` maintains a thread-safe bounded `512 KB` (`2 x 256 KB`) `.jsonl` ring buffer under `noBackupFilesDir/diagnostics/` recording route previews, reroutes, GPS jump rejections, and failures (`PREVIEW_NO_ROUTE`, `AUTO_REROUTE_FAILED`, `MANUAL_DETOUR_FAILED`), exporting to `cacheDir/diagnostics/malamute-nav-log.jsonl` via `res/xml/file_paths.xml` `FileProvider`. |
| `graph/` | Loads immutable `SkiGraph` from `graph.sqlite` (`androidx.sqlite:sqlite-bundled` on Android, `xerial:sqlite-jdbc` in JVM tests) via `SkiGraphStore` + `WkbReader`, indexing `liftRideEdgeIndices` for vector lift matching. `GraphOverlay` maintains immutable runtime separation across personal `avoidedEntityIds`, temporary live holds, official live closures, and queue wait overrides. |
| `routing/` | `VirtualEdgeSplitter` snaps GPS/pin origins and destinations exclusively onto surface edges (`RUN`, `WALK_CONNECTOR`, `BOWL_EDGE`) and `area=yes` bowl polygons (plus `MidLift` mid-ride lift origins and `LiftLapTarget` two-leg **Guided Lift Loop** planning). `SkiRouter` runs admissible A* passes for `FASTEST`, `EASIER`, and `FEWEST_LIFTS` (*No Flats*). `RouteStepBuilder` coalesces curve bends, excludes synthetic connectors from competing-fork checks, surfaces diverging branches (`DivergingBranch`), and powers `DestinationSearch` (including pasted GPS coordinate parsing). |
| `map/` | `SkiMapView` wraps MapLibre Native `13.8.0` (`pitch = 0.0` locked) across `FOLLOW_COURSE_UP`, `FOLLOW_NORTH_UP`, `FOLLOW_BASE_DOWN`, and `FREE_PAN` camera modes plus `DAYLIGHT`, `AERIAL`, and `FLAT_LIGHT` lighting modes, registers 16-category Alpine Signpost POI squircle plates (`ms_home` 1:1 lodge parity), run attribute micro-glyphs, bowl fill patterns, and `BreadcrumbTeal` bead sprites, updates contour/peak labels live for `UnitSystem`, and hosts `TerrainDemSampler` (4-tile LRU Horn 3×3 `terrain_dem.mbtiles` elevation/slope/aspect sampling). Injects runtime `breadcrumbs-casing`/`breadcrumbs-thread`/`breadcrumbs-beads` layers (`0.72×` active-route attenuation), out-of-resort OpenFreeMap vector + AWS Terrarium DEM layers (masked over active resort `bbox`), and runtime Esri `aerial-imagery` raster underlays strictly beneath offline ski vector layers, alongside hit-testing via `logical_entity_id` and `pois-utility-icons`. |
| `nav/` | `SkiNavigationSession` integrates `FerrostarCore` (configured with `OfflineOnlyHttpClientProvider` and `spokenInstructionObserver = null`) via `SkiRouteAdapter` (`CustomRouteProvider` + `Quiet Line Switch` pod-reroute detection) and `GuidedLapCoordinator` (**Guided Lift Loop** rollover & `Quiet Line Switch` state). `HardwareLocationDataSource` uses `GPS_PROVIDER` primary (with 8 s `FUSED_PROVIDER` fallback, `NETWORK_PROVIDER` excluded) wrapped by `ResortBoundedLocationSource` (`±0.15°`) and `SkiLocationProvider`'s `LocationJumpGuard` (filtering stale/poor/uncorroborated jumps while exempting `"gpx-replay"`). `RiderMotionTracker` computes `8–12 s` displacement vectors and DEM-preferred `deltaZ` against `liftRideEdgeIndices` for lift matching (`MidLift`) and wrong-lift / downhill / flat-plaza `SkiRouteDeviationDetector` + `SkiRouteDeviationHandler` guards. `BreadcrumbTracker` persists daily GPS trails (`noBackupFilesDir/breadcrumbs/`, `04:00` rollover, `> 45 s` / `> 200 m` segment splits, `±0.02°` resort clamp, `3,000` pts/day FIFO cap). Host-owned `SkiCueScheduler` + `AndroidCueSpeaker` drive `TextToSpeech` (`USAGE_ASSISTANCE_NAVIGATION_GUIDANCE`, `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`, `180 ms` BT wake silence, `10 s` watchdog, PCM mute earcons). `MalamuteNavService` + `GarminNotificationManager` + `GarminAlertFormatter` enforce the 2-channel notification split (`malamute_nav_status` static FGS supporting `ACTIVE_NAVIGATION` & opt-in `PASSIVE_POCKET` with shade `Stop` action vs. `malamute_watch_turns` `<= 26` / `<= 55` char discrete alerts suppressed in Pocket Mode). `BtMediaButtonController` registers an optional `MediaSession` only when enabled. `SkiRouteSimulator` and `GpxReplayLocationProvider` drive `STEP_PREVIEW` and `HIGH_FIDELITY_SIM` (including Lap rollover restarts) / `.gpx` replay. |
| `pack/` | `PackRepository` syncs the GitHub Releases `packs` `manifest.json` catalog (with `prerelease` fallback, HTTPS redirect downgrade protection, and `32 MB` size limit) and verifies SHA-256 checksums before delegating to `PackExtractor` for safe zip extraction and `mbtiles:///` style templating. |
| `settings/` | `MalamutePreferencesStore` persists `MalamuteSettings` (watch alerts/format, lock-screen nav, BT capture, manifest URL, lighting mode, preview mode, sim speed, world basemap toggle, `showDifficultyOnRoute`, `dimOffRouteTrails`, `showBreadcrumbs`, `pocketTrackingEnabled`, startup location prompt flag) and normalized `RiderProfile` (`riderType`, `maxDifficulty`, `avoidCatwalks`, `avoidSurfaceLifts`, `avoidMoguls`, `avoidGlades`, `queueWaitPreset`, `unitSystem`) in `SharedPreferences`. |
| `ui/` | Implements the *Dolomiti Alpenglow* palette (`theme/`), keeping map/nav screens in manual `DAY`/`AERIAL`/`NIGHT` while utility screens follow `isSystemInDarkTheme()`. Houses `NavigationScreen`, `RoutePreviewSheet`, `SettingsAndWatchScreen`, `MalamuteSegmentedControl`, `MaxDifficultySegmentedBar`, `SkiFeatureIcons`, `PackManagerSheet`, `SearchOverlay`, `AvoidedItemsSheet`, `AvoidUndoSnackbar`, `DifficultyBadge`, `SkiManeuverArrow`, `RouteTimelineStepList`, `MapControlRailButton`, and `UnitFormatter`. |
