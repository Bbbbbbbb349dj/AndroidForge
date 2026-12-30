@file:OptIn(androidx.media3.common.util.UnstableApi::class)
package com.nuvio.app.features.player

import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.upstream.Allocator

/** Context changes are evaluated on every real loader decision; explicit user profiles still win. */
internal class PlaybackAdaptiveLoadControl(
    private val delegate: DefaultLoadControl,
    private val local: Boolean,
    private val adaptTime: Boolean = true,
) : LoadControl {
    // Kotlin interface delegation does not forward Java default methods. Media3's
    // defaults throw for required callbacks, including one invoked by ExoPlayer's
    // constructor. Forward the entire current interface explicitly, as LiveStartLoadControl does.
    override fun onPrepared(playerId: PlayerId) {
        loading = false
        delegate.onPrepared(playerId)
        com.nuvio.app.core.diagnostics.Observability.event("playback", "allocator-prepared", metrics = mapOf("allocatorBytes" to delegate.allocator.totalBytesAllocated.toLong()))
    }
    override fun onTracksSelected(
        parameters: LoadControl.Parameters,
        trackGroups: TrackGroupArray,
        trackSelections: Array<out ExoTrackSelection?>,
    ) = delegate.onTracksSelected(parameters, trackGroups, trackSelections)
    override fun onStopped(playerId: PlayerId) {
        loading = false
        delegate.onStopped(playerId)
    }
    override fun onReleased(playerId: PlayerId) {
        loading = false
        delegate.onReleased(playerId)
        com.nuvio.app.core.diagnostics.Observability.event("playback", "allocator-released", metrics = mapOf("allocatorBytes" to delegate.allocator.totalBytesAllocated.toLong()))
    }
    override fun getAllocator(): Allocator = delegate.allocator
    override fun getBackBufferDurationUs(playerId: PlayerId): Long = delegate.getBackBufferDurationUs(playerId)
    override fun retainBackBufferFromKeyframe(playerId: PlayerId): Boolean = delegate.retainBackBufferFromKeyframe(playerId)
    override fun shouldContinuePreloading(
        timeline: Timeline,
        mediaPeriodId: MediaSource.MediaPeriodId,
        bufferedDurationUs: Long,
    ): Boolean = heapPercent() < 70 && delegate.shouldContinuePreloading(timeline, mediaPeriodId, bufferedDurationUs)

    private var loading = false
    private var lastSampleMs = 0L
    private fun heapPercent(): Long = Runtime.getRuntime().let {
        (it.totalMemory() - it.freeMemory()) * 100L / it.maxMemory().coerceAtLeast(1L)
    }
    override fun shouldContinueLoading(parameters: LoadControl.Parameters): Boolean {
        PlaybackTransferStats.refreshMemoryState()
        val speed = parameters.playbackSpeed.coerceAtLeast(0.25f)
        val bufferedMs = (parameters.bufferedDurationUs / 1000L / speed).toLong()
        val heap = heapPercent()
        val allocated = delegate.allocator.totalBytesAllocated.toLong()
        // Leave room for decoders and UI; do not deadlock startup if no playable buffer exists.
        val pressureStop = heap >= 85 && allocated >= 8L * 1024 * 1024 && bufferedMs >= 1000 && delegate.shouldStartPlayback(parameters)
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastSampleMs >= 5000L) {
            lastSampleMs = now
            com.nuvio.app.core.diagnostics.Observability.event("playback", "allocator-sample", metrics = mapOf(
                "allocatorBytes" to allocated, "heapPercent" to heap, "bufferedMs" to bufferedMs,
                "pressureStop" to if (pressureStop) 1L else 0L))
        }
        if (pressureStop) { loading = false; return false }
        val constrained = heap >= 70 || PlaybackTransferStats.memoryLow || PlaybackTransferStats.thermalStatus >= 3
        val latency = PlaybackTransferStats.rangeLatencyMs
        val minMs = when { local -> 5_000; constrained -> 15_000; latency > 800 -> 30_000; else -> 20_000 }
        val maxMs = when { local -> 15_000; constrained -> 60_000; latency > 800 -> 120_000; else -> 90_000 }
        // The existing allocator/byte budget is authoritative: time policy never overrides memory.
        if (!delegate.shouldContinueLoading(parameters)) { loading = false; return false }
        if (!adaptTime) return true
        loading = when {
            bufferedMs < minMs -> true
            bufferedMs >= maxMs -> false
            else -> loading
        }
        return loading
    }
    override fun shouldStartPlayback(parameters: LoadControl.Parameters): Boolean {
        val bufferedMs = parameters.bufferedDurationUs / 1000L / parameters.playbackSpeed.coerceAtLeast(.25f)
        if (!adaptTime) return delegate.shouldStartPlayback(parameters)
        val target = when {
            local -> if (parameters.rebuffering) 1000 else 500
            parameters.rebuffering -> if (PlaybackTransferStats.rangeLatencyMs > 800) 5000 else 3000
            PlaybackTransferStats.rangeLatencyMs > 800 -> 2500
            else -> 1000
        }
        // A local byte budget may be full before 500 ms of a high-bitrate/10-bit
        // stream fits. The delegate then stops loading AND explicitly permits start.
        // Discarding that decision deadlocks startup with initialized decoders but no frame.
        return bufferedMs >= target || delegate.shouldStartPlayback(parameters)
    }
}
