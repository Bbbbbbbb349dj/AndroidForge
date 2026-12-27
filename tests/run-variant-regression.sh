#!/usr/bin/env bash
set -euo pipefail
d=$(mktemp -d)
trap 'rm -rf "$d"' EXIT
p=composeApp/src/commonMain/kotlin/com/nuvio/app/features/cloudstream
{
 echo 'package com.nuvio.app.features.cloudstream'
 sed -n '/^data class CloudStreamEpisode(/,/^)/p' "$p/CloudStreamModels.kt"
 cat <<'KOTLIN'
fun main() {
    val rows = (1..1555).flatMap { n ->
        listOf("Subbed" to CloudStreamEpisode("original:$n","E$n",1,n),
               "Dubbed" to CloudStreamEpisode("dub:$n","E$n",1,n))
    }
    val grouped = groupLanguageVariants(rows)
    check(grouped.size == 1555)
    grouped.forEachIndexed { i, ep ->
        check(decodeLanguageVariants(ep.data) == listOf("Subbed" to "original:${i+1}", "Dubbed" to "dub:${i+1}"))
    }
    check(groupLanguageVariants(rows.take(2) + rows.first()).size == 3)
    check(groupLanguageVariants(rows.take(2).map { it.first to it.second.copy(season = 0) }).size == 2)
    println("3110 variant routes, ambiguous pairs and specials passed")
}
KOTLIN
} > "$d/Fixture.kt"
kotlinc "$d/Fixture.kt" "$p/LanguageVariants.kt" -include-runtime -d "$d/check.jar"
java -jar "$d/check.jar"
