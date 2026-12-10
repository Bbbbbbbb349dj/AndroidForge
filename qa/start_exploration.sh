#!/usr/bin/env bash
set -euo pipefail
exec > >(tee qa-session.log) 2>&1
trap 'echo "QA environment operation failed at line $LINENO"' ERR
adb install -r qa-cached-apk/app.apk
adb shell pm list packages | grep nuvio
adb install -r vlc-reference/VLC-Android-3.6.5-x86_64.apk
adb shell wm size 1080x2400
adb shell wm density 420
python3 qa/exploratory_fixture.py seed
python3 qa/download_engine_fixture.py seed
python3 qa/exploratory_fixture.py serve > qa-fixture-server.log 2>&1 &
python3 qa/emulator_console.py serve --minutes "${1:-55}"
