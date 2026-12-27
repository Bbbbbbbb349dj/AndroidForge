#!/usr/bin/env bash
set -euo pipefail
d=$(mktemp -d)
trap 'rm -rf "$d"' EXIT
p=composeApp/src/commonMain/kotlin/com/nuvio/app/features/streams
{
 echo 'package com.nuvio.app.features.streams'
 sed -n '/^internal data class SmartStreamLanguages/,/    fun preferredLanguages()/{ /fun preferredLanguages()/!p; }' "$p/SmartStreamLanguages.kt"
 cat <<'KOTLIN'
}
fun main() {
    check(audioTags(emptyList(), "Hindi Audio | English Subtitles") == setOf("hi"))
    check(audioTags(listOf("eng","Hindi"), "") == setOf("hi","en","multi"))
    check(audioTags(emptyList(), "English subtitles") == setOf("?"))
    check(audioTags(emptyList(), "Dual Audio") == setOf("multi"))
    check(audioTags(emptyList(), "1080p") == setOf("?"))
    check(audioTags(listOf("ja"), "English CC") == setOf("ja"))
    println("Audio tags, subtitle exclusions, multi and unknown passed")
}
KOTLIN
} > "$d/Fixture.kt"
kotlinc "$d/Fixture.kt" "$p/AudioTags.kt" -include-runtime -d "$d/check.jar"
java -jar "$d/check.jar"
