#!/usr/bin/env bash
# Disposable API36 emulator only. No final/release artifact is produced or published.
set -euo pipefail
mkdir -p playback-renderer-evidence
capture() {
  adb logcat -d -s PlaybackFixture:I '*:S' > playback-renderer-evidence/renderer-logcat.txt 2>&1 || true
  adb shell run-as com.nuviodebug.com cat cache/playback-fixture-measurements.jsonl > playback-renderer-evidence/measurements.jsonl 2>playback-renderer-evidence/pull-errors.txt || true
}
trap capture EXIT
APP=$(find androidApp/build/outputs/apk/full/debug -name '*.apk' -type f | head -1)
TEST=$(find androidApp/build/outputs/apk/androidTest/full/debug -name '*.apk' -type f | head -1)
[[ -n "$APP" && -n "$TEST" ]]
adb install -r "$APP"
adb install -r "$TEST"
adb shell pm clear com.nuviodebug.com
AAPT=$(find "$ANDROID_HOME/build-tools" -name aapt2 -type f | sort -V | tail -1)
TEST_PACKAGE=$("$AAPT" dump badging "$TEST" | sed -n "s/^package: name='\([^']*\)'.*/\1/p")
[[ -n "$TEST_PACKAGE" ]]
read -r MP4_PAUSE MKV_PAUSE < <(python3 -c 'import json; m=json.load(open(".cache/playback-fixtures/fixtures.json"))["staged_media"]; print(m["mp4_pause_at_byte"], m["mkv_pause_at_byte"])')
adb reverse tcp:8088 tcp:8088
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
