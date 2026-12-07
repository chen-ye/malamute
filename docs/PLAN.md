# Malamute — Engineering Plan

> Personal-first offline Android ski-resort voice & visual turn-by-turn navigation app.
> Companion to a Garmin wrist tracker (pure wayfinding; zero fitness/vertical-stats duplication).

## Steps

- [x] **M1: Toolchain, Gradle Alignment & MapLibre `13.8.0` 2D Render Gate** — Install `mise java@25` + `brew install pmtiles`, configure `android/` (`local.properties`, Gradle `9.9.3`, AGP `9.5.3`, Kotlin `2.4.21`, `ferrostar:core:0.60.0`, `ferrostar:ui-compose:0.60.0`, `maplibre-compose-android:0.13.1`, forced `android-sdk:13.8.0`), assert resolved classpath, and pass `connectedDebugAndroidTest` loading a synthesized fixture `.mbtiles` + `z10..z13` Terrarium `raster-dem` (`MapLibreMap.snapshot()` pixel-diff proof of hillshade + contours + Course-Up/North-Up).
- [x] **M2: Python `.skipack` Compiler & 3-Resort Topology Suite** — Implement `compiler/` (`uv` Python `3.12`/`3.13`, `shapely 2.2`, `pygeoops 0.6`, `rustworkx 0.18`, `contourpy`, `tippecanoe`/`tile-join`, `pmtiles`) over pinned raw OSM XML (`with meta`) + `z10..z14` Terrarium DEM + Protomaps `pmtiles extract`, passing `pytest` across **Mammoth Mountain**, **Palisades Tahoe**, and **Whistler Blackcomb** (`<= 12 MB` hard cap, `<= 8 MB` Mammoth/Palisades, summit↔base reachability, plus negative tests for `PatchWaySplitError`, `StalePatchError`, and `export-osc` blocking `local_only: true`).
- [x] **M3: Kotlin A* Router, Virtual Splitting & `GraphOverlay`** — Implement `graph.sqlite` reader (`sqlite-bundled` / `sqlite-jdbc` for JVM), surface-only virtual edge splitting, `Cabin(i+1)` mid-lift reroute rooting, bowl interior routing, `maxDifficulty` + 3-card trade-off solver, step coalescing, and `GraphOverlay` (`Mark Closed`), verified via `testDebugUnitTest` against M2's real resort `.skipack`s.
- [x] **M4: `Ferrostar 0.60.0` + `SkiCueScheduler` + GPX Replay Suite** — Wire `CustomRouteProvider`, `SkiLocationProvider`, `SkiRouteDeviationDetector` (pure, coroutine-dispatched `advanceToNextStep()`), `RouteDeviationHandler` (`DoNothing` on lifts), `SkiCueScheduler` (pure-Kotlin unit tests on `testDebugUnitTest`), and `SkiMapView` (`ui-compose` `InstructionsView` + next-step sub-banner), verified by deterministic accelerated GPX replay in `connectedDebugAndroidTest` on `Pixel_10` / `Pixel 11 Pro`.
- [x] **M5: Android Hardware UX, Garmin Notifications & Pixel Verification** — Implement host FGS (`FOREGROUND_SERVICE` + `FOREGROUND_SERVICE_LOCATION`, `POST_NOTIFICATIONS`, `CATEGORY_NAVIGATION`), 2-channel Garmin notifications, single-owner `TextToSpeech` + `AudioFocusRequest` ducking + `10s` watchdog, lock-screen `Repeat`/`Mute`/`Mark Closed` (5s undo)/`End` (~700ms hold), optional `showWhenLocked`, GitHub Releases manifest downloader + local `.skipack` import, and visual verification on `Pixel_10` AVD / `Pixel 11 Pro`.

---

## 1. Repository & Toolchain Layout

