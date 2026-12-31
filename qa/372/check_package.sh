#!/bin/bash
# Static checks only. Never installs or signs anything.
set -euo pipefail
original=${1:?provide original installed APK}
candidate=${2:?provide newly built APK}
sdk="${ANDROID_HOME:?}/build-tools/37.0.0"
pkg=com.nuvio.enhanced.player330.preview170perf.batchview372
certificates() {
  "$sdk/apksigner" verify --print-certs "$1" |
    sed -nE 's/^Signer #[0-9]+ certificate SHA-256 digest: ([a-fA-F0-9]+)$/\1/p' | sort
}
for apk in "$original" "$candidate"; do
  "$sdk/aapt" dump badging "$apk" | grep -F "package: name='$pkg' versionCode='372' versionName='1.70'"
done
old=$(certificates "$original")
new=$(certificates "$candidate")
[[ -n "$old" && "$old" == "$new" ]] || { echo "Missing or incompatible signing identity" >&2; exit 1; }
unzip -tqq "$candidate"
"$sdk/zipalign" -c -P 16 4 "$candidate"
python3 "$(dirname "$0")/../../scripts/audit-preview-apk.py" "$candidate" --require-arm64 --original "$original"
python3 "$(dirname "$0")/dex_audit.py" "$candidate"
sha256sum "$candidate"
