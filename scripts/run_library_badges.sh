#!/usr/bin/env bash
# Headless semantics/persistence test, disposable debug app only; no captures/user-app operations.
set -euo pipefail
mkdir -p playback-renderer-evidence
capture_logs() {
  adb logcat -d -b crash > playback-renderer-evidence/library-badges-crash-logcat.txt 2>&1 || true
  adb shell dumpsys activity exit-info com.nuviodebug.com > playback-renderer-evidence/library-badges-exit-info.txt 2>&1 || true
}
trap capture_logs EXIT
APP=$(find androidApp/build/outputs/apk/full/debug -name '*.apk' -type f | head -1)
TEST=$(find androidApp/build/outputs/apk/androidTest/full/debug -name '*.apk' -type f | head -1)
AAPT=$(find "$ANDROID_HOME/build-tools" -name aapt2 -type f | sort -V | tail -1)
"$AAPT" dump badging "$APP" > playback-renderer-evidence/library-badges-app-metadata.txt
grep -q "^package: name='com.nuviodebug.com'" playback-renderer-evidence/library-badges-app-metadata.txt
"$AAPT" dump badging "$TEST" > playback-renderer-evidence/library-badges-test-metadata.txt
TEST_PACKAGE=$(sed -n "s/^package: name='\([^']*\)'.*/\1/p" playback-renderer-evidence/library-badges-test-metadata.txt)
[[ -n "$TEST_PACKAGE" ]]
adb install --no-streaming -r "$APP"
adb install --no-streaming -r "$TEST"
adb logcat -c
timeout 240 adb shell am instrument -w -r \
  -e class com.nuvio.android.LibraryMembershipRenderingTest,com.nuvio.android.DiscoveryPersistenceTest \
  "$TEST_PACKAGE/androidx.test.runner.AndroidJUnitRunner" \
  | tee playback-renderer-evidence/library-badges-instrumentation.txt
grep -q 'OK (2 tests)' playback-renderer-evidence/library-badges-instrumentation.txt
! grep -Eq 'FAILURES!!!|INSTRUMENTATION_FAILED|Process crashed' playback-renderer-evidence/library-badges-instrumentation.txt
