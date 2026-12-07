#!/usr/bin/env bash
# Disposable API36 emulator only. No final/release artifact is produced or published.
set -euo pipefail
mkdir -p playback-renderer-evidence
capture() {
  adb logcat -d -b all > playback-renderer-evidence/full-logcat.txt 2>&1 || true
  adb logcat -d -b crash > playback-renderer-evidence/crash-logcat.txt 2>&1 || true
  adb shell dumpsys activity exit-info com.nuviodebug.com > playback-renderer-evidence/exit-info.txt 2>&1 || true
  adb exec-out run-as com.nuviodebug.com tar -C cache -cf - player-screen-evidence > playback-renderer-evidence/player-screen-evidence.tar 2>/dev/null || true
  adb exec-out run-as com.nuviodebug.com cat shared_prefs/nuvio_local_crash_diagnostics.xml > playback-renderer-evidence/saved-crash.xml 2>/dev/null || true
  adb logcat -d -s PlaybackFixture:I '*:S' > playback-renderer-evidence/renderer-logcat.txt 2>&1 || true
  adb shell run-as com.nuviodebug.com cat cache/playback-fixture-measurements.jsonl > playback-renderer-evidence/measurements.jsonl 2>playback-renderer-evidence/pull-errors.txt || true
}
trap capture EXIT
APP=$(find androidApp/build/outputs/apk/full/debug -name '*.apk' -type f | head -1)
TEST=$(find androidApp/build/outputs/apk/androidTest/full/debug -name '*.apk' -type f | head -1)
[[ -n "$APP" && -n "$TEST" ]]
# sys.boot_completed can precede a stable PackageManager on API36. A streamed
# install then fails with a system-service broken pipe before tests even start.
# Bound infrastructure readiness/install retries; never retry a failing test.
install_fixture_apk() {
  local apk="$1"
  for attempt in 1 2 3; do
    if timeout 120 adb install --no-streaming -r "$apk"; then return 0; fi
    adb shell getprop sys.boot_completed || true
    adb shell service check package || true
    sleep 5
  done
  return 1
}
for attempt in $(seq 1 15); do
  if adb shell cmd package path android 2>/dev/null | grep -q '^package:'; then break; fi
  sleep 2
done
install_fixture_apk "$APP"
install_fixture_apk "$TEST"
adb shell pm clear com.nuviodebug.com
AAPT=$(find "$ANDROID_HOME/build-tools" -name aapt2 -type f | sort -V | tail -1)
TEST_PACKAGE=$("$AAPT" dump badging "$TEST" | sed -n "s/^package: name='\([^']*\)'.*/\1/p")
[[ -n "$TEST_PACKAGE" ]]
read -r MP4_PAUSE MKV_PAUSE < <(python3 -c 'import json; m=json.load(open(".cache/playback-fixtures/fixtures.json"))["staged_media"]; print(m["mp4_pause_at_byte"], m["mkv_pause_at_byte"])')
adb reverse tcp:8088 tcp:8088
adb logcat -c
screen_failed=0
# Separate instrumentation processes: a crash in one engine must not hide the others.
for method in exoPlayerScreenSurvivesStartupAndReentry libmpvPlayerScreenSurvivesStartupAndReentry androidNativePlayerScreenSurvivesStartupAndReentry; do
  timeout 180 adb shell am instrument -w -r \
    -e class "com.nuvio.android.PlayerScreenStartupTest#$method" \
    -e fixture_url http://127.0.0.1:8088 \
    "$TEST_PACKAGE/androidx.test.runner.AndroidJUnitRunner" \
    | tee "playback-renderer-evidence/screen-$method.txt" || screen_failed=1
  grep -q 'OK (1 test)' "playback-renderer-evidence/screen-$method.txt" || screen_failed=1
  adb logcat -d -b all > "playback-renderer-evidence/logcat-$method.txt"
  adb exec-out run-as com.nuviodebug.com cat shared_prefs/nuvio_local_crash_diagnostics.xml > "playback-renderer-evidence/crash-$method.xml" 2>/dev/null || true
done
# Isolated processes ensure one engine crash or hang cannot hide the others.
: > playback-renderer-evidence/screen-default-engine-playback.txt
for method in exoNetworkDefaultProfilePlays exoLocalDefaultProfilePlays libmpvNetworkPlays androidNativeNetworkPlays; do
  timeout 180 adb shell am instrument -w -r \
    -e class "com.nuvio.android.PlaybackEngineStartupTest#$method" \
    -e fixture_url http://127.0.0.1:8088 \
    "$TEST_PACKAGE/androidx.test.runner.AndroidJUnitRunner" \
    | tee "playback-renderer-evidence/screen-default-$method.txt" || screen_failed=1
  grep -q 'OK (1 test)' "playback-renderer-evidence/screen-default-$method.txt" || screen_failed=1
  cat "playback-renderer-evidence/screen-default-$method.txt" >> playback-renderer-evidence/screen-default-engine-playback.txt
  adb logcat -d -b all > "playback-renderer-evidence/logcat-default-$method.txt"
done
adb logcat -d -b all > playback-renderer-evidence/logcat-default-engine-playback.txt
adb exec-out run-as com.nuviodebug.com cat shared_prefs/nuvio_local_crash_diagnostics.xml > playback-renderer-evidence/crash-default-engine-playback.xml 2>/dev/null || true
# Expose the all-engine screen outcome before the longer rendering benchmarks finish.
if [[ -n "${GH_TOKEN:-}" && -n "${GITHUB_REPOSITORY:-}" ]]; then
  SCREEN_FAILED="$screen_failed" python3 - <<'PY_CHECK'
import json, os
from pathlib import Path
root = Path('playback-renderer-evidence')
parts = []
for pattern in ('screen-*.txt', 'crash-*.xml'):
    for path in sorted(root.glob(pattern)):
        parts.append(path.name + '\n' + path.read_text(errors='replace')[:6500])
payload = dict(name='player-screen-startup-evidence', head_sha=os.environ['GITHUB_SHA'],
               status='completed', conclusion='failure' if os.environ['SCREEN_FAILED'] == '1' else 'success',
               output=dict(title='Full-screen lifecycle plus default-engine startup; not hardware certification',
                           summary=('```text\n' + '\n'.join(parts))[:55000] + '\n```'))
(root / 'early-screen-result.json').write_text(json.dumps(payload))
PY_CHECK
  gh api "repos/$GITHUB_REPOSITORY/check-runs" --input playback-renderer-evidence/early-screen-result.json >/dev/null || true
fi
if [[ "${SCREEN_ONLY:-false}" == "true" ]]; then
  [[ "$screen_failed" -eq 0 ]]
  exit
fi
adb shell am instrument -w -r \
  -e class com.nuvio.android.PlaybackStartupFixtureTest \
  -e fixture_url http://127.0.0.1:8088 \
  -e mp4_pause_at_byte "$MP4_PAUSE" -e mkv_pause_at_byte "$MKV_PAUSE" \
  -e samples 3 "$TEST_PACKAGE/androidx.test.runner.AndroidJUnitRunner" \
  | tee playback-renderer-evidence/instrumentation.txt
# am instrument may return zero even when JUnit fails. Require actual two-test success output.
grep -q 'OK (2 tests)' playback-renderer-evidence/instrumentation.txt
if grep -Eq 'FAILURES!!!|INSTRUMENTATION_FAILED|Process crashed' playback-renderer-evidence/instrumentation.txt; then
  exit 1
fi

[[ "$screen_failed" -eq 0 ]]
