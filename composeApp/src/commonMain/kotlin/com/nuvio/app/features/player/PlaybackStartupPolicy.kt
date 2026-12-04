package com.nuvio.app.features.player

/** Bounded startup buffering: avoid repeatedly entering playback with an empty queue. */
internal object PlaybackStartupPolicy {
    const val startBufferMs = 900
    // Initial startup and recovery are separate: don't repeatedly resume into an empty buffer.
    const val networkRebufferMs = 5_000
    const val localRebufferMs = 250
    const val localStartBufferMs = 250

    /** Keep forward cache bounded by physical RAM; avoid large allocations on low-memory phones. */
    fun mpvForwardCacheMb(deviceMemoryMb: Int): Int = (deviceMemoryMb / 32).coerceIn(32, 256)

    fun mpvBackCacheMb(deviceMemoryMb: Int): Int = (mpvForwardCacheMb(deviceMemoryMb) / 4).coerceIn(8, 64)
}

/** Detect timeline progress without a rendered video frame; ignore stalls and large seeks. */
internal class FirstVideoFrameGuard(private val thresholdMs: Long = 8_000L) {
    private var attempt = -1
    private var lastPositionMs: Long? = null
    private var advancingMs = 0L
    private var rendered = false
    private var reported = false

    private fun resetIfNeeded(newAttempt: Int) {
        if (attempt == newAttempt) return
        attempt = newAttempt
        lastPositionMs = null
        advancingMs = 0L
        rendered = false
        reported = false
    }

    fun onRendered(attempt: Int) {
        resetIfNeeded(attempt)
        rendered = true
    }

    fun sample(attempt: Int, positionMs: Long, eligible: Boolean): Boolean {
        resetIfNeeded(attempt)
        val previous = lastPositionMs
        lastPositionMs = if (eligible) positionMs else null
        if (rendered || reported || !eligible || previous == null) {
            advancingMs = 0L
            return false
        }
        val delta = positionMs - previous
        if (delta !in 1L..3_000L) {
            advancingMs = 0L
            return false
        }
        advancingMs += delta
        if (advancingMs < thresholdMs) return false
        reported = true
        return true
    }
}
