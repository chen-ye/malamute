---
name: Malamute
description: Offline Android ski-resort turn-by-turn navigation engineered for bright snow glare, tinted goggles, and mittens.
colors:
  alpenglow-primary: "#B81D52"
  alpenglow-night: "#E5457B"
  alpenglow-container: "#FFF1F6"
  alpenglow-container-night: "#381523"
  alpenglow-on-container: "#9E1444"
  alpenglow-on-container-night: "#FFA3C2"
  porcelain-surface: "#FFFFFF"
  porcelain-subbar: "#E8EEF3"
  limestone-snow: "#F2F5F7"
  limestone-hillshade-light: "#E4EAEE"
  limestone-hillshade-deep: "#D4DDE4"
  contour-ink: "#B8C4CE"
  slate-ink: "#111821"
  slate-ink-secondary: "#364152"
  slate-outline: "#DCE3EB"
  night-canvas: "#10151C"
  aerial-bed: "#121922"
  night-surface: "#1A222D"
  night-subbar: "#131A23"
  night-hillshade-light: "#2C3E52"
  night-hillshade-deep: "#06090E"
  night-contour-ink: "#2B3849"
  night-ink: "#F2F5F8"
  night-ink-secondary: "#B8C4D4"
  night-outline: "#2D3948"
  trail-green: "#15844A"
  trail-green-night: "#31C274"
  trail-blue: "#0E63E5"
  trail-blue-night: "#4E9AFF"
  trail-red-eu: "#D92626"
  trail-red-eu-night: "#F25A5A"
  trail-black: "#18202A"
  trail-black-night: "#C4CEDB"
  trail-park-orange: "#E86A17"
  lift-slate: "#4A5968"
  lift-slate-night: "#6B8CAE"
  lift-label-night: "#A8C4E0"
  cliff-umber: "#6E564D"
  cliff-umber-night: "#A87B6C"
  quiet-pill-bg: "#DCE7F2"
  quiet-pill-ink: "#1B3A57"
  avoid-hatch-light: "#E8EEF3"
  avoid-hatch-night: "#94A3B8"
  closure-crimson: "#D92626"
  segmented-thumb-border-day: "#4A5968"
  segmented-thumb-border-night: "#8FA3B8"
  utility-light-bg: "#F4F6F9"
  utility-dark-bg: "#10141A"
  utility-dark-card: "#18202B"
  breadcrumb-teal-day: "#006D75"
  breadcrumb-teal-night: "#1ED4D8"
  breadcrumb-teal-aerial: "#2CE6D8"
typography:
  display:
    fontFamily: "Roboto, system-ui, sans-serif"
    fontSize: "36px"
    fontWeight: 800
    lineHeight: 1.05
    letterSpacing: "-0.025em"
  headline:
    fontFamily: "Roboto, system-ui, sans-serif"
    fontSize: "24px"
    fontWeight: 800
    lineHeight: 1.15
    letterSpacing: "-0.02em"
  title:
    fontFamily: "Roboto, system-ui, sans-serif"
    fontSize: "18px"
    fontWeight: 700
    lineHeight: 1.2
    letterSpacing: "-0.01em"
  body:
    fontFamily: "Roboto, system-ui, sans-serif"
    fontSize: "14px"
    fontWeight: 500
    lineHeight: 1.4
    letterSpacing: "0em"
  label:
    fontFamily: "Roboto, system-ui, sans-serif"
    fontSize: "12px"
    fontWeight: 800
    lineHeight: 1.15
    letterSpacing: "0.03em"
  mono:
    fontFamily: "Roboto Mono, ui-monospace, monospace"
    fontSize: "12px"
    fontWeight: 700
    lineHeight: 1.2
    letterSpacing: "0em"
rounded:
  xs: "4px"
  sm: "8px"
  md: "16px"
  lg: "20px"
  glove: "18px"
  sheet: "28px"
  full: "999px"
spacing:
  xs: "4px"
  sm: "8px"
  md: "12px"
  lg: "16px"
  xl: "24px"
components:
  button-primary:
    backgroundColor: "{colors.alpenglow-primary}"
    textColor: "{colors.porcelain-surface}"
    typography: "{typography.title}"
    rounded: "{rounded.full}"
    height: "60px"
    padding: "0 16px"
  glove-pad-default:
    backgroundColor: "{colors.porcelain-surface}"
    textColor: "{colors.slate-ink}"
    typography: "{typography.label}"
    rounded: "{rounded.glove}"
    height: "64px"
    width: "96px"
    padding: "8px 10px"
  glove-pad-detour:
    backgroundColor: "{colors.alpenglow-container}"
    textColor: "{colors.alpenglow-on-container}"
    typography: "{typography.label}"
    rounded: "{rounded.glove}"
    height: "64px"
    width: "96px"
    padding: "8px 10px"
  glove-pad-end:
    backgroundColor: "{colors.slate-ink}"
    textColor: "{colors.porcelain-surface}"
    typography: "{typography.label}"
    rounded: "{rounded.glove}"
    height: "64px"
    width: "96px"
    padding: "8px 10px"
  glove-pad-start-nav:
    backgroundColor: "{colors.alpenglow-primary}"
    textColor: "{colors.porcelain-surface}"
    typography: "{typography.label}"
    rounded: "{rounded.glove}"
    height: "64px"
    width: "96px"
    padding: "8px 10px"
  base-quiet-pill:
    backgroundColor: "{colors.porcelain-surface}"
    textColor: "{colors.slate-ink}"
    typography: "{typography.body}"
    rounded: "{rounded.full}"
    height: "50px"
    padding: "0 14px"
  avoid-card:
    backgroundColor: "{colors.porcelain-surface}"
    textColor: "{colors.slate-ink}"
    typography: "{typography.body}"
    rounded: "{rounded.lg}"
    padding: "12px 14px"
  turn-banner:
    backgroundColor: "{colors.porcelain-surface}"
    textColor: "{colors.slate-ink}"
    typography: "{typography.display}"
    rounded: "{rounded.lg}"
    padding: "12px 14px"
  turn-banner-next:
    backgroundColor: "{colors.porcelain-subbar}"
    textColor: "{colors.slate-ink-secondary}"
    typography: "{typography.body}"
    rounded: "{rounded.lg}"
    padding: "8px 14px"
  search-pill:
    backgroundColor: "{colors.porcelain-surface}"
    textColor: "{colors.slate-ink}"
    typography: "{typography.body}"
    rounded: "{rounded.full}"
    height: "56px"
    padding: "0 16px"
  route-card-selected:
    backgroundColor: "{colors.alpenglow-container}"
    textColor: "{colors.slate-ink}"
    typography: "{typography.headline}"
    rounded: "{rounded.md}"
    padding: "10px 9px"
  undo-snackbar:
    backgroundColor: "{colors.slate-ink}"
    textColor: "{colors.porcelain-surface}"
    typography: "{typography.body}"
    rounded: "{rounded.md}"
    height: "60px"
    padding: "10px 14px"
---

# Design System: Malamute

## Overview

**Creative North Star: "Dolomiti Alpenglow"**

Malamute is a personal-first offline Android ski-resort wayfinding system inspired by Italian *Tabacco* Dolomites alpine relief cartography paired with floating daylight porcelain instrumentation. Built for Kotlin, Jetpack Compose, MapLibre Native `13.8.0`, and Ferrostar `0.60.0`, every surface is engineered for a rider who keeps their phone in a jacket pocket on helmet Bluetooth audio and pulls it out for three seconds at a windswept trail junction or chairlift in blinding snow glare, wearing thick mittens and tinted goggles.

The system explicitly rejects dark-mode road-navigation clones (which swallow trail contrast in direct sunlight) and generic pastel Material boilerplate (which washes out on snow). Instead, the 2D vector ski map stays airy and edge-to-edge on a cool sculpted Limestone Snow canvas while floating Porcelain White Material 3 cards anchor the top Ferrostar turn banner and four oversized corner glove controls. One committed accent—Tabacco Alpenglow Magenta—owns active route navigation, directional arrows, and primary triggers because it never collides with North American or European trail difficulty ratings (Green, Blue, Red, or Black).

Outside the map and active navigation surfaces, utility screens (Search, Resort Pack Manager, Settings) integrate seamlessly with the Android System Light/Dark theme, while the map canvas defaults to Alpine Daylight with a 1-tap manual rail cycle (`DAY` → `AERIAL` → `NIGHT`) supporting an optional out-of-resort online world basemap (`Out-of-Resort World Map`, enabled by default in `DAY` and `NIGHT`) beneath the offline vector ski layers, an optional Online Aerial View raster underlay (`AERIAL`), and a Storm/Night mode for flat-light or night skiing.

**Key Characteristics:**
- **Zero-collision Alpenglow navigation accent:** Magenta route ribbons and maneuver wells stand unmistakably apart from Green, Blue, EU Red, and Black trail ratings.
- **Floating daylight porcelain chrome:** Pure white elevated plates with deep Slate Ink text achieve `16.8:1` contrast without dark-bar visual fatigue.
- **Mitten-first perimeter ergonomics:** All primary on-mountain controls anchor to screen edges and corners at `56–64 dp`, leaving the central map uncluttered.
- **Dual-continent geometric difficulty redundancy:** Every NA shape (Circle, Square, Diamond, Double-Diamond) and EU numbered piste disc carries a crisp `2 dp` white keyline halo.
- **Strict wayfinding purity:** Zero fitness stats, vertical-feet dashboards, speedometers, or day-tracking telemetry.

### Material 3 Expressive Baseline + Malamute Domain Diff

Malamute adopts **Material 3 Expressive** (Compose BOM `2026.12.00`, `androidx.compose.material3:material3:1.5.0`, `MaterialExpressiveTheme`, `MotionScheme.expressive()`, and M3 Expressive shape scale `extraSmall = 4 dp`, `small = 8 dp`, `medium = 16 dp`, `large = 20 dp`, `extraLarge = 28 dp` with press/toggle shape morphs honoring `reduceMotion`) as its baseline, adding **only** the following domain overrides engineered for snow glare, tinted goggles, and mittens:

- **Dual map / OS theme rule:** Map and Active Navigation screens default to Alpine Daylight with a manual 1-tap `DAY` → `AERIAL` → `NIGHT` rail, while non-map utility screens (`Settings`, `Search`, `PackManagerSheet`, `AvoidedItemsSheet`) follow Android `isSystemInDarkTheme()`.
- **Alpenglow nav-only authority:** Tabacco Alpenglow (`#B81D52` Daylight / `#E5457B` Night & Aerial) is strictly reserved for active route geometry, directional arrows, and primary navigation triggers — never colliding with Green, Blue, EU Red, or Black trail grading.
- **Flat `0 dp` Night surfaces:** Drop shadows are suppressed (`0 dp`) in Night mode in favor of tonal surface stepping (`#10151C` → `#131A23` → `#1A222D`) and crisp `1 dp` `#2D3948` structural borders.
- **`2 dp` keyline halos:** Every map difficulty emblem, trail label, `AVOIDED` pill (`#94A3B8` halo), and `CLOSED` marker carries a `2 dp` keyline halo against hillshade, contours, and goggle tinting.
- **`tnum` (tabular figures):** All dynamic numeric readouts (maneuver distances, ETAs, vertical drops, queue wait presets, contour elevations, and undo countdowns) lock `fontFeatureSettings = "tnum"`.
- **`64×96 dp` corner glove pads (`18 dp` radius):** Tactile edge-anchored squircle controls leaving a `>= 96 dp` clear center map corridor during active navigation.
- **`60×58 dp` map rail tiles (`16 dp` radius):** Right-edge map orientation, lighting, and re-center buttons (`MaterialTheme.shapes.medium`).
- **`700 ms` hold-to-end:** Linear-progress continuous press guard preventing accidental mitten/pocket session termination (`Hold to End`).
- **`5 s` undo (`UNDO (5s)`):** Immediate single-tap `Avoid` / `DETOUR` bypass rerouting paired with a 5-second (`secondsRemaining = 5`) reversible `AvoidUndoSnackbar` (no modal confirmation dialogs).
- **`MAX` ceiling thumb:** `MaxDifficultySegmentedBar` continuous allowed-range backplate (`0..selectedIndex`) + elevated `1.5 dp`-bordered `DifficultyBadge` + `MAX` ceiling thumb (`SegmentedThumbBorderDay` `#4A5968` / `SegmentedThumbBorderNight` `#8FA3B8`).
- **`H1` hollow lift capsules:** `5 dp` `RouteLegRibbonBar` combining `1.25 dp` hollow lift capsules, solid difficulty-colored run capsules (`DOUBLE_BLACK` centered dashed ticks), and `2 dp` centered walk bars.

---

## Colors

