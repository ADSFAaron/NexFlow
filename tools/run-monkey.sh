#!/usr/bin/env bash
#
# Random taps on an installed build, from a fixed seed, failing on a crash or an ANR. Run after
# run-smoke.sh, which covers the paths someone thought of; this one covers the order they did not.
#
#   ANDROID_SERIAL=<emulator> tools/run-monkey.sh <app.apk> [seed] [events]
#
# Emulators only. It presses whatever it finds, including a flow's run button and the permission
# pages, so it has no business on anyone's phone. The same seed gives the same taps.
set -euo pipefail

if [ $# -lt 1 ]; then
  sed -n '3,9p' "$0"
  exit 2
fi
APP_APK=$1
SEED=${2:-20261227}
EVENTS=${3:-3000}
OUT=build/smoke

die() { echo "run-monkey: $*" >&2; exit 1; }

: "${ANDROID_SERIAL:?Set ANDROID_SERIAL to the emulator to use (see adb devices)}"
export ANDROID_SERIAL
SDK=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}
AAPT2=$(ls -d "$SDK"/build-tools/*/aapt2 2>/dev/null | sort -V | tail -1)
[ -x "$AAPT2" ] || die "no aapt2 under $SDK/build-tools"

prop() { adb shell getprop "$1" | tr -d '\r'; }
[ "$(prop ro.boot.qemu)" = 1 ] || [ "$(prop ro.kernel.qemu)" = 1 ] || die "$ANDROID_SERIAL is not an emulator"

APP_PACKAGE=$("$AAPT2" dump packagename "$APP_APK")

mkdir -p "$OUT"
trap 'adb uninstall "$APP_PACKAGE" >/dev/null 2>&1 || true' EXIT
adb install -r "$APP_APK"
echo "Random taps on $APP_PACKAGE: seed $SEED, $EVENTS events"

# No system keys: home and the volume keys only take the taps somewhere else. Back stays in.
adb shell monkey -p "$APP_PACKAGE" -s "$SEED" --throttle 100 --pct-syskeys 0 -v "$EVENTS" |
  tr -d '\r' > "$OUT/monkey.txt" || true

# Finishing is the only pass: a report cut short is not a clean run.
if grep -qE '^// (CRASH|NOT RESPONDING)' "$OUT/monkey.txt" || ! grep -q '^// Monkey finished' "$OUT/monkey.txt"; then
  grep -A20 -E '^// (CRASH|NOT RESPONDING)|^\*\* Monkey aborted' "$OUT/monkey.txt" | head -40 || true
  adb logcat -d > "$OUT/monkey-logcat.txt" || true
  die "failed with seed $SEED; the taps are in $OUT/monkey.txt"
fi
echo "No crash, no ANR."
