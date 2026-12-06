# Malamute

Personal-first 100% offline Android ski-resort voice and visual turn-by-turn navigation, built as a pure wayfinding companion to a Garmin wrist fitness tracker.

## Highlights

- **100% Offline Resort Packs (`.skipack`):** Self-contained resort archives bundling a SQLite routing graph (`graph.sqlite`), 2D vector ski cartography (`vector.mbtiles`), Terrarium DEM relief (`terrain_dem.mbtiles`), and Alpine Daylight / Storm Night MapLibre styles (`MapLibre Native 13.8.0`).
- **Ski-Aware Routing & Detours:** Surface-only virtual edge splitting, mid-lift `Cabin(i+1)` rerouting, `area=yes` bowl routing, 3 trade-off cards (*Fastest*, *Easier*, *Fewest Lifts*), live Queue Wait presets (`Quiet 2m` / `Normal 5m` / `Busy 12m`), and 1-tap `DETOUR` / `Avoid` with 5-second undo (`GraphOverlay` separation between personal avoids, live holds, and official resort closures).
- **Glove-First Navigation (`Ferrostar 0.60.0`):** Unified `NavigationScreen` supporting `LIVE`, interactive `STEP_PREVIEW`, and `HIGH_FIDELITY_SIM` (with `.gpx` replay), oversized corner glove pads, `700 ms` hold-to-end protection, optional `showWhenLocked` lock-screen mode, and optional online Esri World Imagery aerial underlay (`DAY → AERIAL → NIGHT`).
- **Voice V3 & Garmin Fenix 7 Alerts:** Host-owned `TextToSpeech` with `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`, `180 ms` Bluetooth wake silence buffer, Bluetooth media-button earcons, and discrete Fenix 7-safe Channel 2 turn alerts.

## Repository Layout

- `compiler/` — Python `uv`-managed `.skipack` compiler CLI (`malamute-pack`), OSM curation patches, pinned fixtures, and `pytest` topology suite.
- `android/` — Native Kotlin + Jetpack Compose Android application (`com.malamute.ski`).
- `scripts/install-debug.sh` — Local Gradle wrapper helper for debug/release installs and signing.
- `docs/PLAN.md`, `DESIGN.md`, `PRODUCT.md` — Architecture plan, visual design system, and product specification.

## Prerequisites

- **Pack Compiler (`compiler/`):** Python `3.12` or `3.13`, [`uv`](https://docs.astral.sh/uv/), [`tippecanoe` / `tile-join` / `tippecanoe-decode`](https://github.com/felt/tippecanoe), and [`pmtiles`](https://github.com/protomaps/go-pmtiles).
- **Android (`android/`):** JDK 21 and Android SDK (`compileSdk 36`, `minSdk 28`). Configure `ANDROID_HOME` or `android/local.properties` (`sdk.dir=~/Library/Android/sdk`).

## 1. Build Offline Resort Packs (`.skipack`)

Several Android unit and instrumentation tests load compiled `.skipack` bundles from `compiler/build/`. Build the resort packs and run the compiler suite before running `./gradlew testDebugUnitTest`:

```bash
cd compiler
uv sync --extra dev --frozen
uv run pytest -v

python3 -c '
import gzip
from pathlib import Path
Path("cache/osm").mkdir(parents=True, exist_ok=True)
for rid in ("mammoth", "palisades", "whistler"):
    gz = Path(f"fixtures/{rid}.osm.xml.gz").read_bytes()
    Path(f"cache/osm/{rid}.osm.xml").write_bytes(gzip.decompress(gz))
'

for rid in mammoth palisades whistler; do
  uv run malamute-pack fetch "$rid" --cache-dir cache
  uv run malamute-pack build "$rid" --osm-xml "cache/osm/${rid}.osm.xml" --dem-cache cache/dem --out-dir build --patches "patches/${rid}.yaml"
  uv run malamute-pack validate "build/${rid}.skipack"
done

uv run malamute-pack manifest --build-dir build --out build/manifest.json
```

## 2. Build, Test & Lint Android

From the repository root:

```bash
./android/gradlew -p android testDebugUnitTest lintDebug assembleDebug --console=plain
```

Run instrumentation tests on a connected device or booted emulator:

```bash
ANDROID_SERIAL=emulator-5554 ./android/gradlew -p android connectedDebugAndroidTest --console=plain
```

## 3. Release Signing & `scripts/install-debug.sh`

`android/app/build.gradle.kts` enables the `release` signing config (and release-signed debug builds) when signing credentials are supplied via Gradle properties (`-PkeystorePath`, `-PkeystorePassword`, `-PkeyAlias`, `-PkeyPassword`) or environment variables (`OPENCHAMBER_KEYSTORE_PATH`, `OPENCHAMBER_KEYSTORE_PASSWORD`, `OPENCHAMBER_KEY_ALIAS`, `OPENCHAMBER_KEY_PASSWORD`), with optional version overrides (`OPENCHAMBER_VERSION_CODE`, `OPENCHAMBER_VERSION_NAME`).

Use `./scripts/install-debug.sh` to build or install locally:

```bash
# Installs debug APK onto a connected device/emulator
./scripts/install-debug.sh

# Pass any Gradle tasks (e.g., assembleRelease)
./scripts/install-debug.sh assembleRelease
```

When 1Password CLI (`op`) is installed, signed in, and `signing.env.op` is present, `scripts/install-debug.sh` resolves release signing credentials automatically; otherwise, it logs a warning and falls back cleanly to standard debug or unsigned release `./android/gradlew -p android` builds.

## License

[MIT](LICENSE)
