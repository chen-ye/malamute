# Rider Guide: Packs, Watch Setup & Controls

Complete on-mountain manual for configuring resort packs, choosing map views and orientation modes, previewing or simulating routes, managing personal detours, using helmet Bluetooth audio, and pairing Garmin fēnix 7 notifications.

---

## 1. Resort Packs & Rider Profile

### Installing & Switching Resort Packs

Open **Watch, Packs & Settings** from the gear button on the right side of the Explore status row (or tap the active pack pill such as `● Whistler`):

- **GitHub Releases (recommended):** Tap **GitHub Releases** to sync the latest `manifest.json` catalog (defaults to `latest`, falling back automatically to the rolling `prerelease` catalog), then tap any resort row marked **DOWNLOAD** or **UPDATE**. Downloads verify file size and SHA-256 checksums automatically before activating.
- **Custom feed URL:** Tap **Manifest URL** to point Malamute at a fork or custom static `.skipack` manifest (tap **Reset** anytime to restore the default feed).
- **Local file import:** Tap **Import `.skipack`** to pick a `.skipack` archive stored on your phone via Android's system file picker.
- **Switching packs:** Tap any installed pack card marked **OFFLINE** to make it **ACTIVE** and re-center the Explore map on that resort.

### Configuring Your Rider Profile

Tap the rider chip (`Skier · Max Black` / `Board · Max Blue`) below the Explore search bar (or tap **Rider Profile** inside Settings):

| Setting | Options | Effect on Routing & Display |
|---|---|---|
| **Discipline** | `Skier` \| `Snowboarder` | Switches the third trade-off card between **Fewest Lifts** and **No Flats**, and shapes catwalk avoidance. |
| **Max Difficulty** | `Green`, `Blue`, (`Red` on EU packs), `Black`, `2x Black` | Filters candidate routes so steep runs above your chosen tier are excluded when alternatives exist. |
| **Avoid Catwalks** | On \| Off | Penalizes flat traverses and narrow run-outs during route planning. |
| **Avoid Surface Lifts** | On \| Off | Skips T-bars, platters, and rope tows when chairlifts or gondolas can reach the destination. |
| **Units** | `Metric (m, km)` \| `Imperial (ft, mi)` | Updates turn distances, route vertical drops, spoken audio units, and watch alert units. |
| **Default Lift Queue Wait** | `Quiet 2m` \| `Normal 5m` \| `Busy 12m` | Sets your baseline chairlift/gondola boarding wait for route ETAs (can be adjusted per-route in Route Preview). |

---

## 2. Map Views & Orientation Modes

### Lighting & Imagery Cycle (`DAY` → `AERIAL` → `NIGHT`)

Map surfaces intentionally stay independent from Android's system dark mode so bright daylight slopes never turn unreadable in snow glare. Tap the middle button on the right-edge map rail to cycle views:

| Mode | Rail Label | Offline Behavior | Best For |
|---|---|---|---|
| **Alpine Daylight** | `DAY` | 100% offline inside resort pack (optional world roads/relief outside) | Sunny days, bright snow glare, and tinted ski goggles. |
| **Online Aerial View** | `AERIAL` | Streams Esri satellite imagery beneath offline ski trails; falls back to cached tiles + `#121922` bed with an offline indicator badge if disconnected | Visual ridge, chute, and tree-line orientation when you have signal. |
| **Storm / Flat-Light** | `NIGHT` | 100% offline low-glare `#10151C` canvas (optional world roads/relief outside) | Overcast storm days, twilight, dusk, and night skiing. |

