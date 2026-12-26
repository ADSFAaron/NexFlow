#!/usr/bin/env bash
#
# Installs an app APK and the :smoke test APK, runs the smoke test, and fails unless tests really
# ran and all of them passed. CI, the release workflow and a developer's phone all come through here.
#
#   ANDROID_SERIAL=<device> tools/run-smoke.sh <app.apk> <smoke-test.apk> [test class]
#
# On a real device only packages ending in .smoke are accepted. The published name would replace the
# owner's own NexFlow (a debug-signed build installs straight over another one) and the clean-up at
# the end would then uninstall it, data included.
set -euo pipefail

if [ $# -lt 2 ]; then
  sed -n '3,12p' "$0"
  exit 2
fi
APP_APK=$1
TEST_APK=$2
TEST_CLASS=${3:-com.nexflow.smoke.ReleaseSmokeTest,com.nexflow.smoke.NavigationSmokeTest}
REAL_APP=com.adsf.nexflow
TEST_PACKAGE=com.adsf.nexflow.smoke.test
OUT=build/smoke

die() { echo "run-smoke: $*" >&2; exit 1; }

: "${ANDROID_SERIAL:?Set ANDROID_SERIAL to the device to use (see adb devices)}"
export ANDROID_SERIAL
SDK=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}
AAPT2=$(ls -d "$SDK"/build-tools/*/aapt2 2>/dev/null | sort -V | tail -1)
[ -x "$AAPT2" ] || die "no aapt2 under $SDK/build-tools"

prop() { adb shell getprop "$1" | tr -d '\r'; }
EMULATOR=false
if [ "$(prop ro.boot.qemu)" = 1 ] || [ "$(prop ro.kernel.qemu)" = 1 ]; then EMULATOR=true; fi

APP_PACKAGE=$("$AAPT2" dump packagename "$APP_APK")
[ "$("$AAPT2" dump packagename "$TEST_APK")" = "$TEST_PACKAGE" ] || die "$TEST_APK is not the smoke test"
case "$APP_PACKAGE" in
  "$REAL_APP.smoke") ;;
  "$REAL_APP") $EMULATOR || die "$APP_APK is $APP_PACKAGE: that would replace the app on this device" ;;
  *) die "unexpected package $APP_PACKAGE" ;;
esac

# When the owner's app was installed and updated, or "absent". adb now and then answers with nothing
# at all, and two empty answers would compare as "unchanged": only a definite answer counts.
real_app_state() {
  local state packages
  for _ in 1 2 3 4 5; do
    state=$(adb shell dumpsys package "$REAL_APP" | tr -d '\r' |
      grep -oE '(versionCode|firstInstallTime|lastUpdateTime)=[^ ]+( [0-9:]+)?' || true)
    if [[ $state == *versionCode=*firstInstallTime=*lastUpdateTime=* ]]; then echo "$state"; return; fi
    packages=$(adb shell pm list packages | tr -d '\r')
    if [ -n "$packages" ] && ! grep -qx "package:$REAL_APP" <<< "$packages"; then echo absent; return; fi
    sleep 1
  done
  echo unknown
}

cleanup() {
  adb uninstall "$TEST_PACKAGE" >/dev/null 2>&1 || true
  adb uninstall "$APP_PACKAGE" >/dev/null 2>&1 || true
  if [ "$SCALE" = null ]; then
    adb shell settings delete global animator_duration_scale >/dev/null || true
  elif [ -n "$SCALE" ]; then
    adb shell settings put global animator_duration_scale "$SCALE" || true
  fi
  if ! $EMULATOR; then
    local after
    after=$(real_app_state)
    echo "$REAL_APP after:  $(echo "$after" | tr '\n' ' ')"
    [ "$after" = "$BEFORE" ] || die "$REAL_APP is not as it was before the test"
  fi
}

if ! $EMULATOR; then
  # Read whole before matching: grep -q would hang up on adb early, which pipefail calls a failure.
  POWER=$(adb shell dumpsys power)
  KEYGUARD=$(adb shell dumpsys window policy)
  [[ $POWER == *mWakefulness=Awake* ]] || die "the screen is off: wake and unlock the device"
  [[ $KEYGUARD == *mIsShowing=false* ]] || die "the device is locked: unlock it"
  BEFORE=$(real_app_state)
  [ "$BEFORE" != unknown ] || die "cannot read the state of $REAL_APP, so could not tell if it changed"
  echo "$REAL_APP before: $(echo "$BEFORE" | tr '\n' ' ')"
fi

# The navigation test slows animations down for a moment and puts them back itself. This is for when it
# is stopped halfway.
SCALE=$(adb shell settings get global animator_duration_scale | tr -d '\r')

mkdir -p "$OUT"
trap cleanup EXIT
echo "Testing $APP_PACKAGE from $APP_APK"
adb install -r "$APP_APK"
adb install -r "$TEST_APK"

# `am instrument` exits with 0 whatever happened, so the verdict is read from its report.
adb shell am instrument -w -r -e class "$TEST_CLASS" -e targetPackage "$APP_PACKAGE" \
  "$TEST_PACKAGE/androidx.test.runner.AndroidJUnitRunner" | tr -d '\r' | tee "$OUT/instrument.txt"

if ! "$(dirname "$0")/check-instrumentation.sh" "$OUT/instrument.txt"; then
  # A phone's screen and log are its owner's business; an emulator has nothing to hide.
  if $EMULATOR; then
    adb exec-out screencap -p > "$OUT/failure.png" || true
    adb logcat -d > "$OUT/logcat.txt" || true
  fi
  exit 1
fi
