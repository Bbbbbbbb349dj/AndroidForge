#!/usr/bin/env bash
# Fresh synthetic-only emulator. No preview, screen capture, account or user download access.
set -euo pipefail
mkdir -p local-playback-evidence
capture() {
  adb logcat -d -s SoftwareVideo:W SoftwareVideoDecoder:W '*:S' | tail -60 > local-playback-evidence/native.txt 2>/dev/null || true
  adb exec-out run-as com.nuviodebug.com cat cache/local-playback-matrix.json > local-playback-evidence/matrix.json 2>/dev/null || true
  if [[ -n "${server:-}" ]]; then kill "$server" 2>/dev/null || true; fi
}
trap capture EXIT
python3 -m http.server 8088 --bind 127.0.0.1 --directory .cache/local-playback-fixtures >/dev/null 2>&1 &
server=$!
APP=$(find androidApp/build/outputs/apk/full/debug -name '*.apk' -type f -print -quit)
TEST=$(find androidApp/build/outputs/apk/androidTest/full/debug -name '*.apk' -type f -print -quit)
for apk in "$APP" "$TEST"; do
  installed=false
  for attempt in 1 2 3; do
    if timeout 120 adb install --no-streaming -r "$apk"; then installed=true; break; fi
    sleep 5
  done
  [[ "$installed" == true ]]
done
AAPT=$(find "$ANDROID_HOME/build-tools" -name aapt2 -type f | sort -V | tail -1)
TEST_PACKAGE=$("$AAPT" dump badging "$TEST" | sed -n "s/^package: name='\([^']*\)'.*/\1/p")
# No network connectivity for local media. Loopback through private ADB reverse
# remains available solely for comparing the exact same synthetic bytes over HTTP.
adb shell svc wifi disable
adb shell svc data disable
adb reverse tcp:8088 tcp:8088
timeout 1000 adb shell am instrument -w -r -e class com.nuvio.android.LocalPlaybackMatrixTest \
  "$TEST_PACKAGE/androidx.test.runner.AndroidJUnitRunner" | tee local-playback-evidence/instrumentation.txt
grep -q 'OK (1 test)' local-playback-evidence/instrumentation.txt
