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

- **Offline Maps & Resort Packs:** Self-contained `.skipack` packs store ski runs (including gladed tree corridors, mogul zones, and night-lit slopes), lifts, bowls, elevation contours, hillshade, 16-category Alpine Signpost POIs, and routing graphs on your phone so maps, pin elevation/slope/aspect readouts, daily Alpine Glacier Teal **Location Breadcrumbs** (`BreadcrumbTeal`), and routing work without cellular service. Switch between Daylight, Storm Night, and optional online Aerial imagery, with optional out-of-resort roads, towns, lakes, and relief.
- **Route Planning, Guided Lift Loops & Personal Detours:** Compare **Fastest**, **Easier**, and **Fewest Lifts** (*No Flats* for snowboarders) routes matched to your **Max Difficulty** cap, **Skier** or **Snowboarder** preset, **Avoid Flats**, **Avoid T-Bars**, **Avoid Moguls**, and **Avoid Glades** rules, plus assumed lift wait estimates (`Quiet 2m`, `Normal 5m`, `Busy 12m`) when a route uses lifts. Tap **Lap Lift** on any lift card (or toggle **Lap Lift** in Route Preview) for **Guided Lift Loop** guidance—continuing seamlessly across base rollovers and silently updating downhill lines inside the same lift pod via **Quiet Line Switch**. Mark any run or lift to **Avoid** (`DETOUR` during navigation) with a 5-second **UNDO**, rendered separately from official resort closures.
- **Turn-by-Turn Navigation, Step Preview & Pocket Mode:** Spoken turn, lift-boarding, and summit-unload cues driven by `GPS_PROVIDER` + `LocationJumpGuard` + `RiderMotionTracker` lift-vector matching, optional Bluetooth headset repeat/mute controls, **Step Preview** (plus **High-Fidelity Sim** and `.gpx` replay) to inspect turns before starting, large corner buttons for gloves, optional lock-screen mode (with map pan locked), **Chairlift Quiet Mode**, optional **Track Location in Pocket** foreground breadcrumb recording (with a notification shade **Stop** action), and smartwatch-friendly notifications.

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
  <img src="docs/screenshots/route-preview.png" width="250" alt="Route Preview sheet showing destination icon header, Max Difficulty bar, Tune button, Avoiding 1 run banner, 3 route cards with hollow-lift leg ribbons, lift wait footnote, Preview pill, and Start Navigation button" />
</p>

Side-by-side **Fastest**, **Easier**, and **Fewest Lifts** (*No Flats*) route comparison (collapsing identical paths into combined titles like **Fastest • No Flats** or **Best overall**) with an inline **Max Difficulty** bar, expandable **Routing Rules** tray (**Skier** / **Snowboarder** preset and **Avoid Flats**, **Avoid T-Bars**, **Avoid Moguls**, **Avoid Glades** toggles), hollow-lift leg ribbons, live lift wait recalculation when lifts are used, active avoid management, and **Preview** or **Start Navigation**.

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
  <img src="docs/screenshots/settings-watch.png" width="250" alt="Settings screen showing Watch Turn Alerts bezel preview, On-Mountain Controls, and Rider and Routing section" />
</p>

