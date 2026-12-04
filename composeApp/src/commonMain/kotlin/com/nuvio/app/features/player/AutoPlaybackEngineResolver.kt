package com.nuvio.app.features.player

/**
 * Mirrors NuvioTV's `resolveAutoInternalPlayerEngine()`: anime goes to libmpv, everything else to
 * ExoPlayer, HDR/Dolby Vision takes precedence over anime. Requested anime GL effects
 * use ExoPlayer, because the libmpv integration does not attach this effect pipeline.
 */
internal fun resolveAutoPlaybackEngine(
    playbackEngineSetting: AndroidPlaybackEngine,
    videoId: String?,
    streamFilename: String?,
    streamName: String?,
    streamDescription: String?,
    contentTitle: String?,
    genres: List<String>,
    country: String?,
    animeEnhancementEnabled: Boolean = false,
): AndroidPlaybackEngine? {
    if (playbackEngineSetting != AndroidPlaybackEngine.Auto) return null

    val streamMetadataText = buildString {
        streamFilename?.let { appendLine(it) }
        streamName?.let { appendLine(it) }
        streamDescription?.let { appendLine(it) }
        append(contentTitle.orEmpty())
    }

    // HDR / Dolby Vision takes precedence: libmpv would improperly tonemap it to SDR.
    if (HDR_OR_DOLBY_VISION_REGEX.containsMatchIn(streamMetadataText)) {
        return AndroidPlaybackEngine.ExoPlayer
    }

    // Metadata is a hint, not proof of decoder support. Native HDR remains preferred.
    if (requiresBroadCodecSupport(streamMetadataText)) return AndroidPlaybackEngine.Libmpv

    if (isAnimeContent(videoId, genres, country)) {
        return if (animeEnhancementEnabled) AndroidPlaybackEngine.ExoPlayer else AndroidPlaybackEngine.Libmpv
    }

    // Native compatibility first; Cinema Studio can explicitly activate libmpv.
    return AndroidPlaybackEngine.ExoPlayer
}

internal fun isAnimeContent(
    videoId: String?,
    genres: List<String>,
    country: String?,
): Boolean {
    val hasAnimeId = videoId?.startsWith("kitsu:") == true ||
        videoId?.startsWith("mal:") == true ||
        videoId?.startsWith("anilist:") == true
    if (hasAnimeId) return true

    if (genres.any { it.equals("anime", ignoreCase = true) }) return true

    return genres.any { it.equals("animation", ignoreCase = true) } && isJapan(country)
}

private val HDR_OR_DOLBY_VISION_REGEX = Regex("""(?i)\b(hdr|hdr10\+?|dv|dolby\s*vision)\b""")

// TMDB enrichment rewrites `country` as comma-joined ISO codes ("US, GB"), addon metadata as
// full names ("Japan") — match whole comma-separated tokens.
private fun isJapan(country: String?): Boolean =
    country?.split(',')?.any { token ->
        val value = token.trim()
        value.equals("japan", ignoreCase = true) || value.equals("jp", ignoreCase = true)
    } == true

/** Prefer the broad demuxer/decoder stack for explicitly advertised uncommon formats. */
internal fun requiresBroadCodecSupport(metadata: String): Boolean =
    BROAD_CODEC_REGEX.containsMatchIn(metadata)

private val BROAD_CODEC_REGEX = Regex(
    """(?i)\b(vvc|h[. _-]?266|vc[. _-]?1|xvid|divx|true[. _-]?hd|dts[. _-]?hd|dts[. :_-]?x|remux|m2ts|wmv|avi)\b""",
)

/** Never revisit an engine that failed for the same source. Keep plugin players out of auto recovery. */
internal fun nextLocalRecoveryEngine(
    current: AndroidPlaybackEngine,
    attempted: Set<AndroidPlaybackEngine>,
): AndroidPlaybackEngine? {
    val order = when (current) {
        AndroidPlaybackEngine.Libmpv -> listOf(AndroidPlaybackEngine.ExoPlayer, AndroidPlaybackEngine.Vlc)
        AndroidPlaybackEngine.Vlc -> listOf(AndroidPlaybackEngine.Libmpv, AndroidPlaybackEngine.ExoPlayer)
        else -> listOf(AndroidPlaybackEngine.Libmpv, AndroidPlaybackEngine.Vlc, AndroidPlaybackEngine.ExoPlayer)
    }
    return order.firstOrNull { it != current && it !in attempted }
}
