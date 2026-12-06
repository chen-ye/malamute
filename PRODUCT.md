# Product

<!-- impeccable:product-schema 1 -->

## Platform

android

## Stack

Native Android: Kotlin + Jetpack Compose + MapLibre Native `13.8.0` + Ferrostar `0.60.0` (`InstructionsView` custom ski icon slots).

## Users

Personal-first alpine skiers and snowboarders navigating ski resorts offline. Primary usage occurs in two distinct physical contexts:
1. **Pocket-first on-mountain descent:** Phone stays zipped in a jacket pocket delivering turn-by-turn voice instructions via helmet Bluetooth audio and mirrored glanceable alerts to a paired Garmin watch.
2. **Gloved trail-junction & chairlift check:** Phone is pulled out briefly at trail intersections or while riding a chairlift in blinding snow glare, viewed through tinted ski goggles and operated with thick gloves or mittens (including via optional `showWhenLocked` lock-screen mode).

## Product Purpose

Deliver fast, reliable, 100% offline ski-resort turn-by-turn navigation, route preview/simulation, and mid-mountain detour rerouting — from explore and route trade-off selection through active descent, chairlift quiet states, and 1-tap personal avoid handling. Success means a rider reaches their next lift, trail, lodge, or base/car without taking off gloves, stopping to decipher paper trail maps, or fighting phone glare.

## Positioning

Pure offline alpine wayfinding engineered as a dedicated navigation companion to a Garmin wrist fitness tracker. Unlike generic road-nav apps or ski-tracking apps bloated with vertical-feet dashboards, top-speed gauges, leaderboards, and day-tracking telemetry, Malamute strips every pixel down to directional clarity, ski/snowboard route trade-offs, instant mid-mountain detour rerouting, and helmet/watch handoff.

## Operating Context

- **100% offline on-mountain:** Resort routing graphs, 2D vector ski tiles (`z8..z14` overview floor), GPU hillshade (`z8..z13` Terrarium DEM), and pre-baked elevation contours (`z12..z14`) live in offline `.skipack` bundles covering `15` validated North American resorts (built and linted via `malamute-pack lint` and `.github/workflows/packs.yml`, distributed alongside signed APKs via GitHub Releases and ObtainX, or imported locally).
- **2D vector ski cartography, optional Out-of-Resort World Map & Online Aerial View:** GPU hillshade + clutter-ramped elevation contours + color-coded difficulty runs (`double_black` dashed chutes, NA/EU line difficulty badges) + differentiated lift lines + directional flow arrows (`z8..z14` overview zoom floor so wide mountain Route Previews never blank below `z10`, with softened `trees-edge` transitions along the resort boundary). Explore defaults to Base-Down with a 1-tap `BASE / N-UP` toggle (`60 × 58 dp` right-edge rail), while Active Navigation defaults to Course-Up with a 3-mode orientation cycle (`CRS → N-UP → BASE`). In `DAY` and `NIGHT` modes (including empty-pack cold starts), an optional toggleable **Out-of-Resort World Map** (`worldBasemapEnabled`, enabled by default) runtime-injects OpenFreeMap vector tiles (vehicular roads/rail, water/waterways, landcover/park, urban landuse, boundaries, and context labels beneath `.skipack` labels) and AWS Terrarium global hillshade (masked inside active resort pack bboxes so `.skipack` DEM hillshade never double-darkens), unlocking `minZoomPreference(5.0)` outside Route Preview with resilient network recovery and zero aerial-offline warning pills. Supports an explicit user-requested **optional Online Aerial View** (`DAY → AERIAL → NIGHT` 3-mode lighting rail) streaming Esri World Imagery (personal attribution, no remote TileJSON) as a raster underlay beneath the 100% offline ski vector layers (`scree-edge` and `bare-rock-edge` hidden alongside occluding landcover fills, using `style_aerial.json` for `NA` and `style_aerial_eu.json` for `EU`), with graceful offline fallback to cached tiles and a `#121922` bed. No 3D terrain mesh.
- **Dual regional trail signage & units:** Supports both North American difficulty signage (Green Circle, Blue Square, Black Diamond, Double-Black Diamond) and European piste grading (numbered Green / Blue / Red / Black piste discs), with toggleable Metric (`m` / `km`) and Imperial (`ft` / `yd` / `mi`) units.
- **Lighting & Android theme boundary:** Map and active navigation default to a high-contrast Alpine Daylight scheme that cuts through bright snow glare and tinted goggles, with a manual map lighting/view rail cycle (`DAY` → `AERIAL` → `NIGHT`) for optional online aerial photography or flat-light/night skiing. Utility screens outside the map (Search, Pack Manager, Rider Profile, Settings) follow the Android system Light/Dark theme.
- **Companion audio & watch surfaces:** Delivers concise Voice `V3` helmet Bluetooth prompts (`AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` + `140–180 ms` (`180 ms`) `playSilentUtterance` BT wake buffer, terse `"On <LiftName>."` lift boarding, bucketed `ADVANCE` distances with `<= 1` diverging landmark, live `REPEAT` readouts, silent+haptic screen `MUTE`, and 2-note earcons on blind BT media-button mute toggles) and pushes discrete smartwatch-friendly turn notifications (`Watch Turn Alerts` channel, `RIGHT · 120m` / `Meadowlark (Blue) · Next: Panorama Exp (4m)`, and `AVOID: Meadowlark` / `Via Timberline (+2m)` with `⛔` dropped from personal avoids, alongside `Watch Turn Alerts` and `Show Difficulty Symbols` toggles).