The palette separates **navigation authority** (Alpenglow Magenta), **cartographic difficulty semantics** (NA & EU trail ratings), and **terrain/surface neutrals** (Limestone Snow & Porcelain in Daylight; Deep Slate in Storm/Night) so no UI chrome ever competes with trail grading through tinted goggles.

### Primary
- **Tabacco Alpenglow** (`#B81D52` Daylight / `#E5457B` Storm, Night & Aerial): Active route navigation authority (`R3` outer Alpenglow wash framing difficulty-colored segments, plus `R0` solid Alpenglow stripe mode), active lift label ink (`#9E1444` Daylight / `#FFA3C2` Night & Aerial), Ferrostar maneuver arrow well, primary CTAs (`Start Navigation`, `Route here` / `Route anyway`, `Undo`), selected route card border, and active compass lock highlight.
- **Alpenglow Tint Container** (`#FFF1F6` Daylight / `#381523` Storm & Night) with **On-Container Ink** (`#9E1444` Daylight / `#FFA3C2` Storm & Night): Selected route trade-off card fill, muted audio active state, and `DETOUR` corner glove pad surface (with `2 dp` Alpenglow border).

### Secondary (Trail Difficulty, Lifts & Hazards)
- **Trail Green** (`#15844A` Daylight / `#31C274` Night): NA Green Circle (Beginner) and EU Green numbered piste disc.
- **Trail Blue** (`#0E63E5` Daylight / `#4E9AFF` Night): NA Blue Square (Intermediate), EU Blue numbered piste disc, and uphill chairlift progress indicator.
- **EU Red Piste / Official Resort Closure Crimson** (`#D92626` Daylight / `#F25A5A` Night): EU Red numbered piste disc (`14`) and `GraphOverlay` official resort closures (`liveClosedEntityIds`) dashed stroke & `CLOSED` barricade pill. Crimson `CLOSED` hatch and badge styling are **strictly reserved** for `liveClosedEntityIds` (never used for personal rider avoids, which use Slate Ghost Hatch).
- **Personal Avoid Slate Ghost Hatch** (`#E8EEF3` Daylight / `#94A3B8` Night dashes over `#111821` / `#0B1017` backing, `20 dp` Slate Ink `AVOIDED` pill with `#94A3B8` halo): `GraphOverlay` personal avoid state (`avoidedEntityIds`), visually separated from official resort `CLOSED` (`liveClosedEntityIds`) and temporary `ON HOLD` (`liveHoldEntityIds`).
- **Trail Black** (`#18202A` Daylight / `#F1F5F9` with `#0B1017` casing on Night map; `#141B24` with `#FFFFFF` casing on Aerial map; `#C4CEDB` Night UI emblem): NA Black / Double-Black Diamond (double-black lines add an inner dashed highlight: `#FFFFFF` in Daylight and Aerial over dark strokes, `#0B1017` dark slate ticks in Night over `#F1F5F9` so double-black dashes never share `#F59E0B` amber with `runs-lit-glow`) and EU Black numbered piste disc.
- **Terrain Park Orange** (`#E86A17` Daylight & Night / `#FF8533` Aerial): NA Freestyle / Terrain Park oval emblem.
- **Lift Cable Slate & Steel** (`#4A5968` Daylight / `#6B8CAE` cool steel-blue Night lines with `#A8C4E0` Night lift label ink / `#E8EEF5` & `#7DD3FC` over `#0B1017` casing Aerial; `#4A5968` Day / `#7EA0C4` `LiftHollowNight` Night for `H1` hollow lift capsules in `RouteLegRibbonBar`, paired with `#64748B` `RibbonWalkDay` / `#8FA3B8` `RibbonWalkNight` for `2 dp` centered walk ribbons): Differentiated uphill lifts — solid thicker rail for gondolas/cable cars/mixed lifts, dashed lines for chairlifts, lighter narrow dashes for surface tows — plus directional uphill chevrons.
- **Cliff Rock-Umber** (`#6E564D` Daylight / `#A87B6C` Night / `#F8FAFC` over `#0B1017` casing Aerial): Scarp lines and cliff teeth, intentionally separated in hue from lift steel/slate ink.
- **Chairlift Quiet Pill** (`#DCE7F2` fill / `#1B3A57` text in Daylight; `#1E3247` / `#9EC5EB` in Night): Calm status badge during uphill lift rides (replaced by the Alpenglow **`LAP`** pill badge when riding in **Guided Lift Loop** mode).
- **Alpine Glacier Teal (`BreadcrumbTeal`)** (`#006D75` Daylight w/ `#FFFFFF` halo; `#1ED4D8` Night & `#2CE6D8` Aerial w/ `#0B1017` halo): Dedicated location-breadcrumb cased thread and dotted beads strictly above `lifts-arrows` and below `closed-edges-*` / `active-route-*` / map labels, stepping down across 4 recency age buckets (`1.00f`/`0.84f`/`0.68f`/`0.52f` beads, `0.55f`/`0.45f`/`0.36f`/`0.28f` thread) and `0.72×` behind active routes when `dimOffRouteTrails` is on so Alpenglow navigation always retains visual primacy.

### Neutral (Map Terrain & Chrome)
- **Limestone Snow Canvas** (`#F2F5F7` Daylight / `#10151C` Night / `#121922` Aerial neutral bed): Base 2D map background engineered to avoid pure `#FFFFFF` specular washout against floating porcelain cards, and to serve as a calm offline fallback bed beneath Online Aerial tiles.
- **Limestone Hillshade Ramp** (`#FFFFFF` highlight / `#B4C4D4` shadow / `#7E94AA` accent Daylight; `#2C3E52` highlight / `#06090E` shadow / `#0A1018` accent Night): Directional GPU hillshade facets modeling ridge relief from `z8` through `z17+` active navigation without obscuring runs.
- **Contour Hairline Ink** (`#B8C4CE` Daylight / `#2B3849` Night / `#E2E8F0` translucent Aerial): Pre-baked 50 m major contours (from z12) and 10 m minor contours (ramped from z13.2+) with elevation labels.
- **Porcelain Surface** (`#FFFFFF` Daylight / `#1A222D` Night): Floating Ferrostar turn banner, Explore search pill, `Base · <shortLotName>` quiet corner capsule (`0.96f` opacity + `1 dp` hairline / `#1A222D` + `1 dp` `#2D3948` Night), `SelectedFeatureCard`, route bottom sheet, and standard corner glove pads (`96%` opacity allowed on floating map pads to keep contours gently perceptible at edges).
- **Glacier Mist Sub-Bar** (`#E8EEF3` Daylight / `#131A23` Night): Docked `THEN` next-step strip under the turn banner, flush `48 dp` `Step Control Dock` / `Sim Transport Footer` in `STEP_PREVIEW` / `HIGH_FIDELITY_SIM`, unselected queue wait pills, and subtle recessed dividers.
- **Slate Ink** (`#111821` Daylight / `#F2F5F8` Night) & **Secondary Slate** (`#364152` Daylight / `#B8C4D4` Night): Primary high-contrast typography (`16.8:1` on Porcelain), `HOLD TO END` and Step Preview `EXIT` pad backgrounds, `AvoidUndoSnackbar` surface, `N avoided` management pill, `AVOIDED` map badge, and lock-screen status pill.
- **Structural Outline** (`#DCE3EB` Daylight / `#2D3948` Night): Unselected route cards, neutral outlined `Avoid` / `Stop avoiding` buttons, utility list borders, and Night-mode elevated card keylines.
- **Android OS Utility Grounds** (`#F4F6F9` Light / `#10141A` Dark canvas with `#FFFFFF` / `#18202B` cards): Applied strictly to non-map screens (Search overlay, Resort Pack Manager, Settings, Avoided Items sheet) following `isSystemInDarkTheme()`.

### Named Rules
- **The Non-Collision Accent Rule.** Never use Trail Green, Trail Blue, or Trail Red as the active navigation route color or primary button accent; Alpenglow Magenta (`#B81D52` / `#E5457B`) is reserved exclusively for navigation authority so every trail rating remains unambiguous at a glance.
- **The Dual-Theme Boundary Rule.** Map and Active Navigation screens default to Alpine Daylight regardless of Android's system dark mode, switching to Online Aerial View or Storm/Night only via the explicit manual map-theme rail cycle (`DAY` → `AERIAL` → `NIGHT`). Utility screens outside the map always honor Android's system Light/Dark theme.
- **The Keyline Halo Rule.** Every difficulty icon, trail label, `AVOIDED` pill (`#94A3B8` halo), and `CLOSED` marker placed over the 2D map or inside a colored container carries a crisp `2 dp` keyline halo so symbols never bleed into contours, hillshade, or tinted goggle filters.
- **The Personal-vs-Resort Closure Rule.** `GraphOverlay` maintains separate `avoidedEntityIds` (Slate Ghost Hatch + `AVOIDED`), `liveHoldEntityIds` (`ON HOLD`), and `liveClosedEntityIds` (Crimson `#D92626` `CLOSED` hatch & badge). Never style a personal rider avoid with Crimson `CLOSED` badges or `⛔` emoji.

---

## Typography

**Primary UI & Navigation Font:** `Roboto` (Android native variable system stack / `Roboto Flex` where available)
**UI Metadata Monospace:** `Roboto Mono` (Compose UI only, strictly for pasted GPS coordinates and pack version/size metadata — never as decorative styling)
**MapLibre Bundled Glyph Fontstacks (`assets/glyphs/`):** `Roboto Regular`, `Roboto Medium`, `Roboto Bold` only (do NOT reference unbundled `Roboto Mono` in MapLibre `text-font`; contour elevations on the map use `Roboto Medium`)

**Character:** Engineered Android native legibility. Hierarchy is driven by bold weight jumps (`800` vs `500`), disciplined scale contrast, and strict `tnum` (tabular figures) so countdown distances, vertical drop figures, and shifting Queue Wait ETAs never jitter horizontally.

### Hierarchy
- **Display — Monumental Distance** (`800` ExtraBold, `32 sp` standard / boosted `36 sp` on `showWhenLocked`, line-height `1.05`, tracking `-0.025em`, `fontFeatureSettings = "tnum"`): Primary maneuver distance (`120 m`, `390 ft`) inside the Ferrostar `InstructionsView` banner.
- **Headline — Route ETA & Screen Title** (`800` ExtraBold, `22–24 sp`, line-height `1.15`, tracking `-0.02em`, `tnum`): Route trade-off card ETA readouts (`14m`, `19m`) and utility screen headers (`Offline Resort Packs`, `Settings`).
- **Title — Trail Name & Primary CTA** (`700–800` Bold, `18–20 sp` trail name / `16 sp` CTA, line-height `1.2`, tracking `-0.01em`): Active trail/lift name (`Meadowlark`, `Piste 14 · Belvédère`), `Start Navigation · <N> min`, and Search overlay's `QuickDestinationCard` (`Back to Base / Car`). Single-line ellipsized only after reserving full width for the leading difficulty emblem.
- **Body — Next Step & Sheet Metadata** (`500–600` Medium, `14 sp`, line-height `1.4`, `tnum`): `THEN ↖ Panorama Express (6-Pack)`, `Base · <shortLotName>`, search hints, `AvoidUndoSnackbar` copy, and pack metadata.
- **Label — Glove Pads & Micro-Badges** (`800` ExtraBold, `11–12 sp`, uppercase, line-height `1.15`, tracking `+0.03em`): Corner glove button labels (`REPEAT`, `MUTE`, `DETOUR`, `HOLD TO END`, `START NAV`, `EXIT`), `TURN RIGHT` action qualifier, `QUIET MODE`, `AVOIDED`, `ON HOLD`, `CLOSED`, `SIM 1x`, `LOCK SCREEN · MAP PAN LOCKED`, and `MAX`.
- **Mono — Coordinates & Pack Metadata** (`700` Bold, `11–12 sp`, line-height `1.2`, `tnum`): Pasted GPS coordinates (`50.1163, -122.9574`) and pack file sizes (`18.4 MB`) in Compose UI (`Roboto Medium` handles `2450m` contour elevation labels inside MapLibre).

### Named Rules
- **The Tabular Stability Rule.** Every dynamic numeric readout (maneuver distance, ETA, lift count, vertical drop, queue wait minutes, and 5-second `UNDO (5s)` countdown) MUST set `fontFeatureSettings = "tnum"` and sit in a fixed-width slot so live updates never cause layout shift.
- **The 1.3× Font-Scale Survival Rule.** All UI text uses `sp` units. Corner glove pads, `SelectedFeatureCard` actions (`Stop avoiding` abbreviates cleanly to `Allow` at `1.3×`), and route trade-off cards must scale gracefully up to Android `font_scale = 1.3` without clipping the trail difficulty emblem, distance number, or action verb (allow `maxLines = 2` on trail names inside the Ferrostar banner when `fontScale >= 1.2f`).

