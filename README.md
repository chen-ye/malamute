# Malamute (Android)

Offline turn-by-turn ski-resort navigation for Android (`com.malamute.ski`) with spoken voice cues, smartwatch-friendly notifications, and personal route detours.

<p align="center">
  <img src="docs/screenshots/explore-daylight.png" width="250" alt="Explore Daylight view of Mammoth Mountain showing trails, lifts, terrain shading, and the Base Eagle Lodge capsule" />
  <img src="docs/screenshots/explore-aerial.png" width="250" alt="Explore Aerial view over Whistler Blackcomb with satellite imagery beneath ski trails and lifts" />
  <img src="docs/screenshots/nav-step-preview.png" width="250" alt="Step Preview turn banner with Prev and Next controls, course-up indicator, START NAV, DETOUR, and EXIT" />
</p>

## Why this exists

Voice-first turn-by-turn navigation for:

1. Navigating complex ski resorts you are unfamiliar with
2. Getting audio cues while skiing so you know which turn takes you to the lift you want
3. Planning multi-lift traverses across a mountain
4. Minimizing stopping to pull out a phone or paper trail map

---

## Features

- **Offline Maps & Resort Packs:** Self-contained `.skipack` packs store ski runs, lifts, bowls, elevation contours, hillshade, and routing graphs on your phone so maps and routing work without cellular service. Switch between Daylight, Storm Night, and optional online Aerial imagery, with optional out-of-resort roads, towns, lakes, and relief.
- **Route Planning & Personal Detours:** Compare **Fastest**, **Easier**, and **Fewest Lifts** (*No Flats* for snowboarders) routes matched to your skier or snowboarder difficulty limits, catwalk/surface-lift preferences, and lift queue wait estimates (`Quiet 2m`, `Normal 5m`, `Busy 12m`). Mark any run or lift to **Avoid** (`DETOUR` during navigation) with a 5-second **UNDO**, rendered separately from official resort closures.
- **Turn-by-Turn Navigation & Step Preview:** Spoken turn, lift-boarding, and summit-unload cues with optional Bluetooth headset repeat/mute controls, **Step Preview** (plus **High-Fidelity Sim** and `.gpx` replay) to inspect turns before starting, large corner buttons for gloves, optional lock-screen mode (with map pan locked), **Chairlift Quiet Mode**, and smartwatch-friendly notifications.

---

## Surfaces

### Explore Daylight

<p align="center">
  <img src="docs/screenshots/explore-daylight.png" width="250" alt="Explore Daylight view of Mammoth Mountain showing ski runs, lifts, elevation contours, and the Base Eagle Lodge shortcut" />
</p>

Default Daylight ski map showing offline runs, lifts, and contours alongside a bottom-right **Base** shortcut pill.

### Explore Aerial

<p align="center">
  <img src="docs/screenshots/explore-aerial.png" width="250" alt="Explore Aerial view over Whistler Blackcomb combining online satellite imagery with offline ski trails and lifts" />
</p>

Optional online **AERIAL** map layer placing satellite imagery beneath offline difficulty trails and lift lines.

### Route Preview

<p align="center">
  <img src="docs/screenshots/route-preview.png" width="250" alt="Route Preview sheet showing Avoiding 1 run banner, Queue Wait presets, 3 route cards, Preview pill, and Start Navigation button" />
</p>

Side-by-side **Fastest**, **Easier**, and **Fewest Lifts** (*No Flats*) route comparison with live **Queue Wait** recalculation, active avoid management, and **Preview** or **Start Navigation**.

### Step Preview

<p align="center">
  <img src="docs/screenshots/nav-step-preview.png" width="250" alt="Step Preview turn banner with Prev and Next stepping controls, START NAV, DETOUR, and EXIT" />
</p>

Interactive turn-by-turn walkthrough with swipe or **Prev** / **Next** stepping, **START NAV**, **DETOUR**, and **EXIT**.

### Storm & Night Navigation

<p align="center">
  <img src="docs/screenshots/nav-night.png" width="250" alt="Night navigation view showing dark map theme, THEN next-step bar, DETOUR, and HOLD TO END" />
</p>

Low-glare **NIGHT** map theme for flat light and night skiing with a **THEN** next-step bar, **DETOUR**, and `700 ms` **HOLD TO END** exit protection.

