#!/usr/bin/env bash
# Unmodified published reference in its own disposable emulator; no production data.
set -euo pipefail
exec > >(tee original-reference-session.log) 2>&1
[[ "${QA_ORIGINAL_NUVIO_REFERENCE:-}" == true ]]
[[ "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" == 1 ]]
APK=original-reference/androidApp-full-x86_64-release.apk
AAPT="$(find "$ANDROID_HOME/build-tools" -name aapt -type f | sort -V | tail -1)"
"$AAPT" dump badging "$APK" | tee original-reference/apk-badging.txt
grep -q "package: name='com.nuvio.app'" original-reference/apk-badging.txt
# Fresh separate emulator, install only; no uninstall, data clearing, signature changes or QA preference seeding.
adb install "$APK"
adb install -r vlc-reference/VLC-Android-3.6.5-x86_64.apk
adb shell wm size 1080x2400
adb shell wm density 420
python3 qa/exploratory_fixture.py serve > original-reference/fixture-server.txt 2>&1 &
python3 qa/emulator_console.py serve --minutes "${1:-55}"