```
malamute/
├── docs/
│   └── PLAN.md                  # This engineering & verification plan
├── compiler/                    # Python .skipack CLI compiler & curation pipeline
│   ├── pyproject.toml           # uv-managed, Python 3.12/3.13 (shapely 2.2, pygeoops 0.6, rustworkx 0.18, contourpy, pyyaml)
│   ├── patches/                 # Per-resort curation patches (<resort>.yaml)
│   ├── fixtures/                # Pinned raw OSM XML (with meta) for deterministic pytest
│   ├── malamute_pack/           # CLI: fetch, build, validate, export-osc, manifest
│   └── tests/                   # pytest 3-resort topology & .osc round-trip suite
└── android/                     # Native Kotlin + Jetpack Compose Android app
    ├── local.properties         # sdk.dir=~/Library/Android/sdk
    ├── gradle/libs.versions.toml
    └── app/                     # Kotlin A*, GraphOverlay, SkiMapView, FerrostarCore, SkiCueScheduler
```

### Toolchain Prerequisites (macOS arm64)
- **Python / Geospatial:** `uv` (`0.13.13` installed) pinned to Python `3.12`/`3.13` for binary geospatial wheels; `tippecanoe` + `tile-join` (`v2.79.0` installed); `brew install pmtiles` (`go-pmtiles`) for build-time `pmtiles extract`; `contourpy` + NumPy for `z14` contour extraction (no `gdal` dependency required).
- **Android / JVM:** `mise install java@25` (JDK 25 LTS; host also has OpenJDK `27.0.1.1`) for Gradle `9.9.3` / AGP `9.5.3` / Kotlin `2.4.21` (`compileSdk 37` minor `1`, `targetSdk 36`, `minSdk 28`, JVM 21 bytecode); Gradle wrapper (`./gradlew`); `sdk.dir=~/Library/Android/sdk` (`android-34`..`android-37.1` installed; `Pixel 11 Pro` API 37 + `Pixel_10` AVD available).

---

## 2. `.skipack` Archive & SQLite Graph Contract

Each resort pack (`<resort_id>.skipack`, `<= 12 MB` `.zip` hosted on GitHub Releases + static `manifest.json`, or imported locally) extracts atomically to an immutable versioned directory `filesDir/packs/<resort_id>/<pack_hash>/` (preventing SQLite overwrite crashes):

- `manifest.json`: `resort_id`, `name`, `pack_hash`, `bbox`, `grading_system` (`NA | EU`), `dem_tile_size` (`256` for AWS Terrarium), `stats`.
- `graph.sqlite`:
  - `nodes(node_id, lat, lon, ele_m, node_kind)` — `node_kind` in `PISTE | GROUND_STATION | CABIN_STATION | BOWL_PORTAL | BOWL_INTERIOR | POI`.
  - `edges(edge_id, from_node, to_node, logical_entity_id, edge_kind, name, piste_ref, difficulty, base_duration_s, length_m, ele_delta_m, avg_grade, is_catwalk, is_surface_lift, allow_download, geom_wkb)`
    - `edge_kind` in `RUN | LIFT_BOARD | LIFT_RIDE | LIFT_ALIGHT | LIFT_STAY_ON | WALK_CONNECTOR | BOWL_EDGE`.
    - **Station Gadget:** Multi-leg lifts split *only* at terminals & `aerialway=station` (never at `aerialway=pylon` or 2D piste crossings). `Ground(i) -> Cabin(i)` (`LIFT_BOARD`) carries `QueueWaitPreset`; `Cabin(i) -> Cabin(i+1)` (`LIFT_RIDE`) carries `base_duration_s` from OSM `aerialway:duration` or lift-type speed; `Cabin(mid_in) -> Cabin(mid_out)` (`LIFT_STAY_ON`, `base_duration_s = 15`, `0s` queue wait) allows riding through mid-stations without double-charging queue time. Downhill `LIFT_RIDE` edges (`3x` penalty) are emitted **only** when OSM `oneway=no` or curated `allow_download: true`.
    - **Non-Planar Bridges:** 2D piste intersections split *only* when `effective_layer(a) == effective_layer(b)` and neither is an isolated `bridge=yes`/`tunnel=yes`.
    - **Topology Repairs:** Seeded from **raw OSM XML (`with meta`)** + `z14` Terrarium DEM (`OpenSkiData` used only for resort discovery/bounds). DEM downhill orientation (flagging uphill `oneway=yes` anomalies); `~35 m` piste snapping; `~150 m` lift-plaza snapping (`highway=footway` aware); `area=yes` Constrained Delaunay triangulation (`shapely 2.2` + `pygeoops 0.6`, subtracting `natural=cliff` buffers, permitting bounded `-2.0 m` flat-bench edges at `8x` uphill penalty).
  - `bowls(bowl_id, logical_entity_id, name, difficulty, poly_wkb)`: `area=yes` polygons (with holes & cliff exclusions) for interior pin containment.
  - `pois(poi_id, name, category, lat, lon, anchor_node_id)`: lifts, lodges, restrooms, parking/base areas.
