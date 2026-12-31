#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/../.."
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
d8="${ANDROID_HOME:?}/build-tools/37.0.0/d8"
mkdir "$tmp"/{caller,good,bad}
cat > "$tmp/DownloadItem.java" <<'JAVA'
package com.nuvio.app.features.downloads;
class DownloadItem { Object getOfflineSkip() { return null; } }
class AndroidDownloadScheduler {
  int activeWorkerCount() { return 0; }
  void cancelOwnership(String id) {}
  void deferExecution() {}
  boolean hasExecutionOwner() { return false; }
  boolean ownsGeneration() { return false; }
}
JAVA
cat > "$tmp/Caller.java" <<'JAVA'
package com.nuvio.app.features.downloads;
class Caller {
  void run(AndroidDownloadScheduler s, DownloadItem item) {
    s.activeWorkerCount(); s.cancelOwnership("test"); s.deferExecution();
    s.hasExecutionOwner(); s.ownsGeneration(); item.getOfflineSkip();
  }
}
JAVA
javac --release 11 -d "$tmp/good" "$tmp/DownloadItem.java"
javac --release 11 -cp "$tmp/good" -d "$tmp/caller" "$tmp/Caller.java"
sed -i 's/\([A-Za-z]\+\)(/\1$main(/g' "$tmp/DownloadItem.java"
javac --release 11 -d "$tmp/bad" "$tmp/DownloadItem.java"
for kind in caller good bad; do
  "$d8" --min-api 26 --output "$tmp/$kind" "$tmp/$kind"/com/nuvio/app/features/downloads/*.class
done
for kind in good bad; do
  python3 - "$tmp" "$kind" <<'PY'
import sys,zipfile
root,kind=sys.argv[1:]
with zipfile.ZipFile(root+'/'+kind+'.zip','w') as z:
    z.write(root+'/caller/classes.dex','classes.dex')
    z.write(root+'/'+kind+'/classes.dex','classes9.dex')
PY
done
python3 qa/372/dex_audit.py "$tmp/good.zip"
if python3 qa/372/dex_audit.py "$tmp/bad.zip" > "$tmp/report"; then exit 1; fi
test "$(grep -c 'missing stable definition' "$tmp/report")" = 6
echo 'PASS six mismatched definitions rejected across two fixture DEX files'