*(Non-map screens—Search, Rider Profile, Pack Manager, and Watch, Packs & Settings—automatically follow Android's system Light/Dark theme.)*

### Out-of-Resort World Map

Enabled by default via **Out-of-Resort World Map** in **Watch, Packs & Settings** (`Stream roads, lakes, towns & relief outside resort packs`):

- Renders surrounding highways, towns, lakes, and terrain hillshade around resort borders in `DAY` and `NIGHT` modes (and gives context before any `.skipack` is loaded).
- Automatically masks external hillshade inside the active resort pack boundary so offline resort terrain shading never double-darkens.
- Turn it off in Settings if you want strictly offline resort cartography with zero out-of-resort map requests.

### Orientation Modes (`BASE`, `N-UP`, `CRS`)

Tap the top button on the right-edge map rail to change how the map rotates:

- **Explore screen:** Defaults to **Base-Down (`BASE`)** whenever a resort has vertical relief (otherwise **North-Up (`N-UP`)**), and toggles `BASE` ↔ `N-UP`. Base-Down aligns the resort's base area toward the bottom of your screen so trail forks read downhill naturally like a trail map.
- **Active Navigation, Step Preview & Simulation:** Starts in **Course-Up (`CRS`)**, keeping your downhill travel direction pointing toward the top of the screen. Tapping cycles `CRS` → `N-UP` → `BASE` → `CRS`.
- **Re-centering (`CENTER`):** Dragging or panning the map manually switches into free pan and reveals a **CENTER** rail button; tap **CENTER** to snap back to tracking mode.

---

## 3. Search, Route Planning & Trade-Offs

### Picking a Destination

- **Quick Base shortcut:** Tap the quiet bottom-right **`Base · <Lot>`** capsule in Explore to immediately preview routes back to the resort base or parking area.
- **Tap on the map:** Tap any trail, lift, or lodge directly on the 2D map to open its detail card (`SelectedFeatureCard`), then tap **Route here** (**Route anyway** if previously avoided or on hold) or **Avoid**. Press Android Back to dismiss.
- **Search Overlay:** Tap `"Search lifts, runs, lodges, GPS..."` at the top of Explore to access:
  - **Back to Base / Car** quick card
  - **Pick Pin on Map** (`Tap any trail, lift, or spot on the map`)
  - **Pasted GPS Coordinates** (paste `lat, lon` directly into search to route to a meeting point)
  - Categorized **Lifts**, **Runs & Bowls**, and **Lodges & POIs** (annotated with `CLOSED`, `ON HOLD`, or `AVOIDED` badges where active)

### Route Preview & Trade-Off Cards

The **Route Preview** sheet frames all candidate paths over the upper map and offers:

- **Queue Wait Pills (`Quiet 2m` | `Normal 5m` | `Busy 12m`):** Adjusting wait time recomputes total ETAs live—for example, a 0-lift traverse can become faster than a 1-lift route when lifts are **Busy 12m**.
- **3 Side-by-Side Route Cards:**
  - **Fastest:** Lowest total time given your selected Queue Wait.
  - **Easier:** Lowest maximum trail difficulty available to your destination.
  - **Fewest Lifts / No Flats:** Minimizes uphill lifts (and flat catwalks for snowboarders).
  - Each card shows the max difficulty emblem, tabular ETA, lift count, distance, vertical drop, and a proportional color-coded leg ribbon (slate for lifts, difficulty colors for downhill runs).
- **Expandable `Route steps`:** Tap `Route steps` to inspect coalesced turn steps and diverging forks, tap **Avoid** on any individual segment, or tap the trailing **Preview** / **Sim** pill (or any individual step) to launch into walkthrough or simulation mode.

---

## 4. Step Preview vs. High-Fidelity Simulation & `.gpx` Replay

Choose your default **Preview** mode in **Watch, Packs & Settings → Route Preview & Simulation**:

| Capability | `Step Preview` (Default) | `High-Fidelity Sim` | `Live` (`Start Navigation`) |
|---|---|---|---|
| **GPS & Foreground Service** | Off (zero background battery draw) | Simulated GPS stream | Live device GPS + FGS |
| **Voice & Garmin Watch Alerts** | Silent | Active (full voice cues + watch buzzes) | Active |
| **Top Dock** | `Prev \| Step X / N \| Next` (plus horizontal swipe) | `SIM 1x/3x/5x \| Pause/Play \| Next` | Active turn banner + `THEN` strip |
| **Bottom Controls** | `START NAV` · `DETOUR` · single-tap `EXIT` | `REPEAT` · `MUTE` · `DETOUR` · `HOLD TO END` | `REPEAT` · `MUTE` · `DETOUR` · `HOLD TO END` |

### Using `.gpx` Track Replay

When **High-Fidelity Sim** is selected in **Watch, Packs & Settings**, a **Replay .gpx Track** button appears under **Default Speed** (`1x` | `3x` | `5x`):

1. Load the resort pack that matches your `.gpx` recording.
2. Select **High-Fidelity Sim** and pick your playback speed (`1x`, `3x`, or `5x`).
3. Tap **Replay .gpx Track** and choose a `.gpx` file via Android's file picker to desk-test spoken turns, lift unload prompts, and Garmin watch notifications before traveling.

---

## 5. On-Mountain Controls, Lock Screen & Chairlift Quiet Mode

### Corner Glove Action Pads (`LIVE` & `HIGH_FIDELITY_SIM`)

Primary navigation buttons anchor to the bottom-left and bottom-right corners (`64 dp` tall, `96 dp+` wide) so the center trail map stays clear:

- **REPEAT** (bottom-left): Re-speaks the live distance to your next turn—or, while riding a chairlift, speaks the unload side, next run, and minutes remaining.
- **MUTE / MUTED** (bottom-left): Mutes or unmutes spoken voice cues silently with haptic click feedback.
- **DETOUR** (bottom-right): Single-tap avoids your current run or upcoming leg, recalculates a bypass route immediately, announces the new leg, and displays a 5-second **UNDO** bar.
- **HOLD TO END** (bottom-right): Requires holding continuously for **`700 ms`** while a bottom progress bar fills so pocket friction or mitten bumps never end navigation accidentally (a quick tap flashes `"Hold 0.7s to end navigation"`).

### Chairlift Quiet Mode

When you board a lift or gondola, the urgent turn banner smoothly swaps into **Chairlift Quiet Mode**:

- Displays the lift name, a calm **`QUIET MODE`** badge, **`Unload alert ready`** status, a lift progress bar, and your summit preparation line (for example, `UNLOAD LEFT → Meadowlark` with estimated ride time remaining).
- Voice cues stay quiet during the ride after confirming `"On <LiftName>."`, then wake ~100–140 m before the top bullwheel with your unload side and next trail.

### Lock-Screen Navigation (`Allow Lock-Screen Nav`)

Enable **Allow Lock-Screen Nav** in **Watch, Packs & Settings** to show Malamute's navigation banner directly over Android's lock screen (`LOCK SCREEN · MAP PAN LOCKED`):

- Enlarges the primary turn distance for 1-second glance legibility.
- Locks map pan, pinch-zoom, and rotation gestures so snow, jacket pockets, or mittens cannot drag the map away from your position (touching the map shows `"Unlock phone to pan map"`).
- Keeps **REPEAT**, **MUTE**, **DETOUR**, **HOLD TO END**, and the orientation cycle active while hiding map lighting and search distractions.

---

## 6. Personal `Avoid` & `DETOUR` Management

You can mark runs or lifts to avoid from three places:

1. **Explore map:** Tap any run or lift → tap **Avoid** on the bottom card.
2. **Route Preview:** Expand **Route steps** → tap **Avoid** on any trail or lift row.
3. **Active Navigation / Preview:** Tap the **DETOUR** corner pad.

- **Visual separation:** Personal avoids render with a dashed Slate `AVOIDED` overlay, visually distinct from official resort `CLOSED` crimson barriers and `ON HOLD` indicators.
- **5-second safety net:** Avoiding a feature docks a dark **UNDO (5s)** banner above the bottom controls so accidental taps are reversible in one tap.
- **Managing avoids:** Whenever one or more items are avoided, Explore shows an **`N avoided`** chip in the top row and Route Preview shows an **`Avoiding N run(s)/lift(s) · Manage`** banner. Tapping either opens **Avoided This Session** where you can **Allow** individual items or **Clear all**.

---

## 7. Helmet Voice & Bluetooth Media Buttons

- **Bluetooth wake padding:** When audio focus starts after silence, Malamute sends a `180 ms` silent wake frame before speaking so Bluetooth helmet pucks wake cleanly without clipping the first word of a turn prompt, while ducking background music gently and releasing focus as soon as the prompt finishes.
- **Notification controls:** The active navigation notification in Android's shade exposes quick **Repeat** and **Mute** action buttons.
- **Capture BT Media Button** *(Settings, off by default)*:
  - Leave **off** if you listen to Spotify/music on the mountain and want helmet headset buttons to control playback normally.
  - Turn **on** during navigation to route headset media buttons to Malamute:
    - **Play / Play-Pause / Headset Hook / Next Track:** Repeats the current spoken guidance cue.
    - **Pause / Stop / Previous Track / Volume Mute:** Toggles voice mute on or off, playing a two-note **descending** chime when muted and an **ascending** chime when unmuted so you never have to pull out your phone to check mute state.

---

## 8. Garmin fēnix 7 Setup & Alert Formats

Malamute mirrors only actionable navigation alerts (**Turn**, **Lift Unload**, and **Detour/Reroute**) to a dedicated high-priority alert channel while keeping the persistent Android Foreground Service card silent and local-only—so your watch buzzes only when a junction, unload, or reroute happens.

### Watch & Phone Setup Checklist

1. **Garmin Connect:** Ensure **Malamute** is enabled under **Settings → Notifications → App Notifications** in the Garmin Connect app on your phone.
2. **Garmin fēnix 7 Watch Settings:** On your watch, open **Settings → Notifications & Alerts → Smart Notifications → During Activity** and set it to **Show All** or **Apps** (do *not* leave it on **Calls & Texts Only**, or navigation alerts will be suppressed while recording a Ski/Snowboard activity).
3. **Phone Do Not Disturb Bypass:** Open **Watch, Packs & Settings** in Malamute and tap **Notification & DND Settings** to confirm notifications are enabled and allow Malamute to bypass phone Do Not Disturb.

### Watch Alert Format Options

Inside **Watch Turn Alerts** you can preview **Turn**, **Unload**, and **Avoid** messages on a live fēnix 7 bezel preview and switch formats:

| Format | Default | Title / Body Budget | Example (`Turn` / `Unload` / `Avoid`) |
|---|---|---|---|
| **Clean Text** | Yes | `<= 26` chars / `<= 55` chars (strict ASCII + `·`, zero `?` tofu glyphs on fēnix 7) | `RIGHT · 120m` / `Meadowlark (Blue) · Next: Panorama Exp` |
| **Emoji Difficulty** | No | `<= 26` chars / `<= 55` chars (adds `🟢`, `🟦`, `🔴`, `⬛`, `🟧`; avoids broken arrow emojis; reserves `⛔` strictly for official resort closures) | `Meadowlark 🟦 · Next: Panorama Exp` / `AVOID: Meadowlark` / `Via Timberline (+2m)` |

Turn **Watch Turn Alerts** off in Malamute anytime if you want to silence wrist buzzes for a session without editing Garmin Connect permissions.
