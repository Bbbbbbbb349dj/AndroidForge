#!/usr/bin/env bash
# Exact-APK install gate. Does not certify playback, decoder compatibility, or UI.
set -euo pipefail
: "${APK_PATH:?Set APK_PATH to the exact signed APK}"
: "${PACKAGE_ID:?Set PACKAGE_ID to the expected application ID}"
: "${EXPECTED_VERSION_CODE:?Set EXPECTED_VERSION_CODE explicitly}"
[[ -f "$APK_PATH" ]] || { echo 'APK does not exist' >&2; exit 1; }
[[ "$PACKAGE_ID" =~ ^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+$ ]] || exit 1
[[ "$EXPECTED_VERSION_CODE" =~ ^[0-9]+$ ]] || exit 1
mkdir -p install-diagnostics
# pipefail preserves adb failure, even if it prints to stdout and tee succeeds.
adb install --no-streaming -r "$APK_PATH" 2>&1 | tee install-diagnostics/install-result.txt
grep -qx 'Success' install-diagnostics/install-result.txt
adb shell dumpsys package "$PACKAGE_ID" > install-diagnostics/installed-package.txt
python3 - "$EXPECTED_VERSION_CODE" <<'PY'
from pathlib import Path
import re, sys
text = Path('install-diagnostics/installed-package.txt').read_text()
versions = re.findall(r'\bversionCode=(\d+)\b', text)
if not versions or any(version != sys.argv[1] for version in versions):
    raise SystemExit('Installed package version does not match the exact candidate')
PY
# Report success only after install AND package/version validation succeeded.
if [[ -n "${GITHUB_STEP_SUMMARY:-}" ]]; then
  printf 'Exact APK installed; package `%s`, version code `%s`. Playback/UI not exercised.\n' \
    "$PACKAGE_ID" "$EXPECTED_VERSION_CODE" >> "$GITHUB_STEP_SUMMARY"
fi