### Settings

<p align="center">
  <img src="docs/screenshots/settings-watch.png" width="250" alt="Settings screen showing Watch Turn Alerts bezel preview, On-Mountain Controls, and Rider and Units sections" />
</p>

**Settings** covering **Notifications & Watch** (live alert preview and **Show Difficulty Symbols** toggle), **On-Mountain Controls**, **Rider & Units**, **Maps & Resort Packs**, and **Preview & Desk Testing**.

---

## Install

### ObtainX (recommended for updates)

Install and update signed APKs through [ObtainX](https://github.com/bikram-agarwal/ObtainX) (Android 9+ / API 28+):

1. Add `https://github.com/chen-ye/malamute` in ObtainX.
2. Enable **Include prereleases** if you want rolling builds from `main` (`malamute-prerelease.apk`), or leave it off to track tagged releases (`v*`).

All CI releases share the same signing key, so updates install in place without uninstalling.

### Direct APK or ADB

You can also download the APK directly from [GitHub Releases](https://github.com/chen-ye/malamute/releases) or install over USB/wireless ADB:

```bash
adb connect <device-ip>:<port>
adb install -r path/to/malamute.apk
```

*(For local source builds signed with the same key via `./scripts/install-debug.sh`, see [Development, Testing & Screenshots](./docs/development.md).)*

---

## Quick start

1. **Install Malamute** on Android 9+ via [ObtainX](https://github.com/bikram-agarwal/ObtainX) or [GitHub Releases](https://github.com/chen-ye/malamute/releases).
2. **Download a resort pack:** Tap the gear icon to open **Settings**, scroll to **Maps & Resort Packs**, and tap **Sync catalog** to download a resort—or tap **Import file** to load a local `.skipack`.
3. **Set your Rider Profile:** Tap your profile chip below the search bar (or **Rider Profile** in **Settings**) to set **Skier** or **Snowboarder**, **Max Difficulty**, catwalk/surface-lift preferences, **Units**, and default **Lift Queue Wait**.
4. **Plan, preview, or detour:** Tap any run, lift, lodge, the search bar, or the **Base** pill to compare routes, step through turns with **Preview** (or tap **Start Navigation** for live GPS), and use **Avoid** or **DETOUR** to bypass runs or lifts you want to skip.
5. **Optional smartwatch & headset controls:** Keep **Watch Turn Alerts** on in **Settings** (see **Watch setup tips** to allow app notifications during activities in your watch or companion app and bypass Do Not Disturb), and optionally enable **Bluetooth Media Button** if you want headset buttons to repeat or mute spoken cues.

---

## Supported resorts

| Resort | Region | Grading | Coverage & Pack Size |
|---|---|---|---|
| **Mammoth Mountain** (`mammoth`) | California, USA | `NA` | 197 runs · 27 lifts · 80 POIs · 2.7 MB |
| **Palisades Tahoe** (`palisades`) | California, USA | `NA` | 258 runs · 41 lifts · 13 bowls · 94 POIs · 3.4 MB |
| **Heavenly Mountain Resort** (`heavenly`) | California / Nevada, USA | `NA` | 170 runs · 24 lifts · 150 POIs · 3.1 MB |
| **Northstar California** (`northstar`) | California, USA | `NA` | 149 runs · 20 lifts · 1 bowl · 72 POIs · 1.5 MB |
| **Kirkwood Mountain Resort** (`kirkwood`) | California, USA | `NA` | 74 runs · 13 lifts · 54 POIs · 2.0 MB |
| **Sugar Bowl Resort** (`sugar_bowl`) | California, USA | `NA` | 123 runs · 13 lifts · 10 bowls · 49 POIs · 1.7 MB |
| **Sierra-at-Tahoe** (`sierra_at_tahoe`) | California, USA | `NA` | 54 runs · 13 lifts · 3 bowls · 31 POIs · 1.7 MB |
| **Mt. Rose Ski Tahoe** (`mt_rose`) | Nevada, USA | `NA` | 84 runs · 8 lifts · 2 bowls · 24 POIs · 1.2 MB |
| **Crystal Mountain** (`crystal_mountain`) | Washington, USA | `NA` | 163 runs · 11 lifts · 8 bowls · 67 POIs · 2.0 MB |
| **The Summit at Snoqualmie** (`snoqualmie`) | Washington, USA | `NA` | 116 runs · 20 lifts · 6 bowls · 60 POIs · 1.6 MB |
| **Alpental** (`alpental`) | Washington, USA | `NA` | 101 runs · 6 lifts · 6 bowls · 25 POIs · 1.6 MB |
| **Stevens Pass** (`stevens_pass`) | Washington, USA | `NA` | 152 runs · 14 lifts · 12 bowls · 22 POIs · 1.5 MB |
| **Mt. Baker Ski Area** (`mt_baker`) | Washington, USA | `NA` | 68 runs · 10 lifts · 1 bowl · 49 POIs · 1.4 MB |
| **Mt. Bachelor** (`mt_bachelor`) | Oregon, USA | `NA` | 144 runs · 15 lifts · 15 bowls · 40 POIs · 2.2 MB |
| **Whistler Blackcomb** (`whistler`) | British Columbia, Canada | `NA` | 795 runs · 36 lifts · 71 bowls · 276 POIs · 5.2 MB |

See [Architecture & Pack Compiler](./docs/architecture.md) to compile `.skipack` bundles for other resorts or add trail patches.

---

## Offline behavior & permissions

- **No accounts or tracking:** Malamute requires no login, collects no telemetry, and does not track fitness or vertical-feet history.
- **Offline on-mountain core:** Trail/lift maps, contours, hillshade, search, routing, personal detours, spoken voice prompts, and smartwatch turn notifications run on-device from `.skipack` files.
- **Optional online layers & catalog sync:**
  - **Catalog sync:** Downloads `manifest.json` and `.skipack` files over HTTPS (with SHA-256 verification) only when you tap **Sync catalog** or update a pack.
  - **Out-of-Resort World Map:** Toggleable under **Settings → Maps & Resort Packs** (on by default); loads roads, lakes, towns, and terrain relief outside resort packs when online.
  - **Aerial View (`AERIAL`):** Selected via the map lighting rail (`DAY` → `AERIAL` → `NIGHT`); loads Esri World Imagery beneath offline ski layers and falls back to cached tiles offline.
- **Android permissions:**
  - **Location (`ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION`):** Used during live navigation to snap your position to trails/lifts and trigger turn and unload cues.
  - **Foreground Service (`FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_LOCATION`):** Keeps navigation and voice/watch cues running with the screen off or phone in a pocket.
  - **Notifications (`POST_NOTIFICATIONS`):** Required on Android 13+ for the ongoing navigation notification (with **Repeat** and **Mute** actions) and smartwatch turn alerts.
  - **Network (`INTERNET`, `ACCESS_NETWORK_STATE`):** Used only for catalog pack downloads, **Out-of-Resort World Map**, and **Aerial** imagery.
  - **Bluetooth audio:** Voice cues play over Android's navigation audio stream without extra Bluetooth permissions; headset media buttons stay available for music unless **Bluetooth Media Button** is enabled in **Settings**.

---

## Documentation

- **For Riders**
  - [Rider Guide: Packs, Watch Setup & Controls](./docs/rider-guide.md) — Map views, orientation modes, Step Preview vs. High-Fidelity Sim, `.gpx` replay, personal detours, Bluetooth headset controls, and smartwatch setup
- **For Developers**
  - [Architecture & Pack Compiler](./docs/architecture.md) — System topology, `.skipack` SQLite & tile contract, `malamute-pack` build/validate/lint/manifest CLI, curation patches, and Android package layout
  - [Development, Testing & Screenshots](./docs/development.md) — Prerequisites, `pytest` & Gradle verification, release signing, `./scripts/install-debug.sh`, `./scripts/capture-screenshots.sh`, and CI/release workflows
  - [Design System (`DESIGN.md`)](./DESIGN.md) — *Dolomiti Alpenglow* palette, typography, glove ergonomics, and UI component contracts
  - [Product Spec (`PRODUCT.md`)](./PRODUCT.md) — Positioning, operating context, accessibility rules, and non-goals
  - [Implementation Plan (`docs/PLAN.md`)](./docs/PLAN.md) — Milestone plan (`M1`–`M5`) and verification gates

---

## License

[MIT](LICENSE)
