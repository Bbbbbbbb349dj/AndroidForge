package com.nuvio.app.features.downloads

import com.nuvio.app.features.streams.StreamItem

/** Estimates never enter the byte-range or final-file validation path. */
internal data class SourceSize(val bytes: Long, val approximate: Boolean)
internal expect suspend fun probeBatchSize(stream: StreamItem): SourceSize?

internal fun advertisedBytes(durationUs: Long, bitsPerSecond: Long): Long? =
    if (durationUs <= 0 || bitsPerSecond <= 0) null
    else (durationUs.toDouble() * bitsPerSecond / 8_000_000.0).toLong().takeIf { it in 1 until Long.MAX_VALUE }

/** One sample accumulator per representation. A short final segment counts only for its duration. */
internal class SampledTrack(val durationUs: Long, private val forecast: Long?) {
    private var measuredUs = 0L
    private var measuredBytes = 0L
    fun add(us: Long, bytes: Long) {
        if (us <= 0L || bytes <= 0L) return
        measuredUs += us
        measuredBytes += bytes
    }
    fun estimate(): Long? {
        if (durationUs <= 0L) return null
        if (measuredUs <= 0L) return forecast
        val fraction = (measuredUs.toDouble() / durationUs).coerceAtMost(1.0)
        val projection = measuredBytes / fraction
        val trust = if (forecast == null) 1.0 else (fraction * 5).coerceAtMost(1.0)
        return (projection * trust + (forecast ?: 0L) * (1 - trust)).toLong().coerceAtLeast(measuredBytes)
    }
}

internal val DownloadItem.displayTotal: Long?
    get() = totalBytes?.takeIf { it > 0 } ?: estimatedBytes?.takeIf { it > downloadedBytes && !isPlayable }
internal expect fun batchStorageBytes(): Long?
