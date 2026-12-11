# Rider Guide: Packs, Watch Setup & Controls

On-mountain guide for configuring resort packs, choosing map views and orientation modes, previewing or simulating routes, managing personal detours, using helmet Bluetooth audio, and setting up smartwatch-friendly notifications.

---

## 1. Resort Packs & Rider Routing

### Installing & Switching Resort Packs

Open **Settings** from the gear button on the right side of the Explore status row and scroll to **Maps & Resort Packs** (or tap the active pack pill such as `● Mammoth Mountain` to open the pack sheet directly):

- **Catalog sync (recommended):** Tap **Sync catalog** to fetch the latest `manifest.json` catalog (defaults to the `packs` release tag, falling back automatically to the rolling `prerelease` catalog), then tap any resort row marked **Download** or **Update**. Downloads verify file size and SHA-256 checksums automatically before installing, and multiple packs can be queued at once.
- **Show all packs:** When more than three packs are listed inside **Settings → Maps & Resort Packs**, tap **Show all N packs** to expand the full list.
- **Custom feed URL:** Expand **Preview & Desk Testing → Desk Testing & Custom Feed** in **Settings** (or tap **Custom pack feed URL** at the bottom of the pack sheet) to point Malamute at a fork or custom static `.skipack` manifest (tap **Reset** anytime to restore the default feed).
- **Local file import:** Tap **Import file** to pick a `.skipack` archive stored on your phone via Android's system file picker.
- **Switching packs:** Tap any installed pack row to make it **Active** and re-center the Explore map on that resort.
- **Removing packs:** Tap the delete icon on any installed pack row in **Offline Resort Packs** or **Settings → Maps & Resort Packs** and confirm **Remove** in the dialog to delete its offline maps and routing data (removing the active pack automatically switches to another installed pack if one is available).

### Configuring Rider & Routing

Open **Settings** from the gear button in the top-right of Explore and scroll to **Rider & Routing** (tapping **Back** or **Done** returns directly to the map):

| Setting | Options | Effect on Routing & Display |
|---|---|---|
| **Rider Preset** | `Skier` \| `Snowboarder` | Sets defaults (`Skier` keeps flats & surface lifts on; `Snowboarder` turns on **Avoid Flats** and **Avoid T-Bars** and renames the third trade-off card **No Flats**) while preserving your mogul and glade toggles. Tap **Reset** whenever customised to return to preset defaults. |
| **Max Difficulty** | `Green`, `Blue`, (`Red` on EU packs), `Black`, `2x Black` | Filters candidate routes so steep runs above your chosen tier are excluded when alternatives exist. Also adjustable directly in Route Preview. |
| **Avoid Flats / Catwalks** | On \| Off | Penalizes flat traverses and narrow run-outs during route planning. |
| **Avoid T-Bars & Surface Lifts** | On \| Off | Skips T-bars, platters, and rope tows when chairlifts or gondolas can reach the destination. |
| **Avoid Mapped Moguls** | On \| Off | Applies a soft penalty so groomed lines are preferred over mapped mogul runs while still keeping them open when no other route exists. |
| **Avoid Glades** | On \| Off | Applies a soft penalty so open runs are preferred over mapped tree runs and gladed terrain while keeping them open when needed. |
| **Default Lift Wait** | `Quiet 2m` \| `Normal 5m` \| `Busy 12m` | Sets your baseline chairlift/gondola boarding wait for route ETAs (can be adjusted inline in Route Preview whenever a candidate route uses lifts). |
| **Units** | `Metric (m, km)` \| `Imperial (ft, mi)` | Updates turn distances, elevations, route vertical drops, spoken audio units, and watch alert units. |

---

## 2. Map Views & Orientation Modes

### Lighting & Imagery Cycle (`DAY` → `AERIAL` → `NIGHT`)

Map surfaces stay independent from Android's system dark mode so bright daylight slopes remain readable in snow glare. Tap the middle button on the right-edge map rail to cycle views:

| Mode | Rail Label | Offline Behavior | Best For |
|---|---|---|---|
| **Alpine Daylight** | `DAY` | 100% offline inside resort pack (optional world roads/relief outside) | Sunny days and bright snow. |
| **Online Aerial View** | `AERIAL` | Streams Esri satellite imagery beneath offline ski trails; falls back to cached tiles + `#121922` bed with an offline indicator badge if disconnected | Visual ridge, chute, and tree-line orientation when connected. |
| **Storm / Flat-Light** | `NIGHT` | 100% offline low-glare `#10151C` canvas (optional world roads/relief outside) | Overcast storm days, twilight, dusk, and night skiing. |