- `vector.mbtiles`: Protomaps `pmtiles extract` basemap + `contourpy` `z14`-derived vector contours + ski runs (`piste_ref`, `difficulty`)/lifts/POIs sharing `logical_entity_id` with `graph.sqlite`.
- `terrain_dem.mbtiles`: AWS Terrarium PNG tiles at **`z10..z13`** (`~2.4 MB`, `tileSize = 256`) so overview zooms (`z10–z12.99`) render hillshade without gaps.
- `style_daylight.json` & `style_flatlight.json`: Alpine high-contrast daylight and flat-light/dusk styles declaring `"encoding": "terrarium"`, `"tileSize": 256`, `"minzoom": 10`, `"maxzoom": 13` on `raster-dem` (required by MapLibre `#4357`/`#4557`), `hillshade`, contours, difficulty strokes (`NA` shapes / `EU` numbered discs), and `mbtiles:///...` placeholders templated at extraction.

---

## 3. Per-Resort Curation Patches & `.osc` Export

- `compiler/patches/<resort_id>.yaml`: Keyed by `patch_id`, mutually exclusive `osm_safe: true | local_only: true`, `osm_type`/`osm_id`, optional `expected_version`/`expected_tags`, and geometric anchors (`endpoint_coords` / `bbox`, max drift `<= 50 m`).
- **Fail-fast:** Upstream way splits or `> 50 m` endpoint drift raise `PatchWaySplitError` / `StalePatchError` with candidate OSM IDs.
- **`.osc` / JOSM Export:** Reads full raw OSM XML elements (preserving all `<nd>`, `<tag>`, and `version`), applies `osm_safe: true` tag deltas only, and hard-blocks `local_only: true` entries.

---

## 4. Android Architecture (`Ferrostar 0.60.0` + `MapLibre 13.8.0`)

### Gradle & Map Boundary
- Pin `com.stadiamaps.ferrostar:core:0.60.0` and **`com.stadiamaps.ferrostar:ui-compose:0.60.0`** (note: `composeui` ended at `0.48.1`), with **Kotlin + Compose Compiler `>= 2.4.21`**.
- Pin `org.maplibre.compose:maplibre-compose-android:0.13.1` (do **not** bump to `0.15.0+` which breaks binary compatibility via `maplibre-native-ffi`) and force **`org.maplibre.gl:android-sdk:13.8.0`** (gains `#4985` single-read MBTiles, `#4688` smooth hillshade, `#4149`/`#4868` Vulkan hillshade fix).
- Build thin 2D `SkiMapView` (`pitch = 0.0` locked) supporting `FOLLOW_COURSE_UP`, `FOLLOW_NORTH_UP`, `FREE_PAN`, daylight/flat-light style toggle, 3-route preview polylines, and run/lift tap queries (`logical_entity_id`).

