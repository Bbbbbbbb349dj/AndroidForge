@file:OptIn(androidx.media3.common.util.UnstableApi::class)
package com.nuvio.app.features.player

import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.DefaultLoadControl

/** Context changes are evaluated on every real loader decision; explicit user profiles still win. */
internal class PlaybackAdaptiveLoadControl(
    private val delegate: DefaultLoadControl,
    private val local: Boolean,
) : LoadControl by delegate {
    private var loading = false
    override fun shouldContinueLoading(parameters: LoadControl.Parameters): Boolean {
        PlaybackTransferStats.refreshMemoryState()
        val speed = parameters.playbackSpeed.coerceAtLeast(0.25f)
        val bufferedMs = (parameters.bufferedDurationUs / 1000L / speed).toLong()
        val constrained = PlaybackTransferStats.memoryLow || PlaybackTransferStats.thermalStatus >= 3
        val latency = PlaybackTransferStats.rangeLatencyMs
        val minMs = when { local -> 5_000; constrained -> 15_000; latency > 800 -> 30_000; else -> 20_000 }
        val maxMs = when { local -> 15_000; constrained -> 60_000; latency > 800 -> 120_000; else -> 90_000 }
        // The existing allocator/byte budget is authoritative: time policy never overrides memory.
        if (!delegate.shouldContinueLoading(parameters)) { loading = false; return false }
        loading = when {
            bufferedMs < minMs -> true
            bufferedMs >= maxMs -> false
            else -> loading
        }
        return loading
    }
    override fun shouldStartPlayback(parameters: LoadControl.Parameters): Boolean {
        val bufferedMs = parameters.bufferedDurationUs / 1000L / parameters.playbackSpeed.coerceAtLeast(.25f)
        val target = when {
            local -> if (parameters.rebuffering) 1000 else 500
            parameters.rebuffering -> if (PlaybackTransferStats.rangeLatencyMs > 800) 5000 else 3000
            PlaybackTransferStats.rangeLatencyMs > 800 -> 2500
            else -> 1000
        }
        return bufferedMs >= target || (PlaybackTransferStats.memoryLow && delegate.shouldStartPlayback(parameters))
    }
}