---

## Layout

Malamute uses an edge-to-edge full-bleed Android Material 3 spatial model (`enableEdgeToEdge()`, `WindowInsets.safeDrawing`) built on an **`8 dp` primary grid** (`4 dp` micro-step) with **`12 dp` outer screen margins** on floating map overlays and **`16 dp` internal margins** on bottom sheets and utility screens.

### Touch Target Floors (Glove Ergonomics)
| Control Class | Minimum Size | Spacing Gap | Examples |
|---|---|---|---|
| **Corner Glove Action Pads** | `64 dp` height × `96 dp` min width | `12 dp` vertical stack gap; `>= 96 dp` clear center map gap | `Repeat`, `Mute`, `Detour`, `Hold to End`, `Start Nav`, `Exit` |
| **Primary Navigation CTAs** | `60 dp` height × full width (`-24 dp` horizontal margin) | `12 dp` above gesture bar inset | `Start Navigation · <N> min` |
| **Floating Map Controls, Capsules & Search** | `60 × 58 dp` rail buttons; `56 dp` search bar; `50 dp` (`48 dp+`) Base capsule | `12 dp` between rail controls | `BASE / N-UP`, `CRS → N-UP → BASE`, `DAY → AERIAL → NIGHT`, `Search`, `Base · <shortLotName>` |
| **Secondary Interactive Chips, Docks & Timeline Pills** | `48 dp` touch envelope (`34–40 dp` visual pill; `48 dp` flush docks) | `8 dp` minimum gap | Resort pack chip, `N avoided` pill, `Preview` / `● Sim` pill, `Avoid` timeline pill, `Step Control Dock`, `Sim Transport Footer`, Queue Wait presets |

### Screen-by-Screen Spatial Blueprints

#### 1. Explore / Home Map Screen
- **Full-Bleed Layer:** MapLibre 2D vector ski map (Base-Down default when terrain relief is present, with 1-tap `BASE / N-UP` toggle), foreground `GPS_PROVIDER` + `LocationJumpGuard` + `RiderMotionTracker` lift-vector origin resolution (plus opt-in Pocket Mode FGS `PASSIVE_POCKET` posting a static silent shade notification with 1-tap `Stop`), and the `BreadcrumbTeal` cased thread + bead breadcrumb layer (`0.72×` behind active routes). Tapping any trail, lift, bowl, or POI icon/label (`pois-labels`, `pois-secondary-labels`, `peaks-labels`, `pois-utility-icons` prioritized before `Bowl`/`Pin`) spawns **`SelectedFeatureCard` (`CardA`)** in the exclusive bottom slot (dismissible via predictive Back).
- **Top Safe-Area Stack (`statusBarsPadding() + 8 dp`):**
  1. Floating Porcelain **Search Pill** (`56 dp` height, `28 dp` radius): search icon + `"Search lifts, runs, lodges, restrooms, GPS..."`. Tapping opens the OS-themed full-height Search & Quick Destination overlay (`isAppearanceLightStatusBars = !isDark`): `QuickDestinationCard` **`Back to Base / Car`** + **`Pick Pin on Map`**, contextual M3 Expressive **`LazyRow` quick-filter chips** (`Restrooms`, `Food & Lodges`, `Patrol & Aid`, `Parking`, `Shuttle`, `Tickets & Shop`, hiding 0-match filters, clearing stale text on chip tap, `Role.Checkbox` + `ToggleableState`, `48 dp` touch envelope / `36 dp` pill morphing `12 dp → 18 dp`), Hybrid lodge-consolidated search (blank browse excludes Tier 3 / unnamed / colocated children, orders **`Lifts` → `Lodges & Landmarks` → `Runs & Bowls`**, and displays truthful section counts; category chips & pure synonym queries return consolidated parent lodges/dining with M3 Expressive `8 dp` semantic capability chips carrying `14 dp` leading icons + standalone non-colocated utilities nearest-first with `'Standalone · <dist> · <ele>'` and tabular distance + elevation; explicit typed queries match colocated sub-venues strictly on own name/category as `<Category> · inside <Lodge>`), and `Locale.US` pasted GPS Coordinates.
  2. **Status & Avoid Chip Row** (`8 dp` below search): left-aligned **Resort Pack Pill** (`● Whistler`, capped cleanly at `220 dp` so Row 2 stays balanced) + **`M1` Active Avoids Pill** (zero extra UI when empty; when `avoidedEntityIds` is non-empty, appends a Slate Ink **`N avoided`** pill that opens the **`Avoided This Session`** management sheet with per-item **`Allow`** and **`Clear all`** actions), paired with the right-aligned `[⚙]` **Settings** button (all pills evenly sized at `38 dp` visual height inside `48 dp` touch envelopes).
