#!/usr/bin/env bash
set -euo pipefail
d=$(mktemp -d)
trap 'rm -rf "$d"' EXIT
p=composeApp/src/commonMain/kotlin/com/nuvio/app/features/downloads
# Compile the production parser and matcher in isolation, without Android or an emulator.
python3 - "$p/LocalFolderVideosPlatform.kt" "$d/Parser.kt" <<'PY'
from pathlib import Path
import sys
source=Path(sys.argv[1]).read_text()
body=source[source.index("data class LocalVideoFolder"):source.index("data class LocalPlaylistEpisode")]
Path(sys.argv[2]).write_text("package com.nuvio.app.features.downloads\nclass LocalSidecarSubtitleItem\n"+body)
PY
kotlinc "$d/Parser.kt" "$p/LocalMediaIdentity.kt" tests/local-media-regression.kt -include-runtime -d "$d/tests.jar"
java -jar "$d/tests.jar"
