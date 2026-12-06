# Malamute (Android)

Personal-first offline ski-resort turn-by-turn navigation for Android—built for dead summit cell reception, calm helmet voice cues, glanceable Garmin fēnix 7 wrist alerts, and instant personal detours.

<p align="center">
  <img src="docs/screenshots/explore-daylight.png" width="250" alt="Explore Daylight view of Mammoth Mountain showing sculpted terrain relief, surrounding roads and valley towns, and the bottom-right Base quick-route pill" />
  <img src="docs/screenshots/explore-aerial.png" width="250" alt="Explore Aerial view over Whistler Blackcomb layering satellite imagery beneath white-haloed ski runs, double-black chutes, and lifts" />
  <img src="docs/screenshots/nav-step-preview.png" width="250" alt="Step Preview turn banner with Prev and Next stepping controls, directional course-up cone, START NAV, DETOUR, and EXIT" />
</p>

## Why this exists

Resort trail-map PDFs and photo rolls force you to pull off mittens, squint through tinted goggles in snow glare, and guess which fork connects to the right chairlift when summit cell reception disappears. Meanwhile, fitness watches track vertical feet well, but won't guide your next trail junction or reroute around a wind-scoured chute.

**Malamute** (`com.malamute.ski`) bridges that gap as a pure wayfinding companion—with zero fitness dashboards, vertical counters, speedometers, or day-tracking bloat:

- **Self-contained resort packs (`.skipack`):** Each resort pack stores its trail and lift network, elevation contours, terrain hillshade, and ski maps on your phone so routing and maps work in airplane mode.
- **Mitten-first & pocket-first guidance:** Oversized corner controls hug the edges of the screen while spoken helmet prompts and concise Garmin wrist alerts tell you every turn and lift unload without digging out your phone.

---

## What it enables

- **100% offline terrain & difficulty-aware routing:** Download a resort pack once and compare **Fastest**, **Easier**, and **Fewest Lifts** (*No Flats* for snowboarders) routes tuned to your skier or snowboarder profile, max difficulty (North American circles/squares/diamonds or European numbered pistes), catwalk/surface-lift preferences, and lift queue wait estimates (`Quiet 2m`, `Normal 5m`, `Busy 12m`).
- **Optional Online Aerial & Out-of-Resort World Map:** Tap the map lighting control (`DAY` → `AERIAL` → `NIGHT`) to tuck satellite imagery beneath crisp white-haloed trails when connected, or pan smoothly beyond resort boundaries with surrounding highways, lakes, towns, and terrain relief.
- **Step Preview & gloved navigation:** Step through every turn and lift ride offline in **Step Preview** before dropping in, desk-test routes or `.gpx` tracks at `1x`–`5x` in **High-Fidelity Sim**, or ski live with oversized corner glove pads, `700 ms` **HOLD TO END** protection, an optional lock-screen mode (with map pan locked against pocket bumps), and a calm **Chairlift Quiet Mode** showing unload side and time remaining.
- **Personal `Avoid` & `DETOUR`:** Tap **DETOUR** mid-descent (or **Avoid** on any run, lift, or route step) to mark a personal `AVOIDED` hatch—kept visually separate from official resort closures—and reroute immediately with a 5-second **UNDO**.
- **Calm helmet Voice & Bluetooth support:** Concise spoken turn, lift-boarding, and summit-unload cues gently duck background audio and add a short Bluetooth wake pause so opening words aren't clipped; optionally enable headset play/pause buttons to repeat or mute cues.
- **Garmin fēnix 7 mirroring:** Sends short, watch-safe turn, lift-unload, and detour notifications straight to your paired Garmin watch without interrupting or duplicating your watch's activity recording.

---

## Surfaces

### Explore Daylight

<p align="center">
  <img src="docs/screenshots/explore-daylight.png" width="250" alt="Explore Daylight view of Mammoth Mountain and surrounding Mammoth Lakes and US-395 basemap" />
</p>

Sculpted high-contrast Daylight snow canvas combining offline resort trails, lifts, and contours with surrounding roads and terrain plus a quiet bottom-right **Base** quick-route pill.

### Explore Aerial

<p align="center">
  <img src="docs/screenshots/explore-aerial.png" width="250" alt="Explore Online Aerial View over Whistler Blackcomb with satellite imagery beneath crisp ski trails and lifts" />