- **Right-Edge Floating Control Rail (`top = 136 dp`, `end = 12 dp`):** Stacked `60 × 58 dp` Porcelain controls (`16 dp` `MaterialTheme.shapes.medium` radius, `12 dp` gap): **Orientation Toggle** (`BASE` / `N-UP`) and **Manual Map Lighting & View Cycle** (`DAY` → `AERIAL` → `NIGHT`), plus optional **Re-Center GPS** appearing only when the user pans away from their live location.
- **Strict Exclusive Explore Bottom Slot (`navigationBarsPadding() + 12 dp`):**
  - **Default Idle State — `Base 1A` Quiet Corner Capsule (`Alignment.BottomEnd`):** Compact `50 dp` (`48 dp+` min height) capsule (`96%` Porcelain + `1 dp` hairline in Daylight; `#1A222D` + `1 dp` `#2D3948` in Night) showing `Base · <shortLotName>` + live ETA pill (`14m`). Single tap routes straight to the saved base/lot destination without blocking the lower map.
  - **Pinned Feature State — `SelectedFeatureCard` (`CardA`):** Exclusively replaces the `Base 1A` quiet capsule when a trail, lift, bowl, POI, or bare map pin is tapped (dismissed with Android predictive Back). Clean multi-row card showing:
    - Leading emblem: trail/bowl `DifficultyBadge`, `ms_gondola_lift` for lifts, `SkiPoiIcon` (`R.drawable.ms_home` 1:1 on `lodge`/`alpine_hut`/`chalet`, crimson-tinted `#C81E1E` / `#FCA5A5` icon well on `patrol`/`first_aid`, and Material Symbols Outlined vectors across all 16 canonical POI categories), or Alpenglow pin icon.
    - Title + subtitle (formatted category / `"inside <ParentLodge>"` + unit-aware elevation for POIs, `"<Tier> · Bowl / Area"` for bowls, or `"Pinned Location"` + `labelSmall` `Roboto Mono` coordinates for bare pins), optional status badge (`AVOIDED` / `ON HOLD` / `CLOSED`; hidden for POIs/pins).
    - **Row 2 enrichment:** passive `8 dp` (`padding(horizontal = 8.dp, vertical = 4.dp)`) **Run/Bowl attribute chips** (`Gladed`, `Moguls` with `ms_moguls` 1:1, `Lit`); **Lodge/POI semantic capability chips** (`max 5` + `+N` in `SelectedFeatureCard` / `max 3` + `+N` in Search rows, carrying `14 dp` leading icons and semantic tints for `Restrooms` glacier blue `#EBF2F8`/`#1A2B3C`, `Dining`/`Cafe`/`Bar` warm cedar `#FDF2EA`/`#331F14`, `Ski Patrol`/`First Aid` crimson `#FEF2F2`/`#3B1518`, and neutral slate services, sorted by urgency) + optional `"Inside: ..."` hosted-venues line (`Restrooms` chip on standalone non-toilet POIs with `hasToilets`); or a recessed `12 dp` **offline `Pin` DEM instrument strip** (`ELEV`, `SLOPE`, `ASPECT` formatted as `N · 345°` via Horn's 3×3 kernel on `terrain_dem.mbtiles`, honoring `UnitSystem` and adapting 3-col `< 1.1f` → balanced 2-row `ELEV | ASPECT` + horizontal divider + full-width `SLOPE` grid at `>= 1.1f` on `360 dp` with TalkBack semantics).
    - Bottom action row: neutral outlined **`Avoid`** / **`Stop avoiding`** (`Allow` at `1.3×` font scale, or disabled **`Closed by resort`** when in `liveClosedEntityIds`) + solid Alpenglow **`Route here`** (**`Route anyway`** if avoided or on hold) on runs/bowls, **`Route to Lift`** (`Route anyway`) + **`Lap Lift`** (`Loop` icon, Alpenglow Container, disabled when `liveClosedEntityIds`) stacked above full-width **`Avoid`** on lifts, or full-width **`Route here`** CTA for POIs and pins.
  - **Post-Avoid State — `AvoidUndoSnackbar`:** Exclusively occupies the bottom slot for 5 seconds after avoiding a feature (`Avoiding <Name>` / `Rerouted via <Leg> (+Nm)` + **`UNDO (5s)`**), replacing the Base capsule while active.

#### 2. Route Preview & Trade-Off Sheet (Proto C)
- **Top Floating Bar (`statusBarsPadding() + 8 dp`):** Pure Porcelain Destination pill (`56 dp` minHeight, `CircleShape`, matching Explore's Search Pill) with Android system Back arrow, `20 dp` destination icon (`DestinationBadgeMeta`: Material Symbols Outlined POI category icon, `DifficultyBadge`, `ms_gondola_lift` icon, base car icon, pin, or coordinates), and destination title (`Base Lodge · Lot B`) — zero right-hand rider pill — plus, on lift destinations, a Top Row 2 compact **`Route to Lift` | `Lap Lift`** segmented toggle alongside the right-edge `BASE`/`N-UP` and `DAY`/`AERIAL`/`NIGHT` rail.
- **Visible Upper Map (~45% viewport):** Auto-framed to display all candidate routes simultaneously — selected route rendered via **`R3`** Alpenglow-haloed difficulty segments (or toggleable **`R0`** solid Alpenglow stripe with `11 dp` casing), `L1` inline route-priority labels, and `Q3` gentle `~55–60%` off-route trail quieting; unselected alternate routes render as solid plum-slate lines (`4.2 dp`, `#7B6674` Day / `#9E8898` Night / `#C4B0BE` Aerial at `0.78f`) over cased tracks (`7.2 dp`, `#FFFFFF` Day `0.78f` / `#0B1017` Night & Aerial `0.80f`) so they never mimic dashed chairlifts.
- **Docked Material 3 Expressive Bottom Sheet (`28 dp` top corners, `navigationBarsPadding()`):**
  1. Standard Material 3 drag handle (`32 × 4 dp`).
  2. **`M1` Active Avoids Banner (conditional):** Zero extra UI when empty; when non-empty, renders a `48 dp` minHeight (`16 dp` `MaterialTheme.shapes.medium` shape) banner above `MAX + [Tune]` reading **`Avoiding N run(s)/lift(s) · Manage`** (`"Manage"` tinted with `alpenglowOnContainer` `#9E1444` / `#FFA3C2`; tapping opens the `'Avoided This Session'` sheet).
  3. **1-Row `52 dp` `MaxDifficultySegmentedBar` (`weight(1f)`) + `8 dp` + `52×52 dp` `[Tune]` Button (`IntrinsicSize.Max`):**
     - `MaxDifficultySegmentedBar` renders all selectable tiers (`4` NA / `5` EU, strictly `52 dp` minHeight and `>= 52×52 dp` on `360 dp` phones at `1.0x`/`1.3x` font scales) inside a `16 dp` outer track (`1 dp` full-opacity `SlateOutline`/`NightOutline` border, `4 dp` horizontal + vertical insets) with a `12 dp` continuous allowed-range backplate across `0..selectedIndex`, `0.30f` alpha on excluded tiers, and an elevated `12 dp` active ceiling thumb (`PorcelainSurface` + `1.5 dp` `SegmentedThumbBorderDay` `#4A5968` + `1.5 dp` shadow in Day / `PillBgNight` + `1.5 dp` `SegmentedThumbBorderNight` `#8FA3B8` + `0 dp` shadow in Night) holding the `18 dp` `DifficultyBadge` directly above `11 sp` ExtraBold **`MAX`**.
     - `[Tune]` (`52×52 dp`, `.fillMaxHeight()`) applies an M3 Expressive toggle morph (`animateDpAsState` honoring `reduceMotion`: `16 dp` idle → `26 dp` `CircleShape` expanded, `12 dp` pressed), switching to Alpenglow Container + `1.5 dp` border when expanded and displaying an `8 dp` Alpenglow dot (`top = 6 dp, end = 6 dp` with `2 dp` keyline halo) when collapsed and `hasActiveRoutingRules` (`avoidCatwalks || avoidSurfaceLifts || avoidMoguls || avoidGlades || riderType == SNOWBOARDER`), hiding the dot while expanded.
  4. **Inline Expandable `Routing Tray` (`AnimatedVisibility`, `180 ms` expand + fade, `216 dp` baseline height at `1.0×`/`1.3×` via `48 dp` minHeight rows with zero toggle-induced shift):** `20 dp` (`MaterialTheme.shapes.large`) container with `start = 8 dp, end = 8 dp, top = 8 dp, bottom = 0 dp` padding and `8 dp` inner control gaps (`20 - 8 = 12 dp` concentricity), expanding directly below `MAX + [Tune]` (mutually exclusive with `Route steps` and inline `Lift Wait`; collapsed first on system Predictive Back). Hosts compact `[ Skier | Snowboarder ]` preset (`applyPreset` preserves `avoidMoguls` & `avoidGlades`), `2×2` `48 dp` start-aligned toggle chips (**`Avoid Flats`**, **`Avoid T-Bars`**, **`Avoid Moguls`**, **`Avoid Glades`** with `padding(start = 10.dp, top = 8.dp, end = 8.dp, bottom = 8.dp)`, `6 dp` gap, fixed `16 dp` leading indicator slot — check icon when checked, `1.5 dp` `RoundedCornerShape(4.dp)` checkbox outline at `0.58f` Daylight / `0.45f` Night `onSurfaceVariant` when unchecked — constant `SemiBold` `12.5 sp` `maxLines = 1` labels, and `12 dp → 24 dp` `CircleShape` corner morph via `animateDpAsState` honoring `reduceMotion`), and a `48 dp` minHeight footer bar (`padding(start = 6.dp)`) pairing compact 1-line status copy (`"Skier defaults"` / `"Snowboarder defaults"` / `"Customised"` / `"Customised · 1 rule"` / `"Customised · N rules"`, `maxLines = 1`, `softWrap = false`, `tnum`) with a reserved `48×48 dp` **`Reset`** slot (`alpha = 0f`, disabled, and `clearAndSetSemantics { hideFromAccessibility() }` when `!isCustomisedFromPreset`; fading in over `120 ms` or instant `snap()` when `reduceMotion`).
  5. **Up to 3 Deduplicated Trade-Off Route Cards via Unified `RouteTradeOffCard(..., columnCount = routes.size)` (or Actionable `No route available` Card):** Semantic route deduplication across *Fastest*, *Easier*, and *Fewest Lifts / No Flats* into 1-, 2-, or 3-column `equal 1fr` grid (`IntrinsicSize.Max` + `Arrangement.SpaceBetween`) with bulleted combined titles (`"Fastest\u00A0• No\u00A0Flats"`, `"Fastest\u00A0• Fewest\u00A0Lifts"`, `"Fastest\u00A0• Easier"`, `"Easier\u00A0• No\u00A0Flats"` in canonical `RouteTradeOff` order using SansSerif `12 sp` ExtraBold with `13.5 sp` line-height, `0 em` tracking, `maxLines = 2`, `Alignment.Top` row + `18 dp` min-height `CenterStart` wrapper reserving 2-line title height in `>= 2` columns at `fontScale >= 1.2f`; or `"Best overall"` when all three match):
     - **Fastest** (min total time given selected Queue Wait)
     - **Easier** (lowest max difficulty available)
     - **No Flats / Fewest Lifts** (*Snowboard-Friendly* — minimizes cat-tracks and lifts)
     - **Unified `RouteTradeOffCard` (`16 dp` `MaterialTheme.shapes.medium`, `defaultMinSize(minHeight = 128.dp)`, `vertical = 10 dp`, `horizontal = 12 / 10 / 9 dp` for `1 / 2 / 3` columns):** `2 dp` `AlpenglowPrimary`/`Night` border when selected; uniform **`1 dp`** `SlateOutline`/`NightOutline` border when unselected (Day & Night). Non-clickable status `Surface` when `columnCount == 1` with single middot metadata line; `.selectableGroup()` + `Role.RadioButton` with two-line metadata when `columnCount >= 2`. Each card displays: Trade-off title + top-right `18 dp` `DifficultyBadge`, left-aligned tabular ETA (`20 sp` / `23 sp` lh when `fontScale >= 1.2f`, else `22 sp` / `25 sp` lh across 1–3 columns), `11.5 sp` Medium (`14.5 sp` lh `tnum`, `11 sp` / `14 sp` lh in `3` columns) lift count + distance + vertical drop (respecting Metric/Imperial toggle), and `Spacer(6 dp)` + **`H1` `5 dp` leg-sequence ribbon** (`2.5 dp` radius, `3 dp` gap / `2.5 dp` when `>= 5` segments, `1.25 dp` hollow lift capsule in `LiftSlate` Day / `LiftHollowNight` Night, solid difficulty fill for runs with centered `1.5 dp` `3 dp`/`3 dp` dashed ticks in `#FFFFFF` Day / `#10151C` Night on `DOUBLE_BLACK`, centered `2 dp` walk bar in `RibbonWalkDay`/`Night`, and TalkBack summary semantics).
     - When `routes.isEmpty()`, renders a `128 dp` minHeight `No route available` `Surface` pairing `SkiRouter`'s truthful `failureReason` with a `48 dp` recovery CTA (`"Raise cap to <MaxTier>"`, `"Manage avoids"`, or `"Adjust routing rules"`).
  6. **Demoted Self-Hiding `Assumed lift wait` Footnote:** Renders a quiet `48 dp`-touch footnote (`"Assumed lift wait: Normal (5m) ▾"`) beneath the trade-off cards ONLY when `routes.any { it.liftCount > 0 }` and `!hasLiveLiftWaitData` (`0 dp` on 0-lift routes); tapping expands compact `MalamuteSegmentedControl` (`Quiet 2m | Normal 5m | Busy 12m`, `48 dp` minHeight, `12 dp` outer / `8 dp` thumb) and collapses `Route steps` / `Routing Tray`.
  7. **Expandable 2-Tier Route-Step Timeline:** Geometry-only curve bends along a continuous trail are coalesced into single **Tier-1 primary steps** (with synthetic connectors like `snap:*` / `walk:*` excluded from competing-fork checks so minor merges never fragment a run). Real trail/lift diverge points are surfaced as **subordinate Tier-2 timeline steps** tucked beneath their parent step, listing the diverging branch names in secondary text.
     - **Header Row & `Preview` / `● Sim` Trigger:** `Row` uses `IntrinsicSize.Max`, both pills fill height (`48 dp` minHeight, `16 dp` `MaterialTheme.shapes.medium`, `1 dp` `SlateOutline`/`NightOutline` border), and the `RouteTimelineStepList` drawer uses `16 dp` corners. Tapping any expanded timeline step launches Preview or Sim directly at that step.
     - **Per-Step Avoid Action:** Timeline rows expose a neutral outlined **`Avoid`** tonal pill (`34 dp` visual height inside a `48 dp` touch target, `AltRoute` icon + `Avoid`).
  8. Single full-width `60 dp` Alpenglow Magenta **`Start Navigation · <N> min`** (or **`Start Lap · <N> min`** in Lap Mode) CTA (`CircleShape` morphing to `16 dp` on press, `contentColor = MaterialTheme.colorScheme.onPrimary`: `#FFFFFF` Day / `#10151C` Night for `4.77:1` AA Night contrast).

#### 3. Unified `NavigationScreen` Shell (`LIVE`, `STEP_PREVIEW`, `HIGH_FIDELITY_SIM`)
All three navigation states share one unified `NavigationScreen` layout shell with **NO floating top-left SIM capsule**.
- **3a. `LIVE` (Active Downhill Navigation):**
  - **Top Ferrostar `InstructionsView` Floating Stack (2 tiers, `statusBarsPadding() + 8 dp`, `12 dp` horizontal margins):**
    - Upper **Porcelain Turn Card** (`20 dp` top radius): Left `56 × 56 dp` Alpenglow Magenta maneuver icon well (`14 dp` radius, pure white vector arrow) + right content column (`32 sp` distance + uppercase direction word `TURN RIGHT` on row 1 with optional Alpenglow **`LAP`** badge on the trailing end in **Guided Lift Loop** mode; `22 dp` NA/EU difficulty emblem + `18–20 sp` trail name on row 2; plus optional diverging-branch subtitle or, for `6 s` after an intra-pod alternate run reroute when no diverging-branch text is shown, the silent **Quiet Line Switch** caption `"Line updated · back to <Lift>"`).
    - Lower **Glacier Mist `THEN` Sub-Bar** (`0 dp` top / `20 dp` bottom radius, flush against upper card): `THEN ↖` in Alpenglow Magenta + next trail/lift name + right-aligned leg ETA (`4 min`).
  - **Right-Edge Control Rail (`end = 12 dp` below banner):** Stacked `60 × 58 dp` controls (`16 dp` `MaterialTheme.shapes.medium` radius, `12 dp` gap): **3-Mode Orientation Cycle** (`CRS` → `N-UP` → `BASE`), **3-Mode Lighting & View Rail** (`DAY` → `AERIAL` → `NIGHT`, hidden in `showWhenLocked`), and optional **Re-Center** (`CENTER`) when panned away.
  - **Bottom 4 Oversized Corner Glove Anchors (`navigationBarsPadding() + 12 dp`, `12 dp` side margins):**
    - **Bottom-Left Column** (Audio controls, safe single-tap): **`REPEAT`** (re-speaks live distance/unload prompt) stacked `12 dp` above **`MUTE`** (silent + haptic screen toggle; Alpenglow tint & strikethrough speaker when muted).
    - **Bottom-Right Column** (Route/session controls): **`DETOUR`** (`AltRoute` icon, Alpenglow Container + `2 dp` border; single-tap personal avoid & reroute) stacked `12 dp` above **`HOLD TO END`** (Slate Ink pad with `5 dp` full-width bottom hold track requiring a `700 ms` continuous press to prevent accidental pocket/mitten termination; short tap shows transient hint `"Hold 0.7s to end navigation"` or `"Hold 0.7s to end lap"`).
    - Central gap (`>= 96 dp` wide) between the two stacks remains completely open so the rider's Course-Up position puck and oncoming junction remain unobstructed.
- **3b. `STEP_PREVIEW` (Interactive Static Step Walkthrough — Default Preview Mode):**
  - **Top 2-Tier Interactive Card:** Turn Card or Quiet Card supporting horizontal swipe between steps + flush **`48 dp` Step Control Dock** (`[ ‹ Prev | Step X / N ▾ | Next › ]`, `0 dp` top / `20 dp` bottom radius).
  - **Zero Background Overhead:** Zero GPS tracking, zero Foreground Service (FGS), zero TTS voice, and zero wake lock. Each step change triggers a smooth **`260 ms` camera ease** to the step's maneuver anchor aligned to the step bearing while honoring the active right-rail orientation (`CRS` / `N-UP` / `BASE`).
  - **Corner Glove Pads & Back:** Bottom-Left **`START NAV`** (or `Loop` + **`START LAP`** in Lap Mode) pad (commits directly into `LIVE` navigation); Bottom-Right **`DETOUR`** pad + single-tap Slate Ink **`EXIT`** pad (plus Android predictive Back returning to `RoutePreviewSheet`).
- **3c. `HIGH_FIDELITY_SIM` (Simulated GPS & Voice Replay):**
  - **Top 3-Tier Stack:** Turn Card + `THEN` strip + flush **`48 dp` recessed Sim Transport Footer** (`[ ● SIM 1x ▾ | ⏸ / ▶ | ⏭ Next ]`) — never rendered as a floating top-left SIM capsule.
  - **Corner Glove Pads & Back:** Same 4 corner pads (`REPEAT`/`MUTE`, `DETOUR`/`HOLD TO END`) + Android predictive Back returning cleanly to `RoutePreviewSheet`.
- **3d. Chairlift Quiet Mode (Riding Uphill):**
  - Automatically replaces the urgent maneuver banner when GPS or simulation snaps onto an uphill lift edge (and displays as Quiet Card on lift steps in `STEP_PREVIEW`).
  - Renders a single calm **Porcelain Uphill Card** (`20 dp` all corners, or docked above `48 dp` Step/Sim footer): chairlift icon, lift name (`Panorama Express (6-Pack)`), `QUIET MODE` Glacier Blue pill (or Alpenglow **`LAP`** badge in Lap Mode), subtle status caption (**`Unload alert ready`**, or in Lap Mode **`Quiet mode · Unload alert ready`** on the lapped lift / **`Quiet mode · Returning to <Lift>`** on connector lifts), `6 dp` horizontal progress bar (`Trail Blue` fill), and a clear bottom preparation line resolved from the true downstream non-`WALK` step (`UNLOAD LEFT → Meadowlark` or `Toward Roger's Ridge`, never leaking the lapped lift's own name) with right-aligned remaining ride time (`~4 min`).
- **3e. `showWhenLocked` Lock-Screen Mode:**
  - Displays a compact Slate Ink **`LOCK SCREEN · MAP PAN LOCKED`** pill centered above the Ferrostar banner.
  - Boosts the primary maneuver distance from `32 sp` → **`36 sp`** for instant 1-second glance readability.
  - Disables MapLibre pan, rotate, and pinch-zoom gestures to prevent pocket or mitten drift (any drag attempt triggers a subtle center toast `"Unlock phone to pan map"`).
  - Keeps only the orientation cycle toggle (`CRS` → `N-UP` → `BASE`) and 4 corner glove pads active (`REPEAT`/`MUTE`, `DETOUR`/`HOLD TO END`), with `700 ms Hold to End` and `5 s` `AvoidUndoSnackbar` safeguarding session state.

#### 4. Personal `Avoid` + `DETOUR` Flow & `GraphOverlay` Separation
- `GraphOverlay` maintains strict separation between **`avoidedEntityIds`** (personal rider avoids), **`liveHoldEntityIds`** (temporary resort holds), and **`liveClosedEntityIds`** (official resort closures).
- Triggered by single-tapping **`DETOUR`** during navigation, tapping the **`Avoid`** tonal pill on a timeline step, or tapping **`Avoid`** inside `SelectedFeatureCard` (`CardA`).
- **Immediate Runtime `GraphOverlay` Update (Map Style A — Slate Ghost Hatch):**
  1. Personal avoids render as **Slate Ghost Hatch**: `8 dp` `#111821` (Daylight) / `#0B1017` (Night) backing + `4.5 dp` `#E8EEF3` (Daylight) / `#94A3B8` (Night) `[1.4, 1.4]` dashes + `20 dp` Slate Ink **`AVOIDED`** pill with `#94A3B8` halo. Crimson `#D92626` `CLOSED` hatch and badge styling remain strictly reserved for `liveClosedEntityIds`.
  2. Recomputes the optimal bypass route immediately and animates the Alpenglow Magenta route polyline onto the alternate run (`Timberline` / `Piste 9 · Sapins`).
  3. Updates the top banner and triggers Voice `V3` (`"Avoiding Meadowlark. Rerouted via Timberline."`) + Garmin watch alert (`AVOID: Meadowlark` / `Via Timberline (+2m)`).
  4. Docks a **`60 dp` Slate Ink `AvoidUndoSnackbar`** (`16 dp` radius) in the exclusive bottom slot (above corner glove pads during navigation) showing `"Avoiding <Name>"` / `"Rerouted via <Leg> (+Nm)"` and an oversized `48 dp+` Alpenglow Magenta **`UNDO (5s)`** button.

#### 5. Voice `V3` & Bluetooth Audio Hardware Pipeline
- **Spoken Prompt Contracts (Concise, Non-Chatty Helmet Audio):**
  - `LIFT_BOARDING`: Terse **`"Riding on <LiftName>."`** (paired with `"Unload alert ready"` on the Quiet Card).
  - `ADVANCE`: Bucketed distances (`50, 75, 100, 150, 200, 250, 300, 400, 500 m` or imperial equivalents) + natural phrasing + at most 1 diverging landmark (`"In 150 meters, bear right onto Meadowlark, past Burnt Stew."`).
  - `ACTION`: Concise verb + trail (`"Bear right onto Meadowlark."`, `"Sharp right onto Timberline."`, `"Board Symphony Express."`), never listing diverging branches.
  - `LIFT_UNLOAD`: `"Approaching summit. Unload left/right/at top onto <Run>."`.
  - `REROUTED`: `"Avoiding <Name>. Rerouted via <Leg>."` or `"Off route. Rerouted via <Leg>."` (fallback `"alternate path"`, never `"Fastest"`).
  - `ARRIVE`: `"You've arrived at <Destination>."`.
  - `REPEAT`: Always reflects live distance or live unload state (`"Unload <side> onto <NextRun>, <N> minutes."` while riding a lift).
- **Bluetooth Audio Hardware Discipline:**
  - Requests `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` and immediately injects a **`140–180 ms` (`180 ms`) `playSilentUtterance`** Bluetooth wake buffer before speech synthesis so helmet headsets do not clip the opening syllable.
  - On-screen `MUTE` button toggles silently with haptic click; blind Bluetooth media-button mute toggles emit a 2-note descending (muted) / ascending (unmuted) confirmation earcon.

#### 6. `Settings`, Watch Turn Alerts & Resort Pack Manager (Distilled 5-Section Utility UI)
- Follow **Android System Light/Dark Theme** (`#F4F6F9` / `#10141A` ground) independently of the map theme.
- **Sticky Top Bar:** Title **`Settings`** (`MainActivity` gear `contentDescription = "Settings"`), transitioning smoothly from `background` at `scrollState.value == 0` to `surface` + `1 dp` bottom `outline` hairline when `scrollState.value > 0`.
- **Spacing, Cards & 4 Strict Type Roles:** `16 dp` horizontal screen margin, `16 dp × 14 dp` default `SettingsCard` padding (and a dedicated 2-interval `8 dp` / `14 dp` rhythm in Section 3), `20 dp` inter-section gaps, `8 dp` heading-to-card gaps, `20 dp` (`MaterialTheme.shapes.large`) flat `surface` cards (`1 dp` `outline` border, `0 dp` shadow, zero card-in-card nesting): `headlineMedium` title, `13 sp` Bold section heading, `15 sp` Bold row title, `13 sp` subtitle (`maxLines = 2`), `12 sp` footer/mono.
- **Shared `MalamuteSegmentedControl<T>` & `MaxDifficultySegmentedBar`:** Standard `MalamuteSegmentedControl` uses `52 dp` minHeight (`16 dp` outer `MaterialTheme.shapes.medium` track, `4 dp` horizontal + vertical insets, `1 dp` full-opacity `SlateOutline`/`NightOutline` border, `44 dp` thumb with `12 dp` radius); Compact (`compact = true`) uses `48 dp` minHeight (`12 dp` outer track, `4 dp` insets, `40 dp` thumb with `8 dp` `MaterialTheme.shapes.small` radius). Selected thumb uses `PorcelainSurface` + `SlateOutline` in Light (`#232C3A` `PillBgNight` + `NightOutline` in Dark) with constant `SemiBold` (`FontWeight.SemiBold`) across both selected and unselected segments (preventing `1.3×` font-scale line-wrap jumps), `Role.RadioButton`, `tnum`, and `isDark` override for map-themed sheets. `MaxDifficultySegmentedBar` locks `52 dp` height with `16 dp` outer / `12 dp` thumb & backplate (`1.5 dp` `SegmentedThumbBorderDay`/`Night` + `1.5 dp` Day shadow / `0 dp` Night) across Route Preview and Settings.
- **5-Section + Unboxed Footer IA:**
  1. **`Notifications & Watch`:** Full-row `.toggleable` **`Watch Turn Alerts`** switch (`"Smartwatch-friendly alerts for turns, lift unloads & reroutes"`). When ON (`AnimatedVisibility`), displays a **`112 dp` outer / `96 dp` inner** circular watch bezel preview (`fontScale.coerceAtMost(1.15f)` inside the watch face, `semantics { contentDescription = ... }`) beside a compact `Turn | Unload | Avoid` `MalamuteSegmentedControl` (stacks centered when `fontScale >= 1.2f`, zero dev character-count or channel telemetry), followed by a divider and the **`Show Difficulty Symbols`** switch (`"Might not work on all watches"`, toggling between Clean Text and difficulty emoji badges). Followed by two flat divider-separated rows: **`Notification & DND Settings`** (`48 dp`) + collapsible **`Watch setup tips`** (`"Enable app notifications during activities in your watch or companion app (not calls & texts only), and allow Malamute to bypass Do Not Disturb."`).
  2. **`On-Mountain Controls`:** **`Lock-Screen Navigation`** (`"Show turn banner while locked (map pan disabled)"`) and **`Bluetooth Media Button`** (`"Use headset button to repeat or mute cues (off keeps music)"`).
  3. **`Rider & Routing`:** Inline `SettingsCard` (accessed via `[⚙]` Settings; top bar includes `Done` + `Back`) using a 2-interval vertical rhythm (`top = 2 dp`, `bottom = 16 dp`, `horizontal = 16 dp`; `0 dp` extra gap below the `48 dp` `Rider Preset` header row; `8 dp` intra-group label-to-control gaps; `14 dp` above + `14 dp` below inter-group `HorizontalDivider` = `29 dp` break): **`Rider Preset`** (`48 dp` minHeight header row with `Rider Preset` + reserved `48×48 dp` **`Reset`** `TextButton` with `contentPadding = PaddingValues(horizontal = 4.dp)` that stays invisible `alpha = 0f`, disabled, and `clearAndSetSemantics { hideFromAccessibility() }` until `isCustomisedFromPreset`, fading in over `120 ms` / instant when `reduceMotion`, directly above `[Skier | Snowboarder]` with no redundant helper caption), **`Max Difficulty`** (`MaxDifficultySegmentedBar`), 4 roomier `SettingsSwitchRow`s (`padding(vertical = 6.dp)`, `16 dp` text-to-switch gap, `3 dp` title-to-subtitle gap, `maxLines = 2`, separated by `HorizontalDivider(Modifier.padding(vertical = 2.dp))` = `8 dp` divider air) with terse subtitles (`1` line at `1.0×`, `maxLines = 2` at `1.3×` on narrow `360 dp` screens; **`Avoid Flats / Catwalks`** `"Skip flat traverses & run-outs"`, **`Avoid T-Bars & Surface Lifts`** `"Skip platters & rope tows"`, **`Avoid Mapped Moguls`** `"Prefer groomed slopes"`, **`Avoid Glades`** `"Skip tree runs"`), **`Default Lift Wait`** (`Quiet 2m | Normal 5m | Busy 12m`), and **`Units`** (`Metric (m, km)` | `Imperial (ft, mi)`).
  4. **`Maps & Resort Packs`** *(promoted above Preview & Desk Testing so Sections 1–3 sit cleanly above the fold)*: Embedded `PackManagerSection` (`embeddedInCard = true`, `maxVisiblePacks = 3`) rendering unified 3-slot `PackRowShell` rows separated by `36 dp` inset dividers (or `50 dp` inside `PackManagerSheet`'s `16 dp`-radius grouped `background` containers with conditional `"Installed"` / `"Available to download"` eyebrows): leading `24 dp` rail (`RadioButtonChecked` `primary` / `RadioButtonUnchecked` `onSurfaceVariant` `0.65f` / `Outlined.CloudDownload` `onSurfaceVariant` `0.70f`), `15 sp` Bold `onSurface` resort name + single middot-joined tabular `13 sp` metadata line (`Active · 170 runs · 24 lifts · NA · 4.4 MB` with `onPrimaryContainer` SemiBold `Active`, omitting trailing badges on up-to-date rows), and trailing `Update` (`primaryContainer` + `1 dp` `primary` `0.35f` border + `onPrimaryContainer`) or `Download` (`PillBgNight`/`PillBgDay` + `outline` + `onSurface`) action pill inside a `48 dp` envelope (stacking onto an indented sub-row at `fontScale >= 1.2f`); `"Show all N packs"` / `"Show fewer"` toggle (`onPrimaryContainer`, `#FFA3C2` in dark mode) when `> 3`; `OutlinedButton("Import file")` + `FilledTonalButton("Sync catalog")` (solid `primary` CTA with `onPrimary` only when empty) + divider + **`Out-of-Resort World Map`** switch (`"Stream roads, lakes, towns & relief outside resort packs"`) + divider + **`Show Trail Color on Route`** switch (`"Show difficulty colors along your route; turn off for a solid route line"`, default `true` = `R3` / `false` = `R0`) + divider + **`Dim Off-Route Trails`** switch (`"Soften unrelated runs and lifts while previewing or navigating"`, default `true` = `Q3` / `false` = `Q1`) + divider + **`Location Breadcrumbs`** switch (`"Show today's GPS track on the map"`, default `true`, auto-disabling Pocket tracking when turned off) + divider + **`Clear Today's Breadcrumbs`** row (`Clear` outlined error button + confirmation `AlertDialog`) + divider + **`Track Location in Pocket`** switch (`"Track GPS off-screen via silent notification"`, default `false`, gated by `showBreadcrumbs` with collapsible disclosure notice `"Keeps a static silent notification in your status bar outside navigation so breadcrumbs record in your pocket. Uses extra battery."`). (`PackManagerSheet` modal removes the redundant `"Resort Packs"` subheading and moves `Custom pack feed URL` to a quiet footer link.)
  5. **`Preview & Desk Testing`:** **`Route Preview & Simulation`** (`Step Preview` | `High-Fidelity Sim`, conditional `Default Speed` `1x | 3x | 5x` via `AnimatedVisibility`) + divider + collapsible **`Routing Diagnostics`** disclosure row (`FlowRow` title + optional `[N failed]` crimson-tinted safety badge + `"N events · M failures · X KB"` subtitle, expanding `Recent Failures` up to 5 entries + **`Share Log (.jsonl)`** and **`Clear` / `Clear Log`** buttons backed by `NavDiagnosticsLogger`'s `512 KB` local JSONL ring buffer) + divider + collapsible **`Desk Testing & Custom Feed`** containing **`Replay .gpx Track`** (always reachable regardless of preview mode) and **`Custom Pack Feed URL`** (`manifest.json` editor). (At `fontScale >= 1.2f`, row subtitles allow up to 3 lines instead of truncating early.)
  - **Unboxed Footer:** Quiet unboxed **`Map & Imagery Attribution`** directly on the utility background (`12 sp`, `onSurfaceVariant`) crediting OpenFreeMap / OpenMapTiles / OSM / Terrain Tiles by Mapzen and Esri World Imagery.

---

## Elevation & Depth

Dolomiti Alpenglow uses a **climate-split elevation model** engineered specifically for outdoor snow glare vs. night visibility:
- **In Alpine Daylight:** Floating Porcelain surfaces rely on soft, grounded downward drop shadows (`shadowElevation = 6.dp` on banners/CTAs, `4.dp` on glove pads/chips, `8.dp` on bottom sheets) paired with subtle `1 dp` `rgba(17, 24, 33, 0.08)` hairline separation so white cards lift cleanly off the `#F2F5F7` Limestone Snow map without muddy halos.
- **In Storm / Night Mode:** Drop shadows disappear visually against `#10151C` dark terrain, so every floating card switches to crisp **`1 dp` structural borders** (`#2D3948` / `#303E4F`) plus subtle tonal stepping (`#10151C` canvas → `#131A23` sub-bar → `#1A222D` card).
- **On Utility Screens:** Standard Material 3 tonal elevation (`surfaceContainerLow` → `surfaceContainerHigh`) with `1 dp` `outlineVariant` borders (`#DCE3EB` Light / `#2A3545` Dark) and zero drop shadows.

### Named Rules
- **The Single-Elevation Declaration Rule.** Never stack heavy drop shadows on top of thick colored borders on daylight cards; use either soft directional elevation (Daylight floating cards) OR a crisp `2 dp` semantic border (selected route card, `DETOUR` pad), never both aggressively at once.

---

## Shapes

Malamute aligns `MalamuteShapes` to the **Material 3 Expressive** shape scale (`extraSmall = 4 dp`, `small = 8 dp`, `medium = 16 dp`, `large = 20 dp`, `extraLarge = 28 dp`) plus dedicated glove ergonomics:
- **Bottom Sheets (`extraLarge`):** `28 dp` (`RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)`).
- **Turn Banner, Quiet Card, `SelectedFeatureCard`, `SettingsCard` & `RoutingRulesTray` (`large`):** `20 dp` (`Turn Banner` splits cleanly into `20 dp` top corners on the Porcelain upper card and `20 dp` bottom corners on the flush Glacier Mist `THEN` sub-bar, or docks flush onto the `48 dp` Step Control Dock / Sim Transport Footer).
- **Corner Glove Pads (Domain Diff):** `18 dp` generous squircle corners — distinct from circular FABs and unmistakable to thumb/mitten muscle memory.
- **Route Trade-Off Cards, Standard Segmented Tracks, `MaxDifficultySegmentedBar`, Right-Rail Map Tiles, `M1` Banner, `Route steps`/`Preview` Pills, `AvoidUndoSnackbar` & Pack Rows (`medium`):** `16 dp` (concentric `12 dp` inner thumbs/backplates via `4 dp` insets; `[Tune]` morphs `16 dp` idle → `26 dp` `CircleShape` expanded / `12 dp` pressed).
- **Maneuver Arrow Well:** `14 dp`.
- **Compact Segmented Thumbs & Toggle Chips (`small`):** `8 dp` compact thumb (`12 dp` outer track via `4 dp` inset); `RoutingRuleToggleChip` morphs `12 dp` unchecked → `24 dp` (`CircleShape`) checked.
- **Search Pill, Top Destination Pill, `Start Navigation` CTA (morphing to `16 dp` on press), `SelectedFeatureCard` Action Buttons, `Base 1A` Quiet Capsule, Status Pills & Lock Badge:** `999 dp` full capsule (`CircleShape`).

### Dual-Continent Trail Difficulty Silhouettes (Vector SVG / Compose `ImageVector`)
Every badge renders at `20–24 dp` in headers, `16–18 dp` in route cards, and `14 dp` in map labels, always carrying a `2 dp` keyline halo (`#FFFFFF` Day/Aerial, `#0B1017` Night map `runs-badges` matching `#31C274`, `#4E9AFF`, `#F25A5A`, `#C4CEDB`):
- **North America:** Green Circle (`#15844A` / `#31C274`), Blue Square (`3 dp` corner radius, `#0E63E5` / `#4E9AFF`), Black Diamond (`45°` rotated square, `#18202A` / `#C4CEDB`), Double-Black Diamond (paired overlapping/side-by-side diamonds, `#18202A` / `#C4CEDB`), Terrain Park Orange Oval (`#E86A17`).
- **Europe:** Circular numbered piste discs (`#15844A`/`#31C274` Green, `#0E63E5`/`#4E9AFF` Blue, `#D92626`/`#F25A5A` Red, `#18202A`/`#C4CEDB` Black) with centered bold white tabular piste number (`4`, `7`, `14`, `27`), and Terrain Park Orange Oval (`#E86A17`, matching `diff-eu-park`).
- **Lifts & Map POI Parity:** `DifficultyBadge(RawDifficulty.LIFT)` renders the Material Symbols `gondola_lift` (`ms_gondola_lift`) silhouette inside its keylined badge (`RouteTimelineStepList` pairs `SkiManeuverArrow(BOARD_LIFT)` in the `28 dp` spine chip with inline `DifficultyBadge(LIFT)`). All lodge surfaces (`lodge`, `alpine_hut`, `chalet`) render `R.drawable.ms_home` (Material Symbols Filled `home` path) 1:1 between Compose UI (`SkiPoiIcon`) and the map's `poi-lodge` signpost squircle (`22×22 dp`), while `ms_moguls` matches `run-attr-mogul` 1:1. Across all 16 canonical categories, `SkiMapView` draws Alpine Signpost Squircle Plates (`22×22 dp` Tier 1 `lodge`/`patrol`/`first_aid`; `20×20 dp` Tier 2 hospitality/services/shelter; `17×17 dp` Tier 3 quiet utility pins) with Daylight/Night/Aerial palettes (Shelter/Landmark `#2C3A47`/`#DCE5F0`, Safety inverted `#FFFFFF` + `#C81E1E` / `#1E293B` + `#F87171`, Hospitality `#9A4D1C`/`#D98245`, Services `#334E68`/`#6488AD`, Quiet Utility `#EEF3F7` + `#64748B` / `#1E293B`) plus `peak-triangle` (`change_history`), `run-attr-glade`/`run-attr-mogul`/`run-attr-lit`, and `pattern-glade` (`36×36 dp`) / `pattern-mogul` (`32×32 dp`) bowl fills.

---

## Components

### Ferrostar `InstructionsView` Ski Turn Banner & Unified `NavigationScreen` Docks
Floating high-glare porcelain instrument mounted at the top of the unified `NavigationScreen` (`LIVE`, `STEP_PREVIEW`, `HIGH_FIDELITY_SIM`) with no floating top-left SIM capsule.
- **Geometry:** Top card `RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)`, padding `12 dp horizontal / 10 dp vertical`; bottom `THEN` dock (`LIVE`) `RoundedCornerShape(bottomStart = 20.dp, bottomEnd = 20.dp)`, padding `8 dp horizontal / 6 dp vertical`. In `STEP_PREVIEW`, the Turn/Quiet Card supports horizontal swipe and docks flush onto a `48 dp` **Step Control Dock** (`[ ‹ Prev | Step X / N ▾ | Next › ]`) with `260 ms` camera ease to step anchor aligned to step bearing honoring rail orientation; in `HIGH_FIDELITY_SIM`, a `48 dp` recessed **Sim Transport Footer** (`[ ● SIM 1x ▾ | ⏸ / ▶ | ⏭ Next ]`) docks flush beneath the `THEN` strip as a 3-tier stack.
- **Custom Ferrostar Ski Icon Slots:**
  - *Leading Maneuver Slot:* `56 × 56 dp` `RoundedCornerShape(14.dp)` well filled with Alpenglow Primary (`#B81D52` / `#E5457B`) holding a `30 dp` pure-white `3.6 dp`-stroke directional vector arrow.
  - *Difficulty Medallion Slot:* Inline `22 × 22 dp` vector slot immediately preceding the trail/lift name, switching automatically from the active `.skipack` metadata between NA shapes and EU numbered discs.
- **States:** `Downhill Active` (Porcelain + Alpenglow well), `Chairlift Quiet Mode` (unified `20 dp` card with Trail Blue progress bar, `"Unload alert ready"` subtitle, and unload side instruction), `Step Preview` (static step walkthrough, zero GPS/FGS/TTS/wake), `High-Fidelity Sim` (3-tier transport replay), `Lock Screen` (`36 sp` boosted distance + `LOCK SCREEN · MAP PAN LOCKED` pill), `Detour Rerouted` (instant arrow & trail swap synchronized with 5 s `AvoidUndoSnackbar`).

### Corner Glove Action Pads
Tactile edge-anchored buttons engineered for thick ski mittens without false triggers.
- **Shape & Size:** `RoundedCornerShape(18.dp)`, minimum `96 × 64 dp`, `12 dp` vertical spacing.
- **Variants:**
  - *Standard (`Repeat`, `Mute` default):* Porcelain fill (`#FFFFFF` at 96% alpha / `#1B232E` Night), Slate Ink icon (`22 dp`) + uppercase `11 sp` ExtraBold label. Pressing gives immediate scale-to-`0.96f` feedback (`90 ms`) + haptic click.
  - *Primary Commit (`START NAV` in `STEP_PREVIEW`):* Alpenglow Primary (`#B81D52` Daylight / `#E5457B` Night) fill, pure white navigation glyph (`20 dp`) + uppercase `11 sp` ExtraBold label. Pressing gives immediate scale-to-`0.96f` feedback (`90 ms`) + haptic click.
  - *Active Toggled (`Muted`):* Alpenglow Container (`#FFF1F6` / `#381523`) with `1.5 dp` Alpenglow border and strikethrough speaker glyph.
  - *Detour Action (`DETOUR`):* Alpenglow Container fill (`#FFF1F6` / `#381523`) with `2 dp` Alpenglow border (`#B81D52` / `#E5457B`) and `AltRoute` glyph; single tap triggers immediate `GraphOverlay` personal avoid + `5 s` `AvoidUndoSnackbar`.
  - *Single-Tap Preview Exit (`EXIT` in `STEP_PREVIEW`):* Slate Ink fill (`#111821`), white exit glyph + `EXIT` label for instant return to `RoutePreviewSheet` (paired with predictive Back).
  - *Hold-Protected Exit (`Hold to End` in `LIVE` / `HIGH_FIDELITY_SIM`):* Slate Ink fill (`#111821`), white stop glyph + `HOLD TO END` label, and a `5 dp` full-width recessed track along the bottom edge that fills linearly over **`700 ms`** in Alpenglow (`#E5457B`) with haptic tick on start and strong haptic confirm at `700 ms`. Releasing early resets the track to `0%` and displays a `1.8 s` centered hint `"Hold 0.7s to end navigation"`.

### Explore `Base 1A` Quiet Corner Capsule, `SelectedFeatureCard` & `Start Navigation` CTA
- **`Base 1A` Quiet Corner Capsule (`Alignment.BottomEnd`):** `50 dp` (`48 dp+` min height) capsule in `0.96f` Porcelain + `1 dp` hairline (`#1A222D` + `1 dp` `#2D3948` Night) displaying `Base · <shortLotName>` + ETA pill (`14m`). Occupies the strict exclusive Explore bottom slot when idle.
- **`SelectedFeatureCard` (`CardA`):** `20 dp` (`MaterialTheme.shapes.large`) card replacing the `Base 1A` capsule when a feature is pinned (predictive Back dismissible). Shows trail/bowl `DifficultyBadge`, `ms_gondola_lift` for lifts, or `SkiPoiIcon` (`ms_home` for lodges, crimson well for `patrol`/`first_aid`, Material Symbols across all 16 categories), name + subtitle (category / `inside <Parent>` / `Standalone` for disambiguated unnamed pins + elevation for POIs, `"<Tier> · Bowl / Area"` for `Bowl`, `labelSmall` `Roboto Mono` coordinates for `Pin`), optional status badge (`AVOIDED` / `ON HOLD` / `CLOSED`; hidden for POIs/pins), Row 2 attribute/capability chips (`Gladed`, `Moguls`, `Lit` on runs/bowls; urgency-sorted semantic capability chips with `14 dp` icons `max 5` + `+N` & `"Inside: ..."` on lodges and `"Restrooms"` chip on standalone non-toilet POIs with `hasToilets`; or recessed `12 dp` offline DEM `ELEV` / `SLOPE` / `ASPECT` (`N · 345°`) balanced strip on bare `Pin` taps), and bottom `CircleShape` (`48 dp` minHeight) action row: neutral outlined **`Avoid`** / **`Stop avoiding`** (`Allow` at `1.3×` font scale, or disabled **`Closed by resort`** if live closed) + solid Alpenglow **`Route here`** (**`Route anyway`**) for runs/lifts/bowls, or full-width **`Route here`** CTA for POIs and pins.
- **`Start Navigation · <N> min` Primary Action Button:** `CircleShape` morphing to `16 dp` (`MaterialTheme.shapes.medium`) on press, `60 dp` minHeight, full width minus `16 dp` sheet margins. Alpenglow Primary (`#B81D52` Daylight / `#E5457B` Night) fill with `MaterialTheme.colorScheme.onPrimary` (`#FFFFFF` Day / `#10151C` Night for `4.77:1` AA Night contrast), `16 sp` ExtraBold label, leading `20 dp` vector icon; disabled drops to `38%` container alpha with `55%` `onPrimary` alpha when no route is available.

### Route Trade-Off Cards, Proto C Routing Controls & Timeline
Compact 1-to-3-column comparison system designed to fit above the fold without horizontal scrolling.
- **`M1` Active Avoids Banner (Conditional):** When `avoidedEntityIds` is non-empty, renders a `48 dp` minHeight (`16 dp` shape) `Avoiding N run(s)/lift(s) · Manage` banner above `MAX + [Tune]` with `"Manage"` tinted in `alpenglowOnContainer` (`#9E1444` / `#FFA3C2`; zero extra UI when empty).
- **`MAX + [Tune]` Bar & Inline `Routing Tray`:** `Row(IntrinsicSize.Max)` pairing `52 dp` `MaxDifficultySegmentedBar` (`weight(1f)`, `16 dp` outer / `12 dp` thumb & backplate, `1.5 dp` `SegmentedThumbBorderDay`/`Night` + `1.5 dp` Day shadow / `0 dp` Night, `>= 52×52 dp` cells at `360 dp`) + `8 dp` + `52×52 dp` `[Tune]` morphing toggle button (`16 dp` idle → `26 dp` `CircleShape` expanded / `12 dp` pressed; `8 dp` active dot at `top = 6 dp, end = 6 dp` hidden when expanded) expanding a `216 dp`-baseline (`48 dp` minHeight rows with zero toggle-induced shift) `20 dp` (`start = 8 dp, end = 8 dp, top = 8 dp, bottom = 0 dp`) `Routing Tray` (`[Skier | Snowboarder]` compact control, `2×2` start-aligned `Avoid Flats`/`T-Bars`/`Moguls`/`Glades` morphing `12 → 24 dp` chips with fixed `16 dp` leading check/checkbox slot + constant `SemiBold`, and a `48 dp` minHeight footer bar with compact 1-line status copy `"Skier defaults"` / `"Snowboarder defaults"` / `"Customised"` / `"Customised · N rules"` and reserved `48×48 dp` invisible `Reset` slot with `hideFromAccessibility()`).
- **Demoted `Assumed lift wait` Footnote:** Quiet `48 dp`-touch footnote (`"Assumed lift wait: Normal (5m) ▾"`) beneath the Route Trade-Off Cards shown only when `routes.any { it.liftCount > 0 }` and `!hasLiveLiftWaitData`; expands a compact `MalamuteSegmentedControl` (`Quiet 2m | Normal 5m | Busy 12m`, `48 dp` minHeight, `12 dp` outer / `8 dp` thumb).
- **Unified `RouteTradeOffCard(..., columnCount = routes.size)`:** `16 dp` (`MaterialTheme.shapes.medium`), `128 dp` minHeight (shared with `No route available`), `vertical = 10 dp`, `horizontal = 12 / 10 / 9 dp` (`1 / 2 / 3` columns), `8 dp` gap, consistent `1.3×` ETA sizing (`20 sp` / `23 sp` lh when `fontScale >= 1.2f`). Unselected: `#F5F8FA` Day / `#131A23` Night with uniform **`1 dp`** `SlateOutline`/`NightOutline` border. Selected: `#FFF1F6` Day / `#381523` Night with `2 dp` `#B81D52` / `#E5457B` border. Non-clickable status `Surface` (single middot metadata line) when `columnCount == 1`; `.selectableGroup()` + `Role.RadioButton` (two-line metadata, `11 sp` / `14 sp` lh in `3` columns) when `columnCount >= 2`. Each card carries an `H1` `5 dp` bottom leg-sequence ribbon (`1.25 dp` hollow lift capsule, difficulty-filled runs with dashed `DOUBLE_BLACK` ticks, and `2 dp` centered walk bar).
- **Timeline `Preview` / `● Sim` & `Avoid` Pills:** `Route steps` header row (`IntrinsicSize.Max`, `fillMaxHeight()`, `48 dp` minHeight, `16 dp` shape, matching `1 dp` `SlateOutline`/`NightOutline` border on both pills) exposes a trailing quiet tonal `Preview` / `● Sim` pill; `RouteTimelineStepList` drawer uses `16 dp` corners. Tapping any expanded step launches Preview/Sim at that step; timeline rows expose a neutral outlined `Avoid` tonal pill (`34 dp` visual in `48 dp` touch target, `AltRoute` icon + `Avoid`).

### 1-Tap `AvoidUndoSnackbar`
Glove-friendly safety net replacing slow confirmation dialogs (shared in Explore's exclusive bottom slot and above corner glove pads in Navigation).
- **Shape & Size:** `RoundedCornerShape(16.dp)`, `60 dp` height, Slate Ink (`#111821`) fill, white two-line message (`Avoiding <Name>` / `Rerouted via <Leg> (+Nm)`), right-aligned Alpenglow **`UNDO (5s)`** pill button (`#B81D52` with `#FFFFFF` text in Daylight / `#E5457B` with `#111821` Slate Ink text in Night, `>= 48 dp` height, live countdown ticks `5s → 1s`).

### MapLibre `13.8.0` 2D Vector Ski Map Style (`SkiMapView` & `GraphOverlay`)
Clean 2D topographic hierarchy (`pitch = 0.0` locked, camera modes `FOLLOW_COURSE_UP` / `FOLLOW_NORTH_UP` / `FOLLOW_BASE_DOWN` / `FREE_PAN`, edge tap queries via `logical_entity_id`) shipped as `style_daylight.json` (Alpine Daylight default) and `style_flatlight.json` (Storm / Flat-Light / Night) inside `.skipack` archives, plus `style_aerial.json` (`NA`) and `style_aerial_eu.json` (`EU`, using `#FF4D4D` EU Red and `diff-eu-*` badges) bundled in app assets (`assets/styles/`) while keeping the 6-file `.skipack` hash schema unchanged:
- **Runtime `GraphOverlay` Separation:** Renders `avoidedEntityIds` with Map Style A **Slate Ghost Hatch** (`8 dp` `#111821`/`#0B1017` backing + `4.5 dp` `#E8EEF3`/`#94A3B8` `[1.4, 1.4]` dashes + `20 dp` Slate Ink `AVOIDED` pill with `#94A3B8` halo), keeping Crimson `#D92626` `CLOSED` hatch & badge strictly reserved for `liveClosedEntityIds` and distinct from `liveHoldEntityIds`.
- **Optional Online Aerial View (`DAY` → `AERIAL` → `NIGHT`):** Loads `style_aerial.json` (`NA`) or `style_aerial_eu.json` (`EU`), binds the active pack's local `mbtiles:///` vector/DEM paths, and inserts a runtime `aerial-imagery` `RasterLayer` (Esri World Imagery tile template with personal attribution and **no remote TileJSON**) directly above the neutral `#121922` `background` bed and strictly **beneath** the 100% offline ski vector layers. Occluding vector fills and edges (`glacier-fill`, `scree-fill`, `scree-edge`, `bare-rock-fill`, `bare-rock-edge`, `trees`, `trees-edge`, `runs-corridor`, `terrain-hillshade`) are hidden (`visibility: "none"`), `glacier-edge` (`#93D5FA`, dashed `0.55`) is preserved, and dual-polarity high-contrast vectors (`#FFFFFF` wide `runs-halo` + saturated strokes / `#141B24` Black & Double-Black with `#FFFFFF` dashes, `#0B1017` `cliffs-casing` under `#F8FAFC` cliffs, `#0B1017` `lifts-casing` under `#E8EEF5`/`#7DD3FC` lifts + `lifts-arrows-aerial`, and `#0B1017` `2.8 px` halos with `0.35` blur + `peak-triangle-aerial` / `poi-*`) ensure legibility over summer/fall forest and granite. When offline or tile fetches fail, MapLibre degrades gracefully to cached raster tiles and the `#121922` bed with all offline ski vector layers and routing intact.
- **Optional Out-of-Resort World Basemap (`DAY` & `NIGHT`, `Out-of-Resort World Map` toggle):** Whenever `lightingMode != AERIAL && worldBasemapEnabled` (including empty-pack cold starts when `activePack == null`), `SkiMapView` injects runtime `world-basemap-vector` (OpenFreeMap `https://tiles.openfreemap.org/planet/latest/{z}/{x}/{y}.pbf`, `z0..z14`) and `world-basemap-dem` (AWS Terrarium `https://s3.amazonaws.com/elevation-tiles-prod/terrarium/{z}/{x}/{y}.png`, `z0..z15`, `tileSize = 256`, `encoding = "terrarium"`) via a shared `OkHttp` client attaching `"User-Agent: Malamute/0.1.0 (Android; https://github.com/chen-ye/malamute)"`. A GeoJSON `world-hillshade-resort-mask-source` polygon matching `graph.manifest.bbox` masks `world-hillshade` back to the background bed whenever an offline pack with `terrain-dem` is active so `.skipack` `terrain-hillshade` never double-darkens, while `.skipack` `trees-edge` uses a softened blend (`#C6DBC9` Day / `#213D32` Night at `0.18` opacity) to avoid a dark rectangular seam against `world-landcover`. `world-roads-casing` and `world-roads` explicitly filter to vehicular/rail classes (`motorway`, `trunk`, `primary`, `secondary`, `tertiary`, `minor`, `service`, `rail`) so zero duplicate `aerialway`, `piste`, or `path` lines render; `world-water-labels`, `world-road-labels` (vehicular only), `world-peak-labels` (`minzoom = 9`), and `world-place-labels` (`city`/`town`/`village`) use bundled `Roboto Regular`/`Roboto Medium` glyphs, sit strictly below `.skipack` labels with `symbolSortKey = 10` so resort labels always win collision, and hook `OnTileActionListener` + `networkRecovered` bounded retry without showing the `AERIAL` offline warning pill. Explore/Nav allow `minZoomPreference(5.0)` while active (preserving `RoutePreview` `>= 10.05` / `>= 8.5` clamping); switching to `AERIAL` or disabling the toggle removes all `world-*` layers and sources cleanly.
- **Layer Order (bottom → top, 42 base layers shared across all 3 modes; `z8..z14` overview zoom floor):** Background (`#F2F5F7` / `#10151C` / `#121922`) → `[runtime world-hillshade, world-hillshade-resort-mask, world-landcover, world-park, world-landuse, world-water, world-waterway, world-boundary, world-roads-casing, world-roads in DAY/NIGHT when enabled; or runtime aerial-imagery in AERIAL]` → Landcover & Trees (`glacier-fill`, `trees` from `z8`; `scree`/`bare_rock` and edge strokes at `z10.5–12.5`; softened `trees-edge` at `0.18` opacity) → `runs-corridor` + `runs-gladed-wash` → Directional GPU Hillshade (`terrain-dem`, `encoding = "terrarium"`, `tileSize = 256`, `minzoom = 8`, `maxzoom = 13` on source and `terrain_dem.mbtiles`; layer starts at `minzoom = 8` and omits `maxzoom` so relief scales to `z15–17` navigation) → Bowls (`bowls-fill`, `bowls-gladed-pattern`, `bowls-mogul-pattern`, `bowls-outline`) → Clutter-Ramped Contours (`contours-minor` 10 m suppressed below `z13.2`; `contours` 50 m major + 100 m index contours from `z12`; `contours-labels` using bundled `Roboto Medium` with live Metric/Imperial formatting) → Cliffs (`cliffs-casing`, `cliffs-line`, `cliffs-teeth`) → Open Ski Runs (`runs-lit-glow`, `runs-halo`, `runs-stroke`, `runs-double-black-dash`, active from `z8`) → Lifts (`lifts-casing`, `lifts-gondola` solid thicker rail, `lifts` dashed chairlift, `lifts-surface` lighter surface tow, active from `z8`; `lifts-arrows` at `z12.5`) → **Runtime `BreadcrumbTeal` Layers** (`breadcrumbs-casing`, `breadcrumbs-thread`, `breadcrumbs-beads` with 4 recency age buckets and `0.72×` active-route attenuation) → Runtime Avoided/Closed Edges (`closed-edges-*`, `avoided-edges-*`), Solid Cased Alternate Routes (`alt-routes-casing` `7.2 dp` + `alt-routes-line` `4.2 dp`), and Active Route Polylines (`R3` `active-route-wash` + `active-route-collar` + `active-route-core` / `active-route-double-black-dash` / dashed steel `active-route-lift-core` + haloed `route-chevron`s, or `R0` solid Alpenglow `active-route-casing` + `active-route-core` + hollow-dashed `active-route-lift-*`) → `[runtime world-water-labels, world-road-labels, world-peak-labels, world-place-labels in DAY/NIGHT when enabled]` → Run Attribute Micro-Glyphs (`runs-gladed-icons`, `runs-moguls-icons`, `runs-lit-icons` from `z13.4`) → `pois-utility-icons` (`minzoom: 14.8`, Tier-3 icon-only pins) → `bowls-labels` → `runs-badges` (`minzoom: 13.0`, `symbol-spacing: 360`, `icon-padding: 14`, line-placed upright NA/EU difficulty sprites `diff-na-*` / `diff-eu-*`) → `runs-labels` & `lifts-labels` (`text-offset: [0, -1.35]`, `text-padding: 10`, Night lift label ink `#A8C4E0`; deduplicated against active route entities via `setFilter`, with `forkEntityIds` boosted via `symbolSortKey = 1.0` vs `5.0`) → `pois-secondary-labels` (`minzoom: 13.8` icons, `z14.2` labels) → `pois-labels` (`minzoom: 11.4` Tier-1 landmarks/lodges with 16-category `poi-*` squircle plates) → **`active-route-labels`** (`L1` route-priority `SymbolLayer` placed strictly above `pois-labels` and below `peaks-labels`, `symbol-spacing: 220`, `symbol-sort-key: step_priority`, `Roboto Bold`, difficulty-tinted run ink & Alpenglow `#9E1444`/`#FFA3C2` lift ink) → `peaks-labels` (ordered above `active-route-labels` and `pois-labels` to win collision, live Metric/Imperial elevation) → Runtime `AVOIDED` / `CLOSED` Pill Badges & Origin/Destination Pins (above labels). All map `text-font` declarations strictly reference bundled `assets/glyphs/` stacks (`Roboto Regular`, `Roboto Medium`, `Roboto Bold`) only, and `.skipack` styles reject any `http://` or `https://` URLs.
- **Wave 13B `L1 + R3/R0 + Q3/Q1` Active-Route Cartography & Memoized `RouteFocusKey`:** All `ski-vector` style/filter mutations gate behind a memoized `RouteFocusKey(styleGeneration, lightingMode, gradingSystem, showDifficultyOnRoute, dimOffRouteTrails, isRoutePreview, activeEntityIds, forkEntityIds, altEntityIds)` (`0 ms` per GPS tick, with `SRC_ROUTE_PINS` updating independently). When `showDifficultyOnRoute == true` (`R3`), `SRC_ACTIVE_ROUTE` emits `spine`, `segment`, and `route_label_line` features rendering flat unblurred zoom-scaled Alpenglow wash (`14.5f`/`15.0f`), separator collar (`#FFFFFF` Day/Aerial, `#0B1017` Night), opaque trail difficulty core (`4.4f`) + `double_black` ticks (`1.4f`), dashed steel lift core (`3.2f`, `#4A5968` Day / `#A8C4E0` Night / `#334155` Aerial), and haloed directional chevrons (`#FFFFFF` + `1.3 dp` dark outer stroke); toggling `showDifficultyOnRoute == false` (`R0`) restores classic solid Alpenglow (`6.5f`) over `11.0f` casing + hollow-dashed Alpenglow lifts. When `hasActiveRoute && dimOffRouteTrails` (`Q3`), upcoming fork branches (`forkEntityIds`, scoped to current + next 2 steps in Nav/Step Preview) stay prominent (`0.95f` stroke / `0.90f` halo / `0.92f` badges / `1.0f` labels) while distant runs/lifts soften gently (`0.56f`/`0.58f` runs, `0.55f`/`0.58f` lifts, `0.24f` gladed wash, `0.55x` lit glow, `0.52f` run attribute icons, `0.45f` bowl outlines, `0.65f` base labels), never dimming `runs-corridor`, `cliffs-*`, `avoided-edges-*`, `closed-edges-*`, or pins, and cleanly restoring `1.0f`/baseline opacities, `symbolSortKey`, and base label filters on `Q1` (`dimOffRouteTrails == false`) or Exit to Explore. Full `lightingMode` threading ensures `AERIAL` uses `#E5457B` Alpenglow, `#0B1017` outer/alt casings & halos, `#FFA3C2` active lift label ink, and `#C4B0BE` alt routes.

### Smartwatch Turn Alert Notification Template (`NotificationCompat` — MIP & Companion Verified)
Two-notification, two-channel FGS contract tailored to smartwatch companion apps (such as Garmin Connect Mobile / GFDI and Wear OS):
- **Channel 1 — Strictly Static FGS (`IMPORTANCE_LOW`, `setSilent(true)`, `setOngoing(true)`, `setLocalOnly(true)`):** Posted **once** on `Start Navigation` (`"Malamute · Navigation active"`) and **never mutated** during the run. Because watch companion bridges can ignore `setLocalOnly(true)` and `setOnlyAlertOnce(true)` (Garmin `CIQQA-991`, OsmAnd `#16310`) and only offer an all-or-nothing per-app toggle, keeping Channel 1 strictly static prevents mid-run wrist spam while keeping `setLocalOnly(true)` for Wear OS compatibility.
- **Channel 2 — `Watch Turn Alerts` (`malamute_watch_turns`, `IMPORTANCE_HIGH`, `CATEGORY_NAVIGATION`, `VISIBILITY_PUBLIC`, gated by in-app `Watch Turn Alerts` toggle):** Fired **only** on `ACTION`, `LIFT_UNLOAD`, and `REROUTED` via **cancel previous + post fresh incrementing notification ID** so paired watches receive a clean `ADD` popup + single vibration (avoiding in-place `MODIFY` double-buzz quirks). On step advance, call `cancel(prevTurnId)` to send a silent `REMOVE`.
- **MIP Glyph & Copy Rules (`<= 26` char title / `<= 55` char body, 240–280 px round 64-color MIP compatible):**
  - *`Show Difficulty Symbols` Off (`Clean Text`, default — ASCII + Latin-1 `·` `U+00B7`; avoids unverified `CDPG_ROBOTO` symbols `→`, `↑`, `↗`, `✕`, `◆`, `•` that risk `?` replacement diamonds):*
    - **`ACTION`:** Title `RIGHT · 120m` (or `RIGHT · 390ft`) / Body `Meadowlark (Blue) · Next: Panorama Exp (4m)`.
    - **`LIFT_UNLOAD` (100–140 m before bullwheel):** Title `UNLOAD LEFT · 120m` / Body `Meadowlark (Blue) · Summit ahead`.
    - **`REROUTED` (Personal Avoid / `DETOUR`):** Title `AVOID: Meadowlark` / Body `Via Timberline (+2m)`.
  - *`Show Difficulty Symbols` On (optional toggle — Unicode <= 14.0 Twemoji `🟢`/`🟦`/`🔴`/`⬛` for run difficulty; `⛔` dropped from personal avoids; never Twemoji arrows `↗️`/`⬆️` which render as 27 px blue squares).*
  - Always populate both `setContentText` and `BigTextStyle` fallback.

---

## Do's and Don'ts

### Do:
- **Do** keep Alpenglow Magenta (`#B81D52` Daylight / `#E5457B` Night & Aerial) strictly reserved for navigation authority (`R3` outer Alpenglow route wash halo, `R0` solid route line, maneuver arrow wells, primary CTAs, and active selection states).
- **Do** pair every trail difficulty color with its exact geometric shape (NA Circle/Square/Diamond/Double-Diamond or EU numbered disc) plus a `2 dp` white keyline halo.
- **Do** keep Explore's bottom slot strictly exclusive (`Base 1A` quiet capsule by default, replaced cleanly by `SelectedFeatureCard` or `AvoidUndoSnackbar` with predictive Back dismissal) and retain `Back to Base / Car` inside Search's `QuickDestinationCard`.
- **Do** keep `avoidedEntityIds` (Slate Ghost Hatch + `AVOIDED` with `#94A3B8` halo) visually distinct from `liveHoldEntityIds` (`ON HOLD`) and `liveClosedEntityIds` (Crimson `#D92626` `CLOSED`).
- **Do** size every primary on-mountain touch target at `56–64 dp` anchored to screen edges/corners, leaving a `>= 96 dp` open map corridor down the center during active navigation, and unify `LIVE`, `STEP_PREVIEW`, and `HIGH_FIDELITY_SIM` inside `NavigationScreen` with no floating top-left SIM capsule.
- **Do** require a `700 ms` continuous press with visible linear progress feedback for `Hold to End` (`LIVE` / `HIGH_FIDELITY_SIM`), allow single-tap `EXIT` in `STEP_PREVIEW`, and provide an immediate `5 s` `AvoidUndoSnackbar` (`UNDO (5s)`) on single-tap `DETOUR`.
- **Do** apply `enableEdgeToEdge()`, Android predictive Back handling, `WindowInsets.safeDrawing`, and Android System Light/Dark theming on all utility screens outside the map canvas.
- **Do** lock MapLibre pan/zoom/rotate gestures when `showWhenLocked` is active and boost maneuver distance type to `36 sp`.
- **Do** apply `fontFeatureSettings = "tnum"` to all distances, ETAs, queue wait presets, elevation contours, and countdowns.
- **Do** precede Voice `V3` synthesis with `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` + a `140–180 ms` (`180 ms`) `playSilentUtterance` Bluetooth wake buffer, keep screen `MUTE` silent + haptic, and play a 2-note earcon only on blind Bluetooth media-button mute toggles.
- **Do** keep the Android FGS notification strictly static after `startForeground()` and fire Garmin watch turns only via cancel + fresh incrementing notification ID on `ACTION`, `LIFT_UNLOAD`, and `REROUTED`.

### Don't:
- **Don't** add fitness dashboards, vertical-feet totals, max-speed gauges, run counters, or day-tracking telemetry anywhere in the app (Garmin handles fitness tracking).
- **Don't** default the map or active navigation screens to dark mode when Android's system dark theme is enabled; keep Alpine Daylight default with explicit manual Storm/Night toggling.
- **Don't** use Trail Green, Trail Blue, or Trail Red as primary CTA chrome or unframed route ribbons (active downhill difficulty colors in `R3` always ride inside an Alpenglow Magenta wash + crisp collar so they remain unmistakably distinct from unrouted slopes).
- **Don't** block mid-mountain `DETOUR` / `Avoid` behind a multi-button modal confirmation dialog — single-tap reroute + 5 s Undo is the invariant.
- **Don't** render Crimson `CLOSED` hatches, `⛔` emoji, or closed-trail watch headers for personal rider avoids, and don't show `M1` Active Avoids banners or pills when no avoids are active.
- **Don't** float a secondary SIM capsule over `NavigationScreen`, don't speak verbose lift-quiet explanations or `'Fastest'` fallback phrasing in Voice `V3`, and don't expose raw `sp` unit jargon in Settings card copy.
- **Don't** add 3D terrain meshes, remote TileJSON dependencies, offline-bundled satellite tiles, decorative drop shadows in Night mode, or emoji characters in place of authored vector icons on phone screens.
- **Don't** mutate the ongoing FGS notification on GPS/distance ticks or rely on `setLocalOnly(true)` / `setOnlyAlertOnce(true)` to silence watch companion bridges, and don't emit unverified `CDPG_ROBOTO` symbols (`→`, `↑`, `↗`, `✕`, `◆`) or blue-square Twemoji arrows (`↗️`, `⬆️`) in default `Clean Text` watch copy.
- **Don't** place kickers/eyebrows above headlines or use one-sided colored accent bars on rounded cards.
