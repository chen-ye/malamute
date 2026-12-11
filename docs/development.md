# Development, Testing & Screenshots

Contributor setup for building `.skipack` resort bundles, linting pack topology, running Python and Android test suites, signing local builds with `./scripts/install-debug.sh`, regenerating showcase screenshots, and understanding CI/release workflows.

---

## Prerequisites

- **Pack Compiler (`compiler/`):**
  - Python `3.12` or `3.13` (`requires-python = ">=3.12,<3.14"`; `.python-version` pins `3.12`)
  - [`uv`](https://docs.astral.sh/uv/)
  - [`tippecanoe`](https://github.com/felt/tippecanoe) (`tippecanoe`, `tile-join`, `tippecanoe-decode` — CI builds `2.79.0`)
  - [`pmtiles`](https://github.com/protomaps/go-pmtiles) (`go-pmtiles` — CI uses `v1.31.2`)
- **Android (`android/`):**
  - **JDK 25 LTS** (required for Gradle `9.9.3` / AGP `9.5.3` compatibility; e.g., `mise install java@25`, with JDK 21 fallback via Android Studio's bundled JBR)
  - **Android SDK** (`compileSdk 37` with `minorApiLevel = 1` for Compose `1.13.1`, `targetSdk 36`, `minSdk 28`). Export `ANDROID_HOME` or configure `android/local.properties`:
    ```properties
    sdk.dir=/Users/<you>/Library/Android/sdk
    ```

---

## 1. Pack Compiler Setup & Tests

Run the `compiler/` `pytest` suite (`41` tests covering topology builds across `mammoth`, `palisades`, and `whistler`, all `15` registered resort fixtures, station/bridge isolation, planar crossings, undulating multi-leg lifts, bowl CDT & cliff exclusions, Option A wood-guards, Stage `4g` gladed polyline snapping, patch validation/drift errors, `.osc` round-trips, `pmtiles` basemap merge, Overpass queries, `malamute-pack lint` checks including length-weighted unreachable runs & canyon clusters, and manifest SHA-256 verification):

```bash
cd compiler
uv sync --extra dev --frozen
uv run pytest -v
```

### Building & Linting `.skipack` Fixtures Required by Android Tests

Several Android unit tests (`testDebugUnitTest`) and instrumentation tests (`connectedDebugAndroidTest`) load compiled `.skipack` archives from `compiler/build/`. Build, validate, and lint the core 6 resort packs (`mammoth`, `palisades`, `whistler`, `heavenly`, `stevens_pass`, `northstar`)—or all `15` registered resorts—before running Android test suites:

```bash
cd compiler
python3 -c '
import gzip
from pathlib import Path
Path("cache/osm").mkdir(parents=True, exist_ok=True)
for rid in ("mammoth", "palisades", "whistler", "heavenly", "stevens_pass", "northstar"):
    gz = Path(f"fixtures/{rid}.osm.xml.gz").read_bytes()
    Path(f"cache/osm/{rid}.osm.xml").write_bytes(gzip.decompress(gz))
'

for rid in mammoth palisades whistler heavenly stevens_pass northstar; do
  uv run malamute-pack fetch "$rid" --cache-dir cache
  patch_args=()
  if [ -f "patches/${rid}.yaml" ]; then
    patch_args=(--patches "patches/${rid}.yaml")
  fi
  uv run malamute-pack build "$rid" --osm-xml "cache/osm/${rid}.osm.xml" --dem-cache cache/dem --out-dir build "${patch_args[@]}"
  uv run malamute-pack validate "build/${rid}.skipack"
done

uv run malamute-pack lint build/mammoth.skipack build/palisades.skipack build/whistler.skipack build/heavenly.skipack build/stevens_pass.skipack build/northstar.skipack --format text --fail-on error
uv run malamute-pack manifest --build-dir build --out build/manifest.json
```

To build and lint all `15` registered resorts from `fixtures/`, iterate over `RESORTS.keys()` (passing `--patches "patches/${rid}.yaml"` when a patch file exists, or letting `malamute-pack build` auto-detect it).

### Linting `.skipack` Topology (`malamute-pack lint`)

Run the deterministic topology linter (`compiler/malamute_pack/linter.py`) directly on individual archives or a build directory:

```bash
uv run malamute-pack lint build/*.skipack --format text --fail-on error
# Or emit machine-readable JSON / fail on warnings during curation:
uv run malamute-pack lint build --format json --fail-on warn
```

Supported flags: `--format text|json` (default `text`) and `--fail-on none|error|warn` (default `error`). The linter audits graph islands and low main-SCC coverage (`< 50%`), mid-mountain run dead ends (`> 60 m` above base), unreachable run starts, stranded lift tops and bases, gondolas missing `allow_download`, inaccessible or `> 250 m` distant POIs, missing primary base chalets, reversed uphill `RUN` edges (`> +15 m`), missing difficulty ratings, and unnamed entities `> 120 m`. Both `.github/workflows/ci.yml` and `.github/workflows/packs.yml` run `malamute-pack lint ... --fail-on error` as a required gate on every pack build.

---

## 2. Android Unit Tests, Lint & Builds

From the repository root:

```bash
./android/gradlew -p android testDebugUnitTest lintDebug assembleDebug --console=plain
```

On macOS if your default shell `java` is not JDK 25 LTS (for example, host OpenJDK `27.0.1.1`), pass `-Dorg.gradle.java.home` (or run via `./scripts/install-debug.sh`, which detects JDK 25 automatically):

```bash
./android/gradlew -p android \
  -Dorg.gradle.java.home="$(mise where java@25)" \
  testDebugUnitTest lintDebug assembleDebug --console=plain
```

To run Android instrumentation tests on a connected physical device or booted emulator:

```bash
ANDROID_SERIAL=emulator-5554 ./android/gradlew -p android connectedDebugAndroidTest --console=plain
```

### Android Test Suites

- **JVM Unit Tests (`android/app/src/test/java/com/malamute/ski/`):** `PackExtractorTest`, `PackRepositoryTest`, `PackDownloadQueueTest`, `SkiGraphAndRouterTest`, `SkiRouteAdapterTest`, `SkiCueSchedulerTest`, `SkiRouteSimulatorTest`, `AndroidCueSpeakerAndBtTest`, `MalamuteNavServiceAndNotificationTest`, `BaseDownAndPolishUnitTest`, `TerrainDemSamplerTest`, `Wave18PolishAndSearchUnitTest`, `Wave20BBackendCoreUnitTest`, and `Wave20BLapAndMotionUnitTest`.
- **Instrumentation Tests (`android/app/src/androidTest/java/com/malamute/ski/`):** `SkiMapRenderTest`, `SkiNavigationReplayTest`, `NavigationBannerUiTest`, `M5HardwareUxUiTest`, `Wave5UxAndVoiceTest`, `Wave15PackAndCameraTest`, `Wave16ProtoCTest`, `Wave17ZeroShiftRoutingTest`, `Wave18PolishAndPoiTest`, `Wave20LapBreadcrumbsAndSettingsTest`, and `ReadmeScreenshotCaptureTest`.

---

## 3. Release Signing & `scripts/install-debug.sh`

### Gradle Signing Properties & Environment Variables

`android/app/build.gradle.kts` activates the `release` signing config (and applies release signing to `debug` builds when supplied, allowing in-place local upgrades over GitHub Release / ObtainX installs) via either Gradle properties or environment variables:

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
- **macOS JDK resolution:** Checks JDK 25 LTS first (`mise where java@25`, `~/.local/share/mise/installs/java/25`, `/usr/libexec/java_home -v 25 -F`), then falls back to JDK 21 (`mise where java@21`, `~/.local/share/mise/installs/java/21`, Android Studio's embedded JBR, and `/usr/libexec/java_home -v 21 -F`).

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
  2. Builds/caches `tippecanoe` `2.79.0` and `go-pmtiles` `v1.31.2`, runs `uv run pytest -v`, builds/validates `mammoth`, `palisades`, `whistler`, `heavenly`, `stevens_pass`, and `northstar`, runs `uv run malamute-pack lint ... --fail-on error`, and generates `build/manifest.json`.
  3. Runs `./gradlew testDebugUnitTest lintDebug assembleDebug --console=plain` under JDK 25 and uploads `malamute-debug-apk` + `test-and-lint-reports` artifacts.
- **[Build & Publish Resort Packs (`.github/workflows/packs.yml`)](../.github/workflows/packs.yml):** Runs on `push` to `main` touching `compiler/**` or `.github/workflows/packs.yml`, and on `workflow_dispatch` (`resort` input defaults to `all`):
  1. Discovers the resort matrix from `malamute_pack.resorts.RESORTS` (`15` resorts).
  2. In parallel (`max-parallel: 6`), decompresses fixtures, fetches missing Terrarium DEM tiles, builds each `<resort_id>.skipack`, validates with `malamute-pack validate`, and lints with `malamute-pack lint ... --fail-on error`.
  3. Generates `dist/manifest.json` across all `15` resorts and publishes `<resort_id>.skipack` + `manifest.json` to the `packs` GitHub Release tag (the default catalog fetched by `MalamuteSettings.DEFAULT_MANIFEST_URL`).
- **[Release APK (`.github/workflows/release.yml`)](../.github/workflows/release.yml):** Runs on `push` to `main` (updating the rolling `prerelease` tag), `v*` tag pushes, and `workflow_dispatch`:
  1. Downloads core fixture `.skipack` archives (`mammoth`, `palisades`, `whistler`, `heavenly`, `stevens_pass`, `northstar`) from the `packs` release when `compiler/**` matches `packs` tag (or rebuilds locally from `fixtures/` when `compiler/**` changed) for Android unit tests.
  2. Decodes the release keystore from GitHub Secrets (`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`) into runner temp storage (`chmod 600`, always cleaned up).
  3. Runs `testDebugUnitTest lintDebug assembleRelease` and verifies the signed APK with `apksigner verify --verbose`.
  4. Publishes `malamute-<tag>.apk` and `malamute-<tag>.apk.sha256` to GitHub Releases (installable and trackable via [ObtainX](https://github.com/bikram-agarwal/ObtainX)).