</p>

Optional online **AERIAL** view layering satellite imagery strictly underneath white-haloed difficulty trails, amber double-black chutes, and high-contrast lifts.

### Route Preview

<p align="center">
  <img src="docs/screenshots/route-preview.png" width="250" alt="Route Preview sheet showing Avoiding 1 run banner, Queue Wait presets, 3 trade-off route cards, Preview pill, Start Navigation CTA, and AVOIDED trail hatch" />
</p>

Side-by-side **Fastest**, **Easier**, and **Fewest Lifts** (*No Flats*) route cards with live **Queue Wait** recalculation, active avoid management, `AVOIDED` trail hatching, and one-tap **Preview** or **Start Navigation**.

### Step Preview

<p align="center">
  <img src="docs/screenshots/nav-step-preview.png" width="250" alt="Step Preview interactive turn banner with Prev and Next dock, directional puck cone, START NAV, DETOUR, and EXIT" />
</p>

Zero-battery-drain interactive walkthrough with horizontal swipe or **Prev** / **Next** step controls, **START NAV** commit, **DETOUR**, and single-tap **EXIT**.

### Storm & Night Navigation

<p align="center">
  <img src="docs/screenshots/nav-night.png" width="250" alt="Storm Night navigation view showing dark low-glare canvas, lift labels, THEN next-step strip, DETOUR, and HOLD TO END" />
</p>

Low-glare **NIGHT** map theme for flat-light and night skiing featuring a **THEN** next-step strip, dashed uphill lift legs, **DETOUR**, and `700 ms` **HOLD TO END** protection.

### Watch, Packs & Settings

<p align="center">
  <img src="docs/screenshots/settings-watch.png" width="250" alt="Watch, Packs and Settings screen showing live Garmin fenix 7 bezel preview, Route Preview mode toggles, and pack settings" />
</p>

Live Garmin fēnix 7 alert preview (**Clean Text** vs. **Emoji Difficulty**), **Route Preview & Simulation** controls, offline `.skipack` manager, and **Out-of-Resort World Map** toggle.

---

## Install

### Download a signed APK (recommended)

