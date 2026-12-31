#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/../.."
lib="${GRADLE_HOME:?set GRADLE_HOME to the unpacked wrapper distribution}/lib"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
src=composeApp/src/androidMain/kotlin/com/nuvio/app/features/downloads
cp=$(printf '%s:' "$lib"/kotlin-stdlib-*.jar "$lib"/kotlinx-coroutines-core-jvm-*.jar)
java -cp "$lib/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -classpath "$cp" -d "$tmp" "$src"/DownloadRange{Pipeline,Validation}.kt "$src"/../../core/diagnostics/LinkageSummary.kt qa/372/TransferSmoke.kt
java -cp "$tmp:$cp" com.nuvio.app.features.downloads.TransferSmokeKt
