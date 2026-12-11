package com.nuvio.app.features.player

import com.nuvio.app.features.home.RecommendationPreferencesStore
import com.nuvio.app.features.home.recommendationKey
import com.nuvio.app.features.watchprogress.WatchProgressClock
import kotlin.time.TimeSource

/** Records actual advancing playback time. No source URLs, seeked minutes or paused time. */
internal class RecommendationViewingRecorder(
    private val profileId: Int, type: String, id: String,
) {
    private val key = recommendationKey(type, id)
    private var mark = TimeSource.Monotonic.markNow()
    private var previous: PlayerPlaybackSnapshot? = null
    private var pending = 0L
    private var total = 0L
    private var countedSession = false
    private var countedCompletion = false
    private var sessions = 0
    private var completions = 0

    fun sample(snapshot: PlayerPlaybackSnapshot, scrubbing: Boolean) {
        val elapsed = mark.elapsedNow().inWholeMilliseconds
        mark = TimeSource.Monotonic.markNow()
        val old = previous
        previous = snapshot.takeUnless { scrubbing }
        if (old != null && !scrubbing && elapsed in 1L..2500L &&
            old.isPlaying && !old.isLoading && !old.isOpening &&
            !snapshot.isLoading && !snapshot.isOpening) {
            val advance = snapshot.positionMs - old.positionMs
            val speed = old.playbackSpeed.coerceIn(.25f, 4f)
            val expected = elapsed * speed
            // Discontinuities (seeks, source switches) do not create watch time.
            if (advance > 0 && advance <= expected + 600 && advance >= expected * .25) {
                val consumed = minOf(elapsed, (advance / speed).toLong()).coerceAtLeast(0)
                pending += consumed
                total += consumed
            }
        }
        if (!countedSession && total >= 300_000L) {
            countedSession = true
            sessions++
        }
        if (!countedCompletion && total >= 300_000L && snapshot.isEnded) {
            countedCompletion = true
            completions++
        }
        if (pending >= 30_000L || sessions > 0 || completions > 0) flush()
    }

    fun flush() {
        if (pending == 0L && sessions == 0 && completions == 0) return
        RecommendationPreferencesStore.recordViewing(profileId, key, pending, sessions, completions,
            WatchProgressClock.nowEpochMs())
        pending = 0
        sessions = 0
        completions = 0
    }
}
