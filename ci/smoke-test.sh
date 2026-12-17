#!/usr/bin/env bash
#
# Launch smoke test for one Android version.
#
# android-emulator-runner boots the emulator and then calls this script with its
# `script:` input, which it shells out to line by line — so the whole test lives
# here in one file instead of being spread across YAML lines that would not share
# variables.
#
# Every APK handed to it is tested, which means the release build users download
# is exercised too, not just the debug one: the release APK is R8-minified and
# that shrinking is exactly the kind of thing that breaks on an older runtime.
# For each APK the contract is blunt — install, start the main activity, wait,
# then fail loudly if the process is gone, if the crash buffer names the app, or
# if the app never made it onto the activity stack.
#
# Usage: ci/smoke-test.sh [apk-dir]   (default: smoke)
set -eu

APK_DIR="${1:-smoke}"
BASE_PACKAGE="com.nazatric.extractxiso"
ACTIVITY_CLASS="$BASE_PACKAGE.MainActivity"

APKS=$(find "$APK_DIR" -name '*.apk' -type f | sort)
if [ -z "$APKS" ]; then
  echo "::error title=Smoke::no APK found under $APK_DIR"
  exit 1
fi

RELEASE=$(adb shell getprop ro.build.version.release | tr -d '\r')
SDK=$(adb shell getprop ro.build.version.sdk | tr -d '\r')
echo "device: Android $RELEASE (sdk $SDK)"

for APK in $APKS; do
  # The debug variant carries an applicationIdSuffix, the release one does not.
  case "$APK" in
    *debug*) PACKAGE="$BASE_PACKAGE.debug" ;;
    *) PACKAGE="$BASE_PACKAGE" ;;
  esac
  echo
  echo "=== $APK -> $PACKAGE ==="

  adb logcat -c || true
  adb install -r "$APK"
  adb shell am start -W -n "$PACKAGE/$ACTIVITY_CLASS"
  sleep 20

  echo "--- foreground activity ---"
  adb shell dumpsys activity activities | grep -E 'ResumedActivity' | head -2 || true

  PID=$(adb shell pidof "$PACKAGE" | tr -d '\r')
  if [ -z "$PID" ]; then
    echo "::error title=Smoke::$PACKAGE is gone shortly after launch on sdk $SDK"
    adb logcat -d -b crash | tail -120 || true
    adb logcat -d | grep -A 30 -i 'FATAL EXCEPTION' | tail -120 || true
    exit 1
  fi
  echo "process alive: $PID"

  if adb logcat -d -b crash | grep -q "$PACKAGE"; then
    echo "::error title=Smoke::the crash buffer mentions $PACKAGE on sdk $SDK"
    adb logcat -d -b crash | grep -B 2 -A 40 "$PACKAGE" | head -150 || true
    exit 1
  fi

  if adb logcat -d | grep -q "FATAL EXCEPTION.*$PACKAGE\|$PACKAGE.*FATAL EXCEPTION"; then
    echo "::error title=Smoke::a FATAL EXCEPTION for $PACKAGE reached logcat on sdk $SDK"
    adb logcat -d | grep -B 2 -A 40 'FATAL EXCEPTION' | head -150 || true
    exit 1
  fi

  if ! adb shell dumpsys activity activities | grep -q "$PACKAGE"; then
    echo "::error title=Smoke::$PACKAGE is not on the activity stack on sdk $SDK"
    exit 1
  fi

  echo "OK: $PACKAGE launched and stayed up on Android $RELEASE (sdk $SDK)"
done
