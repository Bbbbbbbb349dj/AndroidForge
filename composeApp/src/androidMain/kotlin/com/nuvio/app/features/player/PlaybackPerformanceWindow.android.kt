package com.nuvio.app.features.player

import android.os.SystemClock
import com.nuvio.app.core.logging.InAppLogger

/** Native counter deltas, never UI clock deltas or source-format FPS estimates.
 * A rendered count means submitted by the backend, not proof of compositor presentation.
 * Pause/buffering/seek and counter reset discard the window rather than reporting fake low FPS.
 */
internal class PlaybackPerformanceWindow(private val engine: String) {
    private var startedAt = 0L
    private var previous = LongArray(3)

    fun observe(active: Boolean, input: Long, rendered: Long, dropped: Long, decoder: String?, sourceFps: Float?) {
        val now = SystemClock.elapsedRealtime()
        val counters = longArrayOf(input, rendered, dropped)
        if (!active || startedAt == 0L || counters.indices.any { counters[it] < previous[it] }) {
            startedAt = now
            previous = counters
            return
        }
        val elapsed = now - startedAt
        if (elapsed < 5_000L) return
        val delta = LongArray(3) { counters[it] - previous[it] }
        val message = "engine=$engine decoder=${decoder ?: "unknown"} " +
            "intervalMs=$elapsed inputDelta=${delta[0]} renderedDelta=${delta[1]} droppedDelta=${delta[2]} " +
            "submittedFps=${delta[1] * 1000.0 / elapsed} sourceFormatFps=$sourceFps"
        InAppLogger.info("PlaybackPerf", message)
        android.util.Log.i("PlaybackPerf", message)
        startedAt = now
        previous = counters
    }
}
