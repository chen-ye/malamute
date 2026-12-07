#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd -- "$SCRIPT_DIR/.." && pwd)"
SCREENSHOT_DIR="$REPO_ROOT/docs/screenshots"
README_PATH="$REPO_ROOT/README.md"
DEVICE_SCREENSHOT_DIR="/sdcard/Android/data/com.malamute.ski/files/readme_screenshots"
TEST_CLASS="com.malamute.ski.ReadmeScreenshotCaptureTest"

EXPECTED_FILES=(
  "explore-daylight.png"
  "explore-aerial.png"
  "route-preview.png"
  "nav-step-preview.png"
  "nav-night.png"
  "settings-watch.png"
)

mode="capture"
serial="${ANDROID_SERIAL:-}"
avd_name="Pixel_10"
keep_emulator=false
optimize=true

usage() {
  cat <<'EOF'
Usage: ./scripts/capture-screenshots.sh [OPTIONS]

Options:
  --check             Validate README.md embeds and docs/screenshots/*.png offline (CI gate)
  --serial <serial>   Target specific ADB device/emulator serial (default: ANDROID_SERIAL or Pixel_10 AVD)
  --avd <name>        AVD name to boot headless if no matching emulator is running (default: Pixel_10)
  --keep-emulator     Leave emulator running if this script booted it
  --no-optimize       Keep raw PNGs pulled from device without 720px optimization
  -h, --help          Show this help message
EOF
}

while [[ $# -gt 0 ]]; do
  case "$1" in
    --check)
      mode="check"
      shift
      ;;
    --serial)
      [[ $# -ge 2 ]] || { echo "Error: --serial requires a value" >&2; exit 2; }
      serial="$2"
      shift 2
      ;;
    --avd)
      [[ $# -ge 2 ]] || { echo "Error: --avd requires a value" >&2; exit 2; }
      avd_name="$2"
      shift 2
      ;;
    --keep-emulator)
      keep_emulator=true
      shift
      ;;
    --no-optimize)
      optimize=false
      shift
      ;;
    -h|--help)
      usage
      exit 0
      ;;
    *)
      echo "Error: Unknown option '$1'" >&2
      usage >&2
      exit 2
      ;;
  esac
done

run_check() {
  local py_bin=""
  if command -v python3 >/dev/null 2>&1; then
    py_bin="python3"
  elif [[ -x "$REPO_ROOT/compiler/.venv/bin/python" ]]; then
    py_bin="$REPO_ROOT/compiler/.venv/bin/python"
  else
    echo "Error: python3 is required for --check" >&2
    exit 1
  fi

  "$py_bin" - "$REPO_ROOT" "${EXPECTED_FILES[@]}" <<'PY'
import re
import struct
import sys
from pathlib import Path

repo_root = Path(sys.argv[1])
expected = sys.argv[2:]
expected_set = set(expected)
screenshots_dir = repo_root / "docs" / "screenshots"
readme_path = repo_root / "README.md"

errors: list[str] = []

if not readme_path.is_file():
    errors.append(f"Missing README.md at {readme_path}")
    readme_text = ""
else:
    readme_text = readme_path.read_text(encoding="utf-8")

referenced = re.findall(r"docs/screenshots/([A-Za-z0-9._-]+\.png)", readme_text)
referenced_set = set(referenced)

missing_refs = sorted(expected_set - referenced_set)
if missing_refs:
    errors.append(f"README.md missing screenshot embeds: {missing_refs}")

extra_refs = sorted(referenced_set - expected_set)
if extra_refs:
    errors.append(f"README.md references unexpected screenshots: {extra_refs}")

if not screenshots_dir.is_dir():
    errors.append(f"Missing screenshots directory: {screenshots_dir}")
    disk_files: set[str] = set()
else:
    disk_files = {p.name for p in screenshots_dir.iterdir() if p.is_file()}

extra_disk = sorted(disk_files - expected_set)
if extra_disk:
    errors.append(f"Unexpected files in docs/screenshots/: {extra_disk}")

total_bytes = 0
details: list[str] = []
for name in expected:
    path = screenshots_dir / name
    if not path.is_file():
        errors.append(f"Missing screenshot file: docs/screenshots/{name}")
        continue
    data = path.read_bytes()
    size = len(data)
    total_bytes += size
    if size <= 20 * 1024:
        errors.append(f"Screenshot too small (<= 20 KB): docs/screenshots/{name} ({size} bytes)")
        continue
    if len(data) < 24 or data[:8] != b"\x89PNG\r\n\x1a\n" or data[12:16] != b"IHDR":
        errors.append(f"Invalid PNG header: docs/screenshots/{name}")
        continue
    width, height = struct.unpack(">II", data[16:24])
    if width < 300 or height < 500:
        errors.append(f"Unexpected PNG dimensions {width}x{height} for docs/screenshots/{name}")
        continue
    details.append(f"  - {name}: {width}x{height} ({size / 1024.0:.1f} KB)")

if errors:
    for err in errors:
        print(f"ERROR: {err}", file=sys.stderr)
    sys.exit(1)

max_total_bytes = 3 * 1024 * 1024
if total_bytes > max_total_bytes:
    print(
        f"ERROR: Total screenshot size {total_bytes / 1024.0:.1f} KB exceeds 3072 KB budget",
        file=sys.stderr,
    )
    sys.exit(1)

print(f"Screenshot check PASSED ({len(expected)} PNGs, total {total_bytes / 1024.0:.1f} KB):")
for line in details:
    print(line)
PY
}

if [[ "$mode" == "check" ]]; then
  run_check
  exit 0
fi

if [[ -z "${ANDROID_HOME:-}" && -d "$HOME/Library/Android/sdk" ]]; then
  export ANDROID_HOME="$HOME/Library/Android/sdk"
fi

adb_bin="$(command -v adb || true)"
if [[ -z "$adb_bin" && -n "${ANDROID_HOME:-}" && -x "$ANDROID_HOME/platform-tools/adb" ]]; then
  adb_bin="$ANDROID_HOME/platform-tools/adb"
fi
if [[ -z "$adb_bin" ]]; then
  echo "Error: 'adb' not found on PATH or in ANDROID_HOME/platform-tools" >&2
  exit 1
fi

emulator_bin="$(command -v emulator || true)"
if [[ -z "$emulator_bin" && -n "${ANDROID_HOME:-}" && -x "$ANDROID_HOME/emulator/emulator" ]]; then
  emulator_bin="$ANDROID_HOME/emulator/emulator"
fi

booted_by_script=false
booted_emu_pid=""

cleanup() {
  if [[ "$booted_by_script" == true && "$keep_emulator" == false && -n "$serial" ]]; then
    echo "Shutting down emulator $serial ($avd_name)..."
    "$adb_bin" -s "$serial" emu kill >/dev/null 2>&1 || true
    for _ in $(seq 1 30); do
      if ! "$adb_bin" devices | awk '{print $1}' | grep -qxF "$serial"; then
        break
      fi
      sleep 1
    done
    if [[ -n "$booted_emu_pid" ]] && kill -0 "$booted_emu_pid" 2>/dev/null; then
      kill "$booted_emu_pid" >/dev/null 2>&1 || true
    fi
  fi
}
trap cleanup EXIT INT TERM

wait_for_boot() {
  local target_serial="$1"
  echo "Waiting for $target_serial to finish booting..."
  "$adb_bin" -s "$target_serial" wait-for-device
  for _ in $(seq 1 120); do
    local boot_done boot_anim
    boot_done="$("$adb_bin" -s "$target_serial" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r' || true)"
    boot_anim="$("$adb_bin" -s "$target_serial" shell getprop init.svc.bootanim 2>/dev/null | tr -d '\r' || true)"
    if [[ "$boot_done" == "1" && ( -z "$boot_anim" || "$boot_anim" == "stopped" ) ]]; then
      if "$adb_bin" -s "$target_serial" shell pm path android >/dev/null 2>&1; then
        sleep 4
        "$adb_bin" -s "$target_serial" shell input keyevent 82 >/dev/null 2>&1 || true
        "$adb_bin" -s "$target_serial" shell wm dismiss-keyguard >/dev/null 2>&1 || true
        return 0
      fi
    fi
    sleep 1
  done
  echo "Error: Timed out waiting for $target_serial boot completion" >&2
  return 1
}

if [[ -z "$serial" ]]; then
  # Look for an already-booted emulator running the requested AVD (never touch physical devices)
  while IFS= read -r emu_serial; do
    [[ -n "$emu_serial" ]] || continue
    running_avd="$("$adb_bin" -s "$emu_serial" emu avd name 2>/dev/null | head -n 1 | tr -d '\r' || true)"
    if [[ "$running_avd" == "$avd_name" ]]; then
      serial="$emu_serial"
      echo "Reusing already-running emulator $serial ($avd_name)"
      break
    fi
  done < <("$adb_bin" devices | awk '$2 == "device" && $1 ~ /^emulator-/ {print $1}')
fi

if [[ -z "$serial" ]]; then
  [[ -n "$emulator_bin" && -x "$emulator_bin" ]] || {
    echo "Error: 'emulator' binary not found on PATH or in ANDROID_HOME/emulator" >&2
    exit 1
  }
  echo "Booting AVD '$avd_name' headless..."
  existing_emus="$("$adb_bin" devices | awk '$1 ~ /^emulator-/ {print $1}')"
  "$emulator_bin" -avd "$avd_name" -no-window -no-audio -no-boot-anim -no-snapshot-save >/dev/null 2>&1 &
  booted_emu_pid=$!
  disown "$booted_emu_pid" 2>/dev/null || true
  booted_by_script=true

  for _ in $(seq 1 90); do
    if ! kill -0 "$booted_emu_pid" 2>/dev/null; then
      echo "Error: Emulator process for '$avd_name' exited unexpectedly" >&2
      exit 1
    fi
    while IFS= read -r cand; do
      [[ -n "$cand" ]] || continue
      if ! grep -qxF "$cand" <<< "$existing_emus"; then
        cand_avd="$("$adb_bin" -s "$cand" emu avd name 2>/dev/null | head -n 1 | tr -d '\r' || true)"
        if [[ -z "$cand_avd" || "$cand_avd" == "$avd_name" ]]; then
          serial="$cand"
          break
        fi
      fi
    done < <("$adb_bin" devices | awk '$2 == "device" && $1 ~ /^emulator-/ {print $1}')
    if [[ -n "$serial" ]]; then
      break
    fi
    sleep 1
  done

  if [[ -z "$serial" ]]; then
    echo "Error: Timed out discovering new emulator serial for '$avd_name'" >&2
    exit 1
  fi
fi

wait_for_boot "$serial"

resolve_jdk_home() {
  local want_major="$1"
  shift
  local cand ver_line
  for cand in "$@"; do
    [[ -n "$cand" && -x "$cand/bin/java" ]] || continue
    ver_line="$("$cand/bin/java" -version 2>&1 | head -n 1 || true)"
    if [[ "$ver_line" =~ \"${want_major}([.\"-]) ]]; then
      printf '%s\n' "$cand"
      return 0
    fi
  done
  return 1
}

gradle_args=()
if [[ "$(uname -s)" == "Darwin" ]]; then
  gradle_java_home=""
  mise_java_25=""
  mise_java_21=""
  system_java_25=""
  system_java_21=""

  if command -v mise >/dev/null 2>&1; then
    mise_java_25="$(mise where java@25 2>/dev/null || true)"
    mise_java_21="$(mise where java@21 2>/dev/null || true)"
  fi
  if [[ -x "/usr/libexec/java_home" ]]; then
    system_java_25="$(/usr/libexec/java_home -v 25 -F 2>/dev/null || true)"
    system_java_21="$(/usr/libexec/java_home -v 21 -F 2>/dev/null || true)"
  fi

  gradle_java_home="$(
    resolve_jdk_home 25 \
      "$mise_java_25" \
      "$HOME/.local/share/mise/installs/java/25" \
      "$system_java_25" \
    || resolve_jdk_home 21 \
      "$mise_java_21" \
      "$HOME/.local/share/mise/installs/java/21" \
      "/Applications/Android Studio.app/Contents/jbr/Contents/Home" \
      "$system_java_21" \
    || true
  )"
  if [[ -n "$gradle_java_home" ]]; then
    export JAVA_HOME="$gradle_java_home"
    gradle_args+=("-Dorg.gradle.java.home=$gradle_java_home")
  fi
fi

UTP_OUTPUT_DIR="$REPO_ROOT/android/app/build/outputs/connected_android_test_additional_output/debugAndroidTest/connected"
echo "Cleaning local UTP & remote screenshot dirs..."
rm -rf "$UTP_OUTPUT_DIR"
"$adb_bin" -s "$serial" shell rm -rf "$DEVICE_SCREENSHOT_DIR"

echo "Running instrumentation screenshot capture on $serial..."
cd "$REPO_ROOT"
ANDROID_SERIAL="$serial" ./android/gradlew -p android "${gradle_args[@]}" \
  connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class="$TEST_CLASS" \
  --console=plain

mkdir -p "$SCREENSHOT_DIR"
for name in "${EXPECTED_FILES[@]}"; do
  local_file="$SCREENSHOT_DIR/$name"
  utp_file="$(find "$UTP_OUTPUT_DIR" -type f -name "$name" 2>/dev/null | head -n 1 || true)"
  if [[ -n "$utp_file" && -s "$utp_file" ]]; then
    cp "$utp_file" "$local_file"
  else
    remote_file="$DEVICE_SCREENSHOT_DIR/$name"
    "$adb_bin" -s "$serial" pull "$remote_file" "$local_file" >/dev/null
  fi
  [[ -s "$local_file" ]] || {
    echo "Error: Failed to collect non-empty $name from UTP output or $serial" >&2
    exit 1
  }
done

if [[ "$optimize" == true ]]; then
  echo "Optimizing screenshots cleanly to 720px width..."
  pil_python=""
  if [[ -x "$REPO_ROOT/compiler/.venv/bin/python" ]] && "$REPO_ROOT/compiler/.venv/bin/python" -c "import PIL" >/dev/null 2>&1; then
    pil_python="$REPO_ROOT/compiler/.venv/bin/python"
  elif command -v python3 >/dev/null 2>&1 && python3 -c "import PIL" >/dev/null 2>&1; then
    pil_python="python3"
  fi

  if [[ -n "$pil_python" ]]; then
    "$pil_python" - "$SCREENSHOT_DIR" "${EXPECTED_FILES[@]}" <<'PY'
import sys
from pathlib import Path
from PIL import Image

out_dir = Path(sys.argv[1])
files = sys.argv[2:]
target_width = 720

for name in files:
    p = out_dir / name
    with Image.open(p) as im:
        im = im.convert("RGB")
        w, h = im.size
        if w > target_width:
            new_h = max(1, round(h * (target_width / float(w))))
            im = im.resize((target_width, new_h), Image.Resampling.LANCZOS)
        im.save(p, format="PNG", optimize=True)
PY
  elif command -v sips >/dev/null 2>&1; then
    for name in "${EXPECTED_FILES[@]}"; do
      sips --resampleWidth 720 "$SCREENSHOT_DIR/$name" >/dev/null
    done
  else
    echo "Warning: Neither Pillow nor sips available for 720px resize." >&2
  fi

  if command -v pngquant >/dev/null 2>&1; then
    for name in "${EXPECTED_FILES[@]}"; do
      pngquant --force --ext .png --quality=80-95 --speed=1 --skip-if-larger "$SCREENSHOT_DIR/$name" || true
    done
  fi
fi

# Clean up emulator before final offline check if we booted it
if [[ "$booted_by_script" == true && "$keep_emulator" == false ]]; then
  cleanup
  booted_by_script=false
fi

if [[ -f "$README_PATH" ]] && grep -q "docs/screenshots/" "$README_PATH"; then
  run_check
else
  echo "Captured screenshots into docs/screenshots/ (skipping README embed check because README.md has no docs/screenshots/ embeds yet)."
fi