## Capabilities and Constraints

- **Core Screens & Flows:**
  1. **Explore / Home Map:** 2D ski map, search/destination trigger (opening the Search overlay with `QuickDestinationCard` **`Back to Base / Car`**, lifts, runs, lodges/POIs, map pin tap, and pasted GPS coordinates), resort pack selector/status pill, rider profile chip (Skier/Snowboarder + max difficulty), **`M1` Active Avoids pill** (hidden when empty; renders Slate Ink `N avoided` pill when non-empty opening `'Avoided This Session'` with `Allow` and `Clear all`), and a **strict exclusive bottom slot** defaulting to the **`Base 1A` quiet corner capsule** (`Alignment.BottomEnd`, `50 dp` / `48 dp+` min height, `Base · <shortLotName>` + ETA pill) that is cleanly replaced when pinning a feature (`SelectedFeatureCard` / `CardA` with `AVOIDED` / `ON HOLD` / `CLOSED` badge, `Avoid` / `Stop avoiding` / `Allow` at `1.3×` / disabled `Closed by resort`, and `Route here` / `Route anyway`, dismissed via predictive Back) or showing `AvoidUndoSnackbar`.
  2. **Route Preview & Trade-Off Sheet:** Optional `36 dp` `Avoiding N run(s)/lift(s) · Manage` banner above Queue Wait (`Quiet 2m` / `Normal 5m` / `Busy 12m`), up to 3 side-by-side trade-off routes (*Fastest*, *Easier*, *Fewest Lifts / Snowboard-Friendly*) displaying max difficulty badge, vertical/distance, lift count, ETA, an expandable **2-tier route-step hierarchy** (geometry-only curve bends coalesced, synthetic connectors excluded from fork checks, real diverge points rendered as subordinate Tier-2 timeline steps with per-step neutral outlined `Avoid` tonal pills), a trailing `48 dp` quiet tonal **`Preview` / `● Sim`** pill in the `Route steps` row (tapping any expanded timeline step launches Preview/Sim at that step), and a single full-width `60 dp` Alpenglow **`Start Navigation · <N> min`** CTA.
  3. **Unified `NavigationScreen` Shell (`LIVE`, `STEP_PREVIEW`, `HIGH_FIDELITY_SIM`) & `showWhenLocked` Mode:** Single unified shell with **no floating top-left SIM capsule**.
     - *`LIVE`:* 2-tier Ferrostar `InstructionsView` turn banner (`Turn Card` + `THEN`), **Chairlift Quiet Mode** (`Unload alert ready` subtitle + unload side/time + terse `"On <LiftName>."` audio), 4 corner glove pads (`Repeat`, `Mute`, `Detour`, `Hold to End`), and right-edge rail (`CRS → N-UP → BASE`, `DAY → AERIAL → NIGHT`, hidden when `showWhenLocked`).
     - *`STEP_PREVIEW` (default preview mode):* 2-tier Turn/Quiet Card with horizontal swipe + flush `48 dp` **Step Control Dock** (`[ ‹ Prev | Step X / N ▾ | Next › ]`), zero GPS/FGS/TTS/wake, `260 ms` camera ease to step maneuver anchor aligned to bearing honoring rail orientation, bottom-left `START NAV` pad, bottom-right `DETOUR` + single-tap Slate Ink `EXIT` pad, and predictive Back to `RoutePreviewSheet`.
     - *`HIGH_FIDELITY_SIM`:* 3-tier top stack (Turn Card + `THEN` strip + flush `48 dp` recessed **Sim Transport Footer** `[ ● SIM 1x ▾ | ⏸ / ▶ | ⏭ Next ]`), 4 corner pads, and predictive Back to `RoutePreviewSheet`.
  4. **Personal `Avoid` + `DETOUR` Flow (`GraphOverlay` separation):** `GraphOverlay` separates `avoidedEntityIds` (Map Style A **Slate Ghost Hatch** + `AVOIDED` pill with `#94A3B8` halo) from `liveHoldEntityIds` (`ON HOLD`) and `liveClosedEntityIds` (Crimson `#D92626` `CLOSED` hatch & badge). Single-tapping `DETOUR`, timeline `Avoid`, or `SelectedFeatureCard` `Avoid` updates `GraphOverlay`, triggers immediate bypass rerouting, speaks `"Avoiding <Name>. Rerouted via <Leg>."`, sends Garmin `AVOID: <Name>` / `Via <Leg> (+Nm)`, and docks `AvoidUndoSnackbar` (`UNDO (5s)`).
  5. **`Settings` (5-Section Utility UI), Watch Preview & Resort Pack Manager:** 5-section `Settings` screen with shared `MalamuteSegmentedControl`: **(1) `Notifications & Watch`** (`Watch Turn Alerts`, collapsible `112 dp` watch bezel preview with `Turn | Unload | Avoid`, `Show Difficulty Symbols` toggle, `Notification & DND Settings`, collapsible watch-generic `Watch setup tips`), **(2) `On-Mountain Controls`** (`Lock-Screen Navigation`, `Bluetooth Media Button`), **(3) `Rider & Units`** (flat `Rider Profile` row + `Metric (m, km) | Imperial (ft, mi)`), **(4) `Maps & Resort Packs`** (embedded `PackManagerSection` capped at 3 visible rows with `"Show all N packs"`, `"Import file"` + `"Sync catalog"`, and `Out-of-Resort World Map` toggle), **(5) `Preview & Desk Testing`** (`Route Preview & Simulation` `Step Preview` | `High-Fidelity Sim`, conditional `Default Speed` `1x | 3x | 5x`, and collapsible `Desk Testing & Custom Feed` with `Replay .gpx Track` always reachable + `Custom Pack Feed URL`), plus an unboxed `Map & Imagery Attribution` footer.
