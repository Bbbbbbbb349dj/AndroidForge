package com.nuvio.app.features.player

import androidx.compose.runtime.staticCompositionLocalOf

/** Logical viewing identity: intentionally excludes source URL, backend, focus and network. */
internal data class PlaybackWarningIdentity(
    val profileId: Int,
    val launchId: Long?,
    val parentId: String,
    val parentType: String,
    val videoId: String?,
    val season: Int?,
    val episode: Int?,
)

internal class PlaybackWarningGate {
    var identity: PlaybackWarningIdentity? = null
        private set
    private var presented = false

    /** Returns true only at an actual logical-playback boundary, never on reattachment. */
    fun enter(next: PlaybackWarningIdentity): Boolean {
        if (identity == next) return false
        identity = next
        presented = false
        return true
    }

    fun claim(eligible: Boolean): Boolean {
        if (!eligible || identity == null || presented) return false
        presented = true
        return true
    }
}

/** Matches the existing overlay's animations + five-second dwell, without extending on focus. */
internal fun parentalGuidePresentationDurationMs(warningCount: Int): Long =
    6_500L + 490L * warningCount.coerceIn(1, 5)

internal val LocalPlaybackWarningIdentity = staticCompositionLocalOf<PlaybackWarningIdentity?> { null }