*(Non-map screens—Search, Offline Resort Packs sheet, Avoided This Session sheet, and Settings—automatically follow Android's system Light/Dark theme.)*

### Out-of-Resort World Map, Route Clarity & Location Breadcrumbs

Under **Settings → Maps & Resort Packs**, six toggles and controls govern surrounding map context, active route legibility, and same-day GPS breadcrumbs:

- **Out-of-Resort World Map** *(on by default)*: Renders surrounding highways, towns, lakes, and terrain hillshade around resort borders in `DAY` and `NIGHT` modes (and provides basemap context before any `.skipack` is loaded), while automatically masking external hillshade inside the active resort pack boundary so offline resort terrain shading never double-darkens. Turn it off for strictly offline resort cartography with zero out-of-resort map requests.
- **Show Trail Color on Route** *(on by default)*: Shows each run's difficulty color (Green, Blue, Red, Black, Double-Black dashed) framed inside a crisp white/dark separator collar and a magenta highlight halo, paired with dashed steel lift segments, haloed directional chevrons, and prioritized inline route labels. Turn it off for a classic solid magenta route line.
- **Dim Off-Route Trails** *(on by default)*: Softens distant unrelated runs and lifts (`~55–60%` opacity, and attenuates breadcrumbs to `0.72×`) while previewing or navigating so your route and upcoming fork branches stay clear, without ever dimming cliffs, closures, avoids, or pins. Turn it off to keep all map trails at `100%` brightness.
- **Location Breadcrumbs** *(on by default)*: Shows today's on-resort GPS trail as a Glacier Teal (`BreadcrumbTeal`) cased thread with dotted beads that fade gently across 4 age buckets (`<= 30m`, `<= 90m`, `<= 180m`, `> 180m`), split cleanly across `> 45 s` / `> 200 m` pauses, and reset automatically at `04:00` local time. While Malamute is open in Explore (or during live navigation), valid `GPS_PROVIDER` fixes inside the resort pack bounds record automatically without running a background service.
- **Clear Today's Breadcrumbs**: Removes today's saved breadcrumb track for the active resort after confirmation.
- **Track Location in Pocket** *(off by default; requires Location Breadcrumbs ON)*: Opt-in Pocket Mode foreground service that keeps recording breadcrumbs when your phone is locked or in a jacket pocket outside active navigation, posting a static silent notification (`Malamute · Pocket breadcrumbs active`) with a 1-tap **Stop** button directly in Android's notification shade (never firing watch alerts).

### Orientation Modes (`BASE`, `N-UP`, `CRS`)

Tap the top button on the right-edge map rail to change how the map rotates:

- **Explore screen:** Defaults to **Base-Down (`BASE`)** whenever a resort has vertical relief (otherwise **North-Up (`N-UP`)**), and toggles `BASE` ↔ `N-UP`. Base-Down aligns the resort's base area toward the bottom of your screen so trail forks read downhill naturally like a trail map.
- **Active Navigation, Step Preview & Simulation:** Starts in **Course-Up (`CRS`)**, keeping your downhill travel direction pointing toward the top of the screen. Tapping cycles `CRS` → `N-UP` → `BASE` → `CRS`.
- **Re-centering (`CENTER`):** Dragging or panning the map manually switches into free pan and reveals a **CENTER** rail button; tap **CENTER** to snap back to tracking mode.

---

## 3. Search, Route Planning & Trade-Offs

### Picking a Destination

- **Quick Base shortcut:** Tap the bottom-right **`Base · <Lot/Lodge>`** capsule in Explore to immediately preview routes back to the resort base or parking area.
- **Tap on the map:** Tap any trail, lift, lodge, restaurant, peak, or parking icon/label directly on the 2D map to open its card. Runs and bowls display attribute badges (**Gladed**, **Moguls**, **Lit**) plus **Avoid** and **Route here** (**Route anyway** if previously avoided or on hold); **lifts** display **Route to Lift** + **Lap Lift** (to start a **Guided Lift Loop**) above **Avoid**; lodges and landmarks show their category, elevation (such as `Lodge · 684 m`), semantic capability badges (**Restrooms**, **Dining**, **Ski Patrol**, **First Aid**, **Info**, etc.), and hosted venues (`Inside: ...`) with a full-width **Route here** button; bare terrain taps display an offline elevation, slope, and aspect readout (`ELEV`, `SLOPE`, `ASPECT` in 3 columns, shifting to `ELEV`/`ASPECT` above `SLOPE` at `1.1×+` text scale) sampled from the resort pack DEM. Press Android Back to dismiss.
- **Search Overlay:** Tap `"Search lifts, runs, lodges, restrooms, GPS..."` at the top of Explore to access:
  - **Back to Base / Car** quick card
  - **Pick Pin on Map** (`Tap any trail or spot`)
  - **Quick Category Chips** (`Restrooms`, `Food & Lodges`, `Patrol & Aid`, `Parking`, `Shuttle`, `Tickets & Shop`, automatically hiding categories absent from the active resort)
  - **Pasted GPS Coordinates** (paste `lat, lon` directly into search to route to a meeting point)
  - Categorized **Lifts**, **Runs & Bowls**, and **Lodges & Landmarks** (or nearest-first consolidated lodges, eateries with restrooms, and standalone facilities with distance and elevation, plus `CLOSED`, `ON HOLD`, or `AVOIDED` badges where active)

### Route Preview & Trade-Off Cards

The **Route Preview** sheet displays a pure destination icon header (`←`, the destination's landmark/difficulty/lift/base icon, and destination name), frames all candidate paths over the upper map (drawing your selected route in magenta-haloed difficulty segments—or a solid magenta route line if **Show Trail Color on Route** is off—and unselected alternate routes as solid cased plum-slate lines so they never mimic dashed chairlifts), and offers:

- **1-Row `MAX` Difficulty Bar & Inline Routing Rules (`Tune`):** Tap any difficulty tier to raise or lower your max difficulty cap on the spot, or tap the **Tune** button (marked with an active dot when any routing rule or Snowboarder preset is on) to expand the inline routing tray with **[Skier | Snowboarder]**, **Avoid Flats**, **Avoid T-Bars**, **Avoid Moguls**, **Avoid Glades**, and **Reset**.
- **Up to 3 Deduplicated Route Cards:**
  - **Fastest:** Lowest total time given your assumed lift wait.
  - **Easier:** Lowest maximum trail difficulty available to your destination.
  - **Fewest Lifts / No Flats:** Minimizes uphill lifts (and flat catwalks for snowboarders).
  - When two or all three strategies follow the same physical sequence of named trails and lifts (ignoring short connectors or slivers), Malamute collapses duplicate options into a 1- or 2-card layout with a combined card title (such as **Fastest • No Flats**, **Easier • Fewest Lifts**, or **Best overall** when all three match) rather than repeating near-identical cards.
  - Each card shows the max difficulty emblem, tabular ETA, lift count, distance, vertical drop, and a proportional leg ribbon using **hollow outlined capsules** for lifts, solid color bars (with centered dashes on double-black) for runs, and thin bars for walking connectors.
  - When no route fits your current settings, the empty card offers a one-tap recovery button (**Raise cap to 2x Black**, **Manage avoids**, or **Adjust routing rules**).
- **Assumed Lift Wait Footnote (`Assumed lift wait: Normal (5m)`):** Appears quietly beneath the route cards only when at least one candidate route rides a lift (hiding completely on zero-lift downhill routes). Tap it to expand **Quiet 2m**, **Normal 5m**, and **Busy 12m** presets and recalculate lift-dependent ETAs live—for example, a 0-lift traverse can become faster than a 1-lift route when lifts are **Busy 12m**.
- **Expandable `Route steps`:** Tap `Route steps` to inspect coalesced turn steps and diverging forks, tap **Avoid** on any individual segment, or tap the trailing **Preview** / **Sim** pill (or any individual step) to launch into walkthrough or simulation mode.

---

## 4. Step Preview vs. High-Fidelity Simulation & `.gpx` Replay

Choose your default **Preview** mode in **Settings → Preview & Desk Testing → Route Preview & Simulation**:

| Capability | `Step Preview` (Default) | `High-Fidelity Sim` | `Live` (`Start Navigation`) |
|---|---|---|---|
| **GPS & Foreground Service** | Off (no background battery draw) | Simulated GPS stream | Live `GPS_PROVIDER` (`LocationJumpGuard` + `RiderMotionTracker` lift vectors) + FGS (Explore breadcrumbs run foreground-only unless **Track Location in Pocket** is enabled) |
| **Voice & Watch Turn Alerts** | Silent | Active (full voice cues + watch alerts) | Active (also supports **Guided Lift Loop** + silent **Quiet Line Switch** within the lapped pod) |
| **Top Dock** | `Prev \| Step X / N \| Next` (plus horizontal swipe) | `SIM 1x/3x/5x \| Pause/Play \| Next` | Active turn banner + `THEN` strip (or `LAP` quiet mode / `"Line updated · back to <Lift>"`) |
| **Bottom Controls** | `START NAV` (or `START LAP`) · `DETOUR` · single-tap `EXIT` | `REPEAT` · `MUTE` · `DETOUR` · `HOLD TO END` | `REPEAT` · `MUTE` · `DETOUR` · `HOLD TO END` |

### Using `.gpx` Track Replay & Routing Diagnostics

Expand **Settings → Preview & Desk Testing → Desk Testing & Custom Feed** to access **Replay .gpx Track** (always available regardless of your selected preview mode):

1. Load the resort pack that matches your `.gpx` recording.
2. Optionally select **High-Fidelity Sim** to set your preferred playback **Default Speed** (`1x`, `3x`, or `5x`).
3. Tap **Replay .gpx Track** and choose a `.gpx` file via Android's file picker to desk-test spoken turns, lift unload prompts, and smartwatch notifications before traveling.

In the same **Settings → Preview & Desk Testing** card, **Routing Diagnostics** inspects a local-only `512 KB` (`2 x 256 KB`) `.jsonl` ring buffer recording route previews, reroutes, GPS jump rejections, and failures (`PREVIEW_NO_ROUTE`, `AUTO_REROUTE_FAILED`, `MANUAL_DETOUR_FAILED`) with **Share Log (.jsonl)** and **Clear** controls.

---

## 5. On-Mountain Controls, Lock Screen & Chairlift Quiet Mode

### Corner Glove Action Pads (`LIVE` & `HIGH_FIDELITY_SIM`)

Primary navigation buttons anchor to the bottom-left and bottom-right corners (`64 dp` tall, `96 dp+` wide) so the center trail map stays clear:

- **REPEAT** (bottom-left): Re-speaks the live distance to your next turn—or, while riding a chairlift, speaks the unload side, next run, and minutes remaining.
- **MUTE / MUTED** (bottom-left): Mutes or unmutes spoken voice cues silently with haptic click feedback.
- **DETOUR** (bottom-right): Single-tap avoids your current run or upcoming leg, recalculates a bypass route immediately, announces the new leg, and displays a 5-second **UNDO** bar.
- **HOLD TO END** (bottom-right): Requires holding continuously for **`700 ms`** while a bottom progress bar fills so pocket friction or mitten bumps never end navigation accidentally (a quick tap flashes `"Hold 0.7s to end navigation"`).

### Chairlift Quiet Mode & Guided Lift Loops (`Lap Lift`)

When you board a lift or gondola, the urgent turn banner swaps into **Chairlift Quiet Mode**:

- Displays the lift name, a **`QUIET MODE`** badge (replaced by a **`LAP`** badge in **Guided Lift Loop** mode), **`Unload alert ready`** status (or **`Quiet mode · Unload alert ready`** / **`Quiet mode · Returning to <Lift>`** during Lap transfer rides), a lift progress bar, and your true downstream unload target (for example, `UNLOAD LEFT → Meadowlark` or `Toward Roger's Ridge` with estimated ride time remaining).
- Voice cues stay quiet during the ride after confirming `"Riding on <LiftName>."`, then wake ~100–140 m before the top bullwheel with your unload side and next trail.
- **Guided Lift Loops (`Lap Lift`):** Switch between **Route to Lift** and **Lap Lift** on any lift card or in Route Preview (`Start Lap · <N> min`). In Lap Mode, arrival chimes are suppressed, returning via an alternate downhill run inside the same lift pod triggers a silent **Quiet Line Switch** (`"Line updated · back to <Lift>"`, zero `REROUTED` chatter), and returning to the lift base or re-boarding mid-lift rolls automatically into the next lap while honoring any active **DETOUR** avoids. `RiderMotionTracker` lift-vector matching also detects mid-lift rides in Explore and prevents downhill skiing directly beneath a lift line from falsely locking onto the lift.

### Lock-Screen Navigation

Enable **Lock-Screen Navigation** in **Settings → On-Mountain Controls** to show Malamute's navigation banner directly over Android's lock screen (`LOCK SCREEN · MAP PAN LOCKED`):

- Enlarges the primary turn distance for quick glance legibility.
- Locks map pan, pinch-zoom, and rotation gestures so snow, jacket pockets, or mittens cannot drag the map away from your position (touching the map shows `"Unlock phone to pan map"`).
- Keeps **REPEAT**, **MUTE**, **DETOUR**, **HOLD TO END**, and the orientation cycle active while hiding map lighting and search distractions.

---

## 6. Personal `Avoid` & `DETOUR` Management

You can mark runs or lifts to avoid from three places:

1. **Explore map:** Tap any run or lift → tap **Avoid** on the bottom card.
2. **Route Preview:** Expand **Route steps** → tap **Avoid** on any trail or lift row.
3. **Active Navigation / Preview:** Tap the **DETOUR** corner pad.

- **Visual separation:** Personal avoids render with a dashed Slate `AVOIDED` overlay, visually distinct from official resort `CLOSED` crimson barriers and `ON HOLD` indicators.
- **5-second safety net:** Avoiding a feature docks a dark **UNDO (5s)** banner above the bottom controls so accidental taps are reversible.
- **Managing avoids:** Whenever one or more items are avoided, Explore shows an **`N avoided`** chip in the top row and Route Preview shows an **`Avoiding N run(s)/lift(s) · Manage`** banner. Tapping either opens **Avoided This Session** where you can **Allow** individual items or **Clear all**.

---

## 7. Helmet Voice & Bluetooth Media Buttons

- **Bluetooth wake padding:** When audio focus starts after silence, Malamute sends a `180 ms` silent wake frame before speaking so Bluetooth helmet pucks wake cleanly without clipping the first word of a turn prompt, while ducking background music gently and releasing focus as soon as the prompt finishes.
- **Notification controls:** The active navigation notification in Android's shade exposes quick **Repeat** and **Mute** action buttons.
- **Bluetooth Media Button** *(**Settings → On-Mountain Controls**, off by default)*:
  - Leave **off** if you listen to music on the mountain and want helmet headset buttons to control playback normally.
  - Turn **on** during navigation to route headset media buttons to Malamute:
    - **Play / Play-Pause / Headset Hook / Next Track:** Repeats the current spoken guidance cue.
    - **Pause / Stop / Previous Track / Volume Mute:** Toggles voice mute on or off, playing a two-note **descending** chime when muted and an **ascending** chime when unmuted so you do not have to pull out your phone to check mute state.

---

## 8. Smartwatch Turn Alerts & Formats

Malamute sends actionable navigation alerts (**Turn**, **Lift Unload**, and **Detour/Reroute**) on a dedicated high-priority notification channel (**Watch Turn Alerts**) while keeping the persistent Android Foreground Service card silent and local-only—so your watch alerts only when a junction, lift unload, or reroute happens.

### Watch & Phone Setup Checklist

1. **Companion app permissions:** Ensure **Malamute** notifications are enabled in your smartwatch companion app (for example, Garmin Connect or Wear OS companion settings).
2. **During-activity alerts:** Enable app notifications during activities in your watch or companion app (not calls & texts only), so navigation alerts are not suppressed while recording a ski or snowboard activity.
3. **Phone Do Not Disturb bypass:** Open **Settings → Notifications & Watch** in Malamute and tap **Notification & DND Settings** to confirm notifications are enabled and allow Malamute to bypass phone Do Not Disturb.

### Watch Alert Format Options

Inside **Settings → Notifications & Watch** you can toggle **Watch Turn Alerts**, preview **Turn**, **Unload**, and **Avoid** messages on the watch preview, and toggle **Show Difficulty Symbols** (*"Might not work on all watches"*):

| Mode | Default | Title / Body Budget | Example (`Turn` / `Unload` / `Avoid`) |
|---|---|---|---|
| **Show Difficulty Symbols Off (Clean Text)** | Yes | `<= 26` chars / `<= 55` chars (plain ASCII + `·` for broad watch font compatibility) | `RIGHT · 120m` / `Meadowlark (Blue) · Next: Panorama Exp` |
| **Show Difficulty Symbols On** | No | `<= 26` chars / `<= 55` chars (adds `🟢`, `🟦`, `🔴`, `⬛`, `🟧`; avoids arrow emojis; reserves `⛔` strictly for official resort closures) | `Meadowlark 🟦 · Next: Panorama Exp` / `AVOID: Meadowlark` / `Via Timberline (+2m)` |

Turn **Watch Turn Alerts** off in **Settings** anytime to suppress watch alerts in-app without changing system or companion app permissions.