- **Glove & Lock-Screen Safeguards:**
  - Single-tap for `Detour` / `Avoid` (immediate reroute + 5s `AvoidUndoSnackbar`), `Repeat`, `Mute`, `Exit` (in `STEP_PREVIEW`), and right-edge rail toggles (`BASE / N-UP` in Explore; `CRS → N-UP → BASE` and `DAY → AERIAL → NIGHT` in Navigation).
  - Hold-to-confirm (~700ms) for `Hold to End` navigation in `LIVE` and `HIGH_FIDELITY_SIM` to prevent accidental mitten or pocket termination.
  - Map pan/zoom gestures locked when rendered via `showWhenLocked` on the lock screen (glance + oversized corner buttons only).
- **Strict Non-Goals:** No fitness stats, vertical-feet dashboards, top-speed gauges, social feeds, day-tracking summaries, 3D terrain meshes, or offline-bundled satellite imagery / remote TileJSON dependencies.

## Product Principles

1. **Glanceable through goggles in blinding snow:** Contrast, geometric shape redundancy, and bold directional hierarchy take precedence over decorative styling.
2. **Mitten-first ergonomics:** Primary on-mountain actions sit anchored to screen edges/corners at ≥56–64 dp with accidental-tap safeguards on irreversible exits.
3. **Zero non-navigation noise:** Every control and readout directly answers "where am I going, how do I get there, or what is closed?"
4. **Native Android discipline:** Follow Android Material 3 interaction patterns, predictive Back, edge-to-edge window insets, and system theme integration outside the map canvas.
5. **Dual-continent cartographic fidelity:** Difficulty is always communicated by both color and distinct geometric shape (NA shapes or EU numbered discs) so tinted lenses and color-vision deficiencies never cause misreads.

## Accessibility & Inclusion

- **Glare & tinted-lens legibility:** Maintain high foreground/background contrast ratios across all daylight map chrome and nav banners, and never rely on color alone to encode run difficulty (always pair color with NA geometric shape or EU numbered disc + text label).
- **Gloved motor ergonomics:** Primary on-mountain touch targets ≥56–64 dp (exceeding Android's 48 dp minimum) with generous spacing to eliminate adjacent-button mis-taps.
- **System font scaling:** Use `sp` typography and flexible layouts that remain readable under Android font scaling up to 1.3× without clipping critical trail names or distances.
