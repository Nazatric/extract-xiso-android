#!/usr/bin/env bash
#
# Launch smoke test for one Android version.
#
# android-emulator-runner boots the emulator and then calls this script with its
# `script:` input, which it shells out to line by line — so the whole test lives
# here in one file instead of being spread across YAML lines that would not share
# variables.  The contract is deliberately blunt: install the debug APK, start
# the main activity, wait, and fail loudly if the process is gone, if anything
# reached the crash buffer, if logcat carries a FATAL, or if the app never made
# it onto the activity stack.
#
# Usage: ci/smoke-test.sh [apk-dir]   (default: smoke)
set -eu

APK_DIR="${1:-smoke}"
PACKAGE="com.nazatric.extractxiso.debug"
ACTIVITY="$PACKAGE/com.nazatric.extractxiso.MainActivity"

APK=$(find "$APK_DIR" -name '*.apk' -type f | head -n 1)
if [ -z "$APK" ]; then
  echo "::error title=Smoke::no APK found under $APK_DIR"
  exit 1
fi

RELEASE=$(adb shell getprop ro.build.version.release | tr -d '\r')
SDK=$(adb shell getprop ro.build.version.sdk | tr -d '\r')
echo "running on Android $RELEASE (sdk $SDK) with $APK"

adb install -r "$APK"
adb shell am start -W -n "$ACTIVITY"
sleep 20

echo "--- foreground activity ---"
adb shell dumpsys activity activities | grep -E 'ResumedActivity' | head -2 || true

PID=$(adb shell pidof "$PACKAGE" | tr -d '\r')
if [ -z "$PID" ]; then
  echo "::error title=Smoke::the app process is gone $SDK seconds after launch"
  echo "--- crash buffer ---"
  adb logcat -d -b crash | tail -120 || true
  echo "--- fatal exceptions ---"
  adb logcat -d | grep -A 30 -i 'FATAL EXCEPTION' | tail -120 || true
  exit 1
fi
echo "process alive: $PID"

if adb logcat -d -b crash | grep -q "$PACKAGE"; then
  echo "::error title=Smoke::the crash buffer mentions the app on sdk $SDK"
  adb logcat -d -b crash | grep -B 2 -A 40 "$PACKAGE" | head -150 || true
  exit 1
fi

if adb logcat -d | grep -q 'FATAL EXCEPTION'; then
  echo "::error title=Smoke::a FATAL EXCEPTION reached logcat on sdk $SDK"
  adb logcat -d | grep -B 2 -A 40 'FATAL EXCEPTION' | head -150 || true
  exit 1
fi

if ! adb shell dumpsys activity activities | grep -q "$PACKAGE"; then
  echo "::error title=Smoke::the app is not on the activity stack on sdk $SDK"
  exit 1
fi

echo "OK: extract-xiso launched and stayed up on Android $RELEASE (sdk $SDK)"
