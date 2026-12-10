#!/usr/bin/env bash
# Disposable emulator only. Never uninstall, clear data, force an ABI, downgrade or launch media.
set -euo pipefail
: "${BASELINE_APK_PATH:?}"
: "${APK_PATH:?}"
[[ "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" == 1 ]]
mkdir -p install-diagnostics
capture_diagnostics() {
  status=$?
  trap - EXIT
  adb shell getprop > install-diagnostics/emulator-properties.txt 2>&1 || true
  adb logcat -d -t 2000 -v threadtime > install-diagnostics/package-manager-logcat.txt 2>&1 || true
  exit "$status"
}
trap capture_diagnostics EXIT
# Start with the actual previous signed release. If this fails, still attempt the
# candidate to collect its own error, but never claim an upgrade passed.
set +e
adb install --no-streaming -r "$BASELINE_APK_PATH" > install-diagnostics/baseline-install.txt 2>&1
baseline_status=$?
set -e
cat install-diagnostics/baseline-install.txt
bash scripts/verify_android_install.sh
if [[ "$baseline_status" != 0 ]]; then
  echo 'Candidate installed fresh, but baseline failed; upgrade verification BLOCKED.' >&2
  exit 1
fi
printf 'Actual signed baseline installed and exact candidate installed over it without uninstall or data clearing. Playback and user-device data retention NOT tested.\n' > install-diagnostics/upgrade-result.txt