### Kotlin A* Router & `GraphOverlay`
- Immutable `graph.sqlite` (read via `sqlite-bundled` / `sqlite-jdbc` in JVM tests) wrapped by runtime `GraphOverlay` (`closedEntityIds`, `waitOverrideSeconds`) wired to 1-tap offline **"Mark Lift/Run Closed"** (with 6s Undo snackbar) in MVP (online `mtnpowder`/`status.live` refresh deferred post-MVP).
- **Virtual Edge Splitting:** Origin/destination pins & GPS project strictly onto **surface edges (`RUN`, `WALK_CONNECTOR`, `BOWL_EDGE`)** (`50 m` pistes, `200 m` plazas) with sliced geometry (including same-edge $t_o \le t_d$ direct routing) and `area=yes` bowl interior containment. When active navigation is on a `LIFT_RIDE` step, reroutes root at the upcoming `Cabin(i+1)` station node; downhill reroute origin scoring penalizes $> 100^\circ$ course reversals or uphill snaps.
- **3 Trade-Off Route Cards:** Enforces Rider Profile `maxDifficulty` cap, deduplicated by canonical `logical_entity_id` sequence (*Fastest*, *Easier*, *Fewest Lifts / Snowboard-Friendly*), all cost multipliers $\ge 1.0$, with `Quiet 2m` / `Normal 5m` / `Busy 12m` Queue Wait presets.
- **Step Coalescing & Indexing:** Coalesce same-name collinear segments (`< 25°`, no competing fork within `+20°`); attach maneuver `i -> i+1` to `RouteStep[i]` plus a terminal `Arrive` step; carry a stable step UUID token in `RouteStep.annotations` (repeated per geometry vertex) + `AlternativeRouteProcessor` hook on reroutes, and render a companion next-step preview sub-banner alongside `InstructionsView`.

### TBT, Voice, Garmin & Lock-Screen Contracts
- **Location Tee (`SkiLocationProvider`):** Normalizes `bearing` to `[0, 360)`, preserves raw `Location.speed` (bypassing Ferrostar's `hasSpeedAccuracy()` drop bug), and synthesizes `speedAccuracyMetersPerSecond` during GPX replay.
- **Deviation & Bowls:** Rust `stepAdvanceDistanceEntryAndSnappedExit(35u, 8u, 50u)`; Kotlin `SkiRouteDeviationDetector` (`with_foreign`) stays pure/side-effect-free while a coroutine collector dispatches `ferrostarCore.advanceToNextStep()` asynchronously on bowl exit; `RouteDeviationHandler` returns `DoNothing` on `LIFT_RIDE`.
- **`SkiCueScheduler` (Host-Owned):** Leave `FerrostarCore.spokenInstructionObserver = null` and own `TextToSpeech` + single `AudioFocusRequest` (`AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`, `10s` watchdog release) directly in `SkiCueScheduler` (avoiding `AndroidTtsObserver` self-cancellation), with `<queries>` `TTS_SERVICE` in `AndroidManifest.xml`. Compute asymmetric EMA speed (`alpha_up = 0.45`, `alpha_down = 0.20`), fire monotonic `ADVANCE` (~12–15s) / `ACTION` (~3–4s) cues, synthesize unnamed-trail lookahead (`<= 3` steps / `400 m`), and fire `LIFT_RIDE` unload cue `100–140 m` before top bullwheel.
- **Garmin & Lock-Screen:** Host-owned FGS (`FOREGROUND_SERVICE` + `FOREGROUND_SERVICE_LOCATION` + `POST_NOTIFICATIONS` + runtime permission guard before `startForeground()`): (1) silent `setLocalOnly(true)` status channel, (2) discrete turn-alert channel (`CATEGORY_NAVIGATION`, `VISIBILITY_PUBLIC`, ASCII/BMP `<= 26` / `<= 55` chars, no `setOnlyAlertOnce`, `ACTION`/`LIFT_UNLOAD`/`REROUTED` only, auto-cancel on step advance). Zero `MediaSession` unless opt-in `btCapture == true`; optional `showWhenLocked` setting with oversized corner glove controls (`Repeat`, `Mute`, `Mark Closed`, `End` ~700ms hold).