**Settings** covering **Notifications & Watch** (live alert preview and **Show Difficulty Symbols** toggle), **On-Mountain Controls**, **Rider & Routing**, **Maps & Resort Packs** (including **Location Breadcrumbs**, **Clear Today's Breadcrumbs**, and opt-in **Track Location in Pocket**), and **Preview & Desk Testing** (including local **Routing Diagnostics** inspection and `.jsonl` export).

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
3. **Set your Rider & Routing preferences:** Open **Settings** via the gear button and scroll to **Rider & Routing** (or adjust **Max Difficulty** and **Routing Rules** inline inside Route Preview) to set **Skier** or **Snowboarder**, **Max Difficulty**, **Avoid Flats / Catwalks**, **Avoid T-Bars & Surface Lifts**, **Avoid Mapped Moguls**, **Avoid Glades**, **Default Lift Wait**, and **Units**.
4. **Plan, preview, or detour:** Tap any run, lift, lodge, peak, parking spot, the search bar, or the **Base** pill to compare routes, tune your difficulty cap or avoidance rules inline inside Route Preview, step through turns with **Preview** (or tap **Start Navigation** for live GPS), and use **Avoid** or **DETOUR** to bypass runs or lifts you want to skip.
5. **Optional smartwatch & headset controls:** Keep **Watch Turn Alerts** on in **Settings** (see **Watch setup tips** to allow app notifications during activities in your watch or companion app and bypass Do Not Disturb), and optionally enable **Bluetooth Media Button** if you want headset buttons to repeat or mute spoken cues.

---

## Supported resorts

| Resort | Region | Grading | Coverage & Pack Size |
|---|---|---|---|
| **Mammoth Mountain** (`mammoth`) | California, USA | `NA` | 160 runs · 26 lifts · 40 POIs · 2.7 MB |
| **Palisades Tahoe** (`palisades`) | California, USA | `NA` | 193 runs · 41 lifts · 13 bowls · 54 POIs · 3.2 MB |
| **Heavenly Mountain Resort** (`heavenly`) | California / Nevada, USA | `NA` | 130 runs · 22 lifts · 108 POIs · 3.0 MB |
| **Northstar California** (`northstar`) | California, USA | `NA` | 91 runs · 18 lifts · 1 bowl · 37 POIs · 1.5 MB |
| **Kirkwood Mountain Resort** (`kirkwood`) | California, USA | `NA` | 74 runs · 13 lifts · 30 POIs · 2.0 MB |
| **Sugar Bowl Resort** (`sugar_bowl`) | California, USA | `NA` | 104 runs · 12 lifts · 10 bowls · 31 POIs · 1.7 MB |
| **Sierra-at-Tahoe** (`sierra_at_tahoe`) | California, USA | `NA` | 47 runs · 13 lifts · 3 bowls · 19 POIs · 1.7 MB |
| **Mt. Rose Ski Tahoe** (`mt_rose`) | Nevada, USA | `NA` | 74 runs · 8 lifts · 2 bowls · 14 POIs · 1.2 MB |
| **Crystal Mountain** (`crystal_mountain`) | Washington, USA | `NA` | 137 runs · 11 lifts · 8 bowls · 40 POIs · 2.0 MB |
| **The Summit at Snoqualmie** (`snoqualmie`) | Washington, USA | `NA` | 82 runs · 19 lifts · 6 bowls · 57 POIs · 1.5 MB |
| **Alpental** (`alpental`) | Washington, USA | `NA` | 86 runs · 6 lifts · 6 bowls · 19 POIs · 1.5 MB |
| **Stevens Pass** (`stevens_pass`) | Washington, USA | `NA` | 66 runs · 10 lifts · 12 bowls · 22 POIs · 1.4 MB |
| **Mt. Baker Ski Area** (`mt_baker`) | Washington, USA | `NA` | 37 runs · 10 lifts · 1 bowl · 28 POIs · 1.4 MB |
| **Mt. Bachelor** (`mt_bachelor`) | Oregon, USA | `NA` | 112 runs · 15 lifts · 15 bowls · 16 POIs · 2.1 MB |
| **Whistler Blackcomb** (`whistler`) | British Columbia, Canada | `NA` | 513 runs · 36 lifts · 71 bowls · 230 POIs · 4.5 MB |

See [Architecture & Pack Compiler](./docs/architecture.md) to compile `.skipack` bundles for other resorts or add trail patches.

---

## Offline behavior & permissions

- **No accounts or cloud tracking:** Malamute requires no login, collects zero remote telemetry or analytics, and does not track fitness, vertical-feet, or max-speed history. Daily **Location Breadcrumbs** (auto-pruned at `04:00` local rollover) and bounded local **Routing Diagnostics** (`NavDiagnosticsLogger`, `512 KB` `2 x 256 KB` `.jsonl` ring buffer under **Settings → Preview & Desk Testing**) stay strictly on-device unless you explicitly tap **Share Log (.jsonl)**.
- **Offline on-mountain core:** Trail/lift maps, contours, hillshade, search, routing, personal detours, spoken voice prompts, and smartwatch turn notifications run on-device from `.skipack` files.
- **Optional online layers & catalog sync:**
  - **Catalog sync:** Downloads `manifest.json` and `.skipack` files over HTTPS (with SHA-256 verification) only when you tap **Sync catalog** or update a pack.
  - **Out-of-Resort World Map:** Toggleable under **Settings → Maps & Resort Packs** (on by default); loads roads, lakes, towns, and terrain relief outside resort packs when online.
  - **Aerial View (`AERIAL`):** Selected via the map lighting rail (`DAY` → `AERIAL` → `NIGHT`); loads Esri World Imagery beneath offline ski layers and falls back to cached tiles offline.
- **Android permissions:**
  - **Location (`ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION`):** Prompted once on first launch for Explore map positioning and foreground **Location Breadcrumbs** (plus when starting **Live** navigation or enabling **Location Breadcrumbs** / **Track Location in Pocket** in Settings if not yet granted). Uses `GPS_PROVIDER` primary with `FUSED_PROVIDER` fallback after 8 s, jump-guarded and bounded to the active resort.
  - **Foreground Service (`FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_LOCATION`):** Keeps active navigation voice/watch cues—and opt-in **Track Location in Pocket** passive breadcrumbs (with a silent notification shade **Stop** action)—running with the screen off or phone in a pocket.
  - **Notifications (`POST_NOTIFICATIONS`):** Required on Android 13+ for the ongoing navigation/pocket-tracking notification (with **Repeat**/**Mute** during navigation or **Stop** in Pocket Mode) and smartwatch turn alerts.
  - **Network (`INTERNET`, `ACCESS_NETWORK_STATE`):** Used only for catalog pack downloads, **Out-of-Resort World Map**, and **Aerial** imagery.
  - **Bluetooth audio:** Voice cues play over Android's navigation audio stream without extra Bluetooth permissions; headset media buttons stay available for music unless **Bluetooth Media Button** is enabled in **Settings**.

---

## Documentation

- **For Riders**
  - [Rider Guide: Packs, Watch Setup & Controls](./docs/rider-guide.md) — Map views, orientation modes, Step Preview vs. High-Fidelity Sim, `.gpx` replay, personal detours, Bluetooth headset controls, and smartwatch setup
- **For Developers**
  - [Architecture & Pack Compiler](./docs/architecture.md) — System topology, `.skipack` SQLite & tile contract, `malamute-pack` build/validate/lint/manifest CLI, curation patches, and Android package layout
  - [Development, Testing & Screenshots](./docs/development.md) — Prerequisites, `pytest` & Gradle verification, release signing, `./scripts/install-debug.sh`, `./scripts/capture-screenshots.sh`, and CI/release workflows
  - [Design System (`DESIGN.md`)](./DESIGN.md) — Visual design system, palette, typography, glove controls, and component contracts
  - [Product Spec (`PRODUCT.md`)](./PRODUCT.md) — Positioning, operating context, accessibility rules, and non-goals
  - [Implementation Plan (`docs/PLAN.md`)](./docs/PLAN.md) — Milestone plan (`M1`–`M5`) and verification gates

---

## License

[MIT](LICENSE)
