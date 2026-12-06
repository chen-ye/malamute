# Development, Testing & Screenshots

Contributor setup for building `.skipack` resort bundles, running Python and Android test suites, signing local builds with `./scripts/install-debug.sh`, regenerating showcase screenshots, and understanding CI/release workflows.

---

## Prerequisites

- **Pack Compiler (`compiler/`):**
  - Python `3.12` or `3.13` (`requires-python = ">=3.12,<3.14"`; `.python-version` pins `3.12`)
  - [`uv`](https://docs.astral.sh/uv/)
  - [`tippecanoe`](https://github.com/felt/tippecanoe) (`tippecanoe`, `tile-join`, `tippecanoe-decode` — CI builds `2.79.0`)
  - [`pmtiles`](https://github.com/protomaps/go-pmtiles) (`go-pmtiles` — CI uses `v1.31.2`)
- **Android (`android/`):**
  - **JDK 21** (required for AGP `8.9.2` / Gradle compatibility; e.g., `mise install java@21` or Android Studio's bundled JBR)
  - **Android SDK** (`compileSdk 36`, `targetSdk 36`, `minSdk 28`). Export `ANDROID_HOME` or configure `android/local.properties`:
    ```properties
    sdk.dir=/Users/<you>/Library/Android/sdk
    ```

---

## 1. Pack Compiler Setup & Tests

Run the `compiler/` `pytest` suite (`19` tests covering 3-resort topology builds, station/bridge isolation, planar crossings, bowl CDT & cliff exclusions, patch validation/drift errors, `.osc` round-trips, `pmtiles` basemap merge, Overpass queries, and manifest SHA-256 verification):

```bash
cd compiler
uv sync --extra dev --frozen
uv run pytest -v
```

### Building `.skipack` Fixtures Required by Android Tests

Several Android unit tests (`testDebugUnitTest`) and instrumentation tests (`connectedDebugAndroidTest`) load compiled `.skipack` archives from `compiler/build/`. Build and validate the 3 pinned resort packs before running Android test suites:

```bash
cd compiler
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

---

## 2. Android Unit Tests, Lint & Builds

From the repository root:

```bash
./android/gradlew -p android testDebugUnitTest lintDebug assembleDebug --console=plain
```

On macOS if your default shell `java` is newer than JDK 21, pass `-Dorg.gradle.java.home` (or run via `./scripts/install-debug.sh`, which detects JDK 21 automatically):

```bash
./android/gradlew -p android \
  -Dorg.gradle.java.home="$(mise where java@21)" \
  testDebugUnitTest lintDebug assembleDebug --console=plain
```

To run Android instrumentation tests on a connected physical device or booted emulator:

```bash
ANDROID_SERIAL=emulator-5554 ./android/gradlew -p android connectedDebugAndroidTest --console=plain
```

### Android Test Suites

- **JVM Unit Tests (`android/app/src/test/java/com/malamute/ski/`):** `PackExtractorTest`, `PackRepositoryTest`, `SkiGraphAndRouterTest`, `SkiRouteAdapterTest`, `SkiCueSchedulerTest`, `SkiRouteSimulatorTest`, `AndroidCueSpeakerAndBtTest`, `MalamuteNavServiceAndNotificationTest`, and `BaseDownAndPolishUnitTest`.
- **Instrumentation Tests (`android/app/src/androidTest/java/com/malamute/ski/`):** `SkiMapRenderTest`, `SkiNavigationReplayTest`, `NavigationBannerUiTest`, `M5HardwareUxUiTest`, `Wave5UxAndVoiceTest`, and `ReadmeScreenshotCaptureTest`.

---

## 3. Release Signing & `scripts/install-debug.sh`

### Gradle Signing Properties & Environment Variables

`android/app/build.gradle.kts` activates the `release` signing config (and applies release signing to `debug` builds when supplied, allowing in-place local upgrades over GitHub Release installs) via either Gradle properties or environment variables:

| Purpose | Gradle Property | Environment Variable |
|---|---|---|
| Keystore path | `-PkeystorePath=...` | `OPENCHAMBER_KEYSTORE_PATH` |
| Keystore password | `-PkeystorePassword=...` | `OPENCHAMBER_KEYSTORE_PASSWORD` |
| Key alias | `-PkeyAlias=...` | `OPENCHAMBER_KEY_ALIAS` |
| Key password | `-PkeyPassword=...` | `OPENCHAMBER_KEY_PASSWORD` |
| Version code override | `-PversionCode=...` | `OPENCHAMBER_VERSION_CODE` |
| Version name override | `-PversionName=...` | `OPENCHAMBER_VERSION_NAME` |

### Using `./scripts/install-debug.sh`

```bash
# Build and install onto a connected device/emulator (runs installDebug by default)
./scripts/install-debug.sh

# Pass any Gradle tasks (for example, test/lint or assembleRelease)
./scripts/install-debug.sh assembleRelease
./scripts/install-debug.sh testDebugUnitTest lintDebug assembleDebug
```

How `./scripts/install-debug.sh` behaves:
- **With 1Password CLI (`op` + `signing.env.op`):** When `op` is installed, signed in (`OP_ACCOUNT` defaults to `my.1password.com`), and `signing.env.op` is present at the repo root, the script reads `op://Android Signing/malamute Android Keystore/Keystore/malamute-release.jks` into a private temporary file (`umask 077`, `chmod 600`) cleaned up on exit and runs Gradle under `op run --env-file=signing.env.op`.
- **Without 1Password CLI (`op` missing or signed out):** Logs a warning to `stderr` and falls back cleanly to standard `./android/gradlew -p android` builds (using any `OPENCHAMBER_KEYSTORE_*` environment variables or `-P` flags you supplied, or default debug / unsigned release signing).
- **Version code safety:** Automatically computes `OPENCHAMBER_VERSION_CODE` and `<tag>-dev.<commits>+<sha>-local` from git history, and checks `adb dumpsys package com.malamute.ski` so local installs never fail due to a lower `versionCode` than an already-installed build.
- **macOS JDK 21 resolution:** Checks `mise where java@21`, `~/.local/share/mise/installs/java/21`, Android Studio's embedded JBR, and `/usr/libexec/java_home -v 21`.

---

## 4. Showcase Screenshots (`scripts/capture-screenshots.sh`)

### Capturing Screenshots

Capture all 6 `README.md` showcase PNGs from `ReadmeScreenshotCaptureTest` on a headless `Pixel_10` AVD (or an attached device/emulator via `--serial`):

```bash
./scripts/capture-screenshots.sh
```

Options:
- `--serial <serial>`: Target an already-connected device or emulator (`ANDROID_SERIAL` is also honored).
- `--avd <name>`: AVD name to boot headless when none is running (defaults to `Pixel_10`).
- `--keep-emulator`: Leave an emulator booted by the script running afterward.
- `--no-optimize`: Keep raw PNGs pulled from the device instead of resizing to `720 px` width (and running `pngquant` if installed).

### Offline CI Check Gate (`--check`)

Verify locally (without an emulator or ADB) that `README.md` embeds all 6 expected PNGs under `docs/screenshots/`, no stray files exist in `docs/screenshots/`, every PNG has a valid `IHDR` (`>= 300x500`, `> 20 KB`), and total screenshot size stays within `3072 KB`:

```bash
./scripts/capture-screenshots.sh --check
```

---

## 5. CI & Release Workflows (`.github/workflows/`)

- **[CI (`.github/workflows/ci.yml`)](../.github/workflows/ci.yml):** Runs on `push` to `main`, `pull_request`, and `workflow_dispatch` on `ubuntu-24.04`:
  1. Executes `./scripts/capture-screenshots.sh --check`.
  2. Builds/caches `tippecanoe` `2.79.0` and `go-pmtiles` `v1.31.2`, then runs `uv run pytest -v` and compiles/validates all 3 `.skipack` bundles + `manifest.json`.
  3. Runs `./gradlew testDebugUnitTest lintDebug assembleDebug --console=plain` under JDK 21 and uploads `malamute-debug-apk` + `test-and-lint-reports` artifacts.
- **[Release APK (`.github/workflows/release.yml`)](../.github/workflows/release.yml):** Runs on `push` to `main` (updating the rolling `prerelease` tag), `v*` tag pushes, and `workflow_dispatch`:
  1. Decodes the release keystore from GitHub Secrets (`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`) into runner temp storage (`chmod 600`, always cleaned up).
  2. Runs `testDebugUnitTest lintDebug assembleRelease`, verifies the signed APK with `apksigner verify --verbose`, and builds/validates all 3 `.skipack` archives + `manifest.json`.
  3. Publishes `malamute-<tag>.apk`, `malamute-<tag>.apk.sha256`, `mammoth.skipack`, `palisades.skipack`, `whistler.skipack`, and `manifest.json` to GitHub Releases.
