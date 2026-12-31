package com.nuvio.app.features.streams

private val subtitleMarker = Regex("""(?i)\b(?:sub(?:s|titles?|bed)?|cc|sdh)\b""")
private val audioMarker = Regex("""(?i)\b(?:audio|dub(?:bed)?)\b""")
private val releaseQuality = Regex("""(?i)\b(?:2160p|1440p|1080p|720p|480p|360p|4k)\b""")
private val audioSeparator = Regex("""[|;\n\[\]]""")
private val languageSeparator = Regex("""[\s,:+/&.()_-]+""")

/** Never read external subtitle tracks, URLs or provider names as audio evidence. */
internal fun audioTags(parsed: List<String>, label: String): Set<String> {
    val codes = mutableSetOf<String>()
    var multi = false
    fun add(value: String, structured: Boolean) {
        val tokens = value.lowercase().split(languageSeparator).filter { it.isNotBlank() }
        val info = SmartLanguageReader.read("", tokens.joinToString(" "), if (structured) tokens else emptyList())
        codes += info.codes.filter { it != "cc" && it.all(Char::isLetter) }
        multi = multi || info.multiAudio
    }
    parsed.filterNot(subtitleMarker::containsMatchIn).forEach { add(it, true) }
    audioSeparator.split(label).forEach { part ->
        // A provider may name a release "1080p Hindi" without adding the word audio.
        // Keep bare language inference confined to release labels and exclude subtitle fields.
        if (!subtitleMarker.containsMatchIn(part) &&
            (audioMarker.containsMatchIn(part) || releaseQuality.containsMatchIn(part))) add(part, false)
    }
    if (multi || codes.size > 1) codes += "multi"
    return codes.ifEmpty { setOf("?") }
}
