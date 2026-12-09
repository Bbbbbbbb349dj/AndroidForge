#!/usr/bin/env bash
# Fresh synthetic-only emulator. No preview, screen capture, account or user download access.
set -euo pipefail
mkdir -p local-playback-evidence
capture() {
  adb logcat -b all -d -v threadtime > local-playback-evidence/logcat.txt 2>&1 || true
  adb shell dumpsys dropbox --print data_app_native_crash > local-playback-evidence/native-dropbox.txt 2>&1 || true
  adb exec-out cat /data/user/0/${APP_PACKAGE:-com.nuviodebug.com}/cache/source-switch-results.json > local-playback-evidence/matrix.json 2>/dev/null || true
  adb exec-out cat /data/user/0/${APP_PACKAGE:-com.nuviodebug.com}/cache/source-screen-results.json > local-playback-evidence/screen-matrix.json 2>/dev/null || true
  adb exec-out cat /data/user/0/${APP_PACKAGE:-com.nuviodebug.com}/cache/title-source-results.json > local-playback-evidence/title-matrix.json 2>/dev/null || true
  adb shell ls -l /data/tombstones > local-playback-evidence/tombstones-index.txt 2>&1 || true
  adb pull /data/tombstones local-playback-evidence/tombstones >/dev/null 2>&1 || true
  python3 - <<'PYCODE'
from pathlib import Path
import re
root=Path('local-playback-evidence')
lines=(root/'logcat.txt').read_text(errors='replace').splitlines()
selected=[]
found=False
for i,line in enumerate(lines):
    if re.search(r'FATAL EXCEPTION|Fatal signal|backtrace:|Abort message:|Process: com.nuviodebug', line):
        found=True
        selected.extend(lines[max(0,i-5):i+100])
(root/'crash-summary.txt').write_text('\n'.join(selected)[-28000:] or 'No fatal Kotlin/Java or native crash observed')
(root/'crash-found.txt').write_text('1' if found else '0')
PYCODE
  if [[ -n "${server:-}" ]]; then kill "$server" 2>/dev/null || true; fi
}
trap capture EXIT
python3 qa/media_fixture_server.py --port 8088 --root .cache/local-playback-fixtures >/dev/null 2>&1 &
server=$!
# adbd may close the initiating socket while successfully restarting as root.
# Retry only this emulator transport setup, never a failed application test.
for attempt in 1 2 3; do
  adb root || true
  timeout 60 adb wait-for-device
  if [[ "$(adb shell id -u | tr -d '\r')" == 0 ]]; then break; fi
  sleep 2
done
test "$(adb shell id -u | tr -d '\r')" = 0
adb logcat -G 32M || true
adb logcat -c
APP=$(find androidApp/build/outputs/apk/full/${PLAYBACK_BUILD_TYPE:-debug} -name '*.apk' -type f -print -quit)
TEST=$(find androidApp/build/outputs/apk/androidTest/full/${PLAYBACK_BUILD_TYPE:-debug} -name '*.apk' -type f -print -quit)
for apk in "$APP" "$TEST"; do
  installed=false
  for attempt in 1 2 3; do
    if timeout 120 adb install --no-streaming -r "$apk"; then installed=true; break; fi
    sleep 5
  done
  [[ "$installed" == true ]]
done
AAPT=$(find "$ANDROID_HOME/build-tools" -name aapt2 -type f | sort -V | tail -1)
APP_PACKAGE=$("$AAPT" dump badging "$APP" | sed -n "s/^package: name='\([^']*\)'.*/\1/p")
TEST_PACKAGE=$("$AAPT" dump badging "$TEST" | sed -n "s/^package: name='\([^']*\)'.*/\1/p")
# No network connectivity for local media. Loopback through private ADB reverse
# remains available solely for comparing the exact same synthetic bytes over HTTP.
adb shell svc wifi disable
adb shell svc data disable
adb reverse tcp:8088 tcp:8088
result=0
run_case() {
  local cls="$1" output="$2"
  timeout 600 adb shell am instrument -w -r -e class "com.nuvio.android.$cls" \
    "$TEST_PACKAGE/androidx.test.runner.AndroidJUnitRunner" | tee "local-playback-evidence/$output" || result=1
  grep -q 'OK (1 test)' "local-playback-evidence/$output" || result=1
}
# Online entry must run in a fresh process BEFORE any LibVLC initialization.
run_case TitleSourceLaunchRegressionTest title-instrumentation.txt
run_case SourceSwitchRegressionTest instrumentation.txt
run_case PlayerSourceSelectionScreenTest screen-instrumentation.txt
exit "$result"
