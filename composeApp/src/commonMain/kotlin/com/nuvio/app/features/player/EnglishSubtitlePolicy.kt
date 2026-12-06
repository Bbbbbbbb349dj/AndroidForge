package com.nuvio.app.features.player

/** English identification for the built-in English search; not a global track filter. */
internal fun isEnglishSubtitle(language: String?, label: String? = null): Boolean {
    val normalized = normalizeLanguageCode(language)
    if (normalized != null && normalized != "unknown" && normalized != "und") {
        return normalized.substringBefore('-') in setOf("en", "eng")
    }
    return Regex("(?i)\\b(english|eng|en)\\b").containsMatchIn(label.orEmpty())
}

internal fun builtInEnglishSubtitleRequest(type: String, videoId: String): SubtitleAddonRequest? {
    if (type !in setOf("movie", "series") || !Regex("tt\\d+(?::\\d+:\\d+)?").matches(videoId)) return null
    return SubtitleAddonRequest(
        url = "https://opensubtitles-v3.strem.io/subtitles/$type/$videoId.json",
        addonId = "builtin:opensubtitles-v3", addonName = "OpenSubtitles",
    )
}