Grab the latest APK from [GitHub Releases](https://github.com/chen-ye/malamute/releases) on your Android device (Android 9+ / API 28+):

- **Tagged releases (`v*`):** Tested milestone builds (`malamute-<version>.apk`).
- **Rolling prerelease (`prerelease`):** Latest signed build from `main` (`malamute-prerelease.apk`).

Both release channels use the same signing key, so you can update directly in place without uninstalling.

### Or install over ADB

If you built or downloaded an APK locally and have ADB connected over USB or wireless debugging:

```bash
adb connect <device-ip>:<port>
adb install -r path/to/malamute.apk
```

*(Plain debug builds use a debug keystore, so switching between them and a signed GitHub Release APK requires uninstalling first—unless you install locally with `./scripts/install-debug.sh`; see [Development, Testing & Screenshots](./docs/development.md).)*

---

## Quick start

1. **Install Malamute** on your Android 9+ device from [GitHub Releases](https://github.com/chen-ye/malamute/releases) (or over ADB).
2. **Download a resort pack:** Tap the gear icon in the top-right chip row to open **Watch, Packs & Settings**, then tap **GitHub Releases** to fetch Mammoth Mountain, Palisades Tahoe, or Whistler Blackcomb—or tap **Import `.skipack`** to load a local pack file.
3. **Set your Rider Profile:** Tap your profile chip below the search bar to select **Skier** or **Snowboarder**, **Max Difficulty**, **Avoid Catwalks** / **Avoid Surface Lifts**, **Metric** / **Imperial** units, and your default **Lift Queue Wait**.
4. **Plan, preview, or detour:** Tap any run, lift, lodge, the search bar, or the **Base** pill to compare routes, step through turns with **Preview** (or tap **Start Navigation** for live GPS), and tap **Avoid** or **DETOUR** anytime to route around runs or lifts you want to skip.
5. **Optional Garmin watch & helmet headset:** Keep **Watch Turn Alerts** enabled in Settings (on your fēnix 7, enable `Smart Notifications > During Activity > Apps` and allow Malamute to bypass phone Do Not Disturb), and optionally toggle **Capture BT Media Button** if you want helmet headset buttons to repeat or mute spoken cues.

---

## Supported resorts

| Resort | Region | Grading | Coverage & Pack Size |
|---|---|---|---|
| **Mammoth Mountain** (`mammoth`) | California, USA | `NA` | 3,100 nodes · 6,724 edges · 80 POIs · 2.7 MB |
| **Palisades Tahoe** (`palisades`) | California, USA | `NA` | 4,279 nodes · 14,492 edges · 13 bowls · 94 POIs · 3.4 MB |
| **Whistler Blackcomb** (`whistler`) | British Columbia, Canada | `NA` | 21,211 nodes · 61,148 edges · 71 bowls · 276 POIs · 5.2 MB |

Want to compile `.skipack` bundles for another mountain or apply trail curation patches? See [Architecture & Pack Compiler](./docs/architecture.md).

---

## Offline guarantees & permissions

- **Zero accounts or tracking:** Malamute requires no login, collects no analytics or telemetry, and never records fitness or vertical-feet history.
- **100% offline on-mountain core:** Resort trail/lift maps, contours, terrain shading, search, turn-by-turn routing, personal detours, spoken voice guidance, and Garmin watch turn notifications run entirely on-device from `.skipack` archives.
- **Opt-in online features:**
  - **GitHub Releases sync:** Fetches `manifest.json` and `.skipack` bundles over HTTPS (with SHA-256 checksum verification) only when you tap **GitHub Releases** or update a pack.
  - **Out-of-Resort World Map:** Toggleable in **Watch, Packs & Settings** (on by default); streams surrounding roads, lakes, towns, and global hillshade outside resort borders when connected and never blocks offline use inside a resort.
  - **Online Aerial View (`AERIAL`):** Opt-in via the map lighting rail (`DAY` → `AERIAL` → `NIGHT`); streams Esri World Imagery beneath offline ski trails and falls back cleanly to cached tiles when offline.
- **Android permissions explained:**
  - **Location (`ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION`):** Requested when starting live navigation to snap your position to trails and lifts and trigger turn and summit-unload cues.
  - **Foreground Service (`FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_LOCATION`):** Keeps live navigation, GPS tracking, and voice/watch cues running reliably with the phone zipped in a jacket pocket.
  - **Notifications (`POST_NOTIFICATIONS`):** Required on Android 13+ for the active pocket-navigation notification (with quick **Repeat** and **Mute** controls) and discrete Garmin watch turn alerts.
  - **Network (`INTERNET`, `ACCESS_NETWORK_STATE`):** Used solely for user-initiated GitHub Releases pack downloads and the optional **Out-of-Resort World Map** / **Aerial** layers.
  - **Bluetooth helmet audio:** Voice prompts play over Android's standard navigation audio stream without extra Bluetooth runtime permissions; headset media buttons stay untouched for music unless you enable **Capture BT Media Button** in Settings.

---

## Documentation

- **For Riders**
  - [Rider Guide: Packs, Watch Setup & Controls](./docs/rider-guide.md) — Map views, orientation modes, Step Preview vs. High-Fidelity Sim, `.gpx` replay, personal detours, Bluetooth headset controls, and Garmin fēnix 7 setup
- **For Developers**
  - [Architecture & Pack Compiler](./docs/architecture.md) — System topology, `.skipack` SQLite & tile contract, `malamute-pack` build/validate/manifest CLI, curation patches, and Android package boundaries
  - [Development, Testing & Screenshots](./docs/development.md) — Prerequisites, `pytest` & Gradle verification, release signing, `./scripts/install-debug.sh`, `./scripts/capture-screenshots.sh`, and CI/release workflows
  - [Design System (`DESIGN.md`)](./DESIGN.md) — *Dolomiti Alpenglow* palette, typography, glove ergonomics, and UI component contracts
  - [Product Spec (`PRODUCT.md`)](./PRODUCT.md) — Positioning, operating context, accessibility rules, and explicit non-goals
  - [Implementation Plan (`docs/PLAN.md`)](./docs/PLAN.md) — Milestone plan (`M1`–`M5`) and verification gates

---

## License

[MIT](LICENSE)
