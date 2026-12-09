#!/usr/bin/env bash
# Disposable debug fixture only. No screenshots, frame capture, preview, or user-app operations.
set -euo pipefail
mkdir -p playback-renderer-evidence
capture() {
  adb logcat -d -b all > playback-renderer-evidence/resize-logcat.txt 2>&1 || true
  adb logcat -d -b crash > playback-renderer-evidence/resize-crash-logcat.txt 2>&1 || true
  adb shell dumpsys activity exit-info com.nuviodebug.com > playback-renderer-evidence/resize-exit-info.txt 2>&1 || true
  for engine in ExoPlayer VLC Libmpv AndroidNative; do
    adb exec-out run-as com.nuviodebug.com cat "cache/resize-$engine.jsonl" > "playback-renderer-evidence/resize-$engine.jsonl" 2>/dev/null || true
    adb exec-out run-as com.nuviodebug.com cat "cache/resize-diagnostic-$engine.jsonl" > "playback-renderer-evidence/resize-diagnostic-$engine.jsonl" 2>/dev/null || true
  done
}
trap capture EXIT
APP=$(find androidApp/build/outputs/apk/full/debug -name '*.apk' -type f | head -1)
TEST=$(find androidApp/build/outputs/apk/androidTest/full/debug -name '*.apk' -type f | head -1)
AAPT=$(find "$ANDROID_HOME/build-tools" -name aapt2 -type f | sort -V | tail -1)
# This harness cannot install/clear/uninstall the user's Player330 package.
# Do not pipe this large output to grep -q under pipefail: an early match can
# SIGPIPE aapt before installation and masquerade as a renderer failure.
"$AAPT" dump badging "$APP" > playback-renderer-evidence/resize-app-metadata.txt
grep -q "^package: name='com.nuviodebug.com'" playback-renderer-evidence/resize-app-metadata.txt
for attempt in $(seq 1 15); do
  if adb shell cmd package path android 2>/dev/null | grep -q '^package:'; then break; fi
  sleep 2
done
adb install --no-streaming -r "$APP"
adb install --no-streaming -r "$TEST"
TEST_PACKAGE=$("$AAPT" dump badging "$TEST" | sed -n "s/^package: name='\([^']*\)'.*/\1/p")
[[ -n "$TEST_PACKAGE" ]]
adb reverse tcp:8088 tcp:8088
adb logcat -c
failed=0
for method in media3ResizeMatrix vlcResizeMatrix libmpvResizeMatrix androidNativeResizeMatrix; do
  timeout 300 adb shell am instrument -w -r \
    -e class "com.nuvio.android.VideoResizeRenderingTest#$method" \
    -e fixture_url http://127.0.0.1:8088 \
    "$TEST_PACKAGE/androidx.test.runner.AndroidJUnitRunner" \
    | tee "playback-renderer-evidence/screen-resize-$method.txt" || failed=1
  grep -q 'OK (1 test)' "playback-renderer-evidence/screen-resize-$method.txt" || failed=1
  adb logcat -d -b all > "playback-renderer-evidence/logcat-resize-$method.txt"
done
[[ "$failed" -eq 0 ]]
