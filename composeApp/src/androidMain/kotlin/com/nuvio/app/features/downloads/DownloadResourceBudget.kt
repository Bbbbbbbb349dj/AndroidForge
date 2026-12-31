package com.nuvio.app.features.downloads

/** Process-wide admission budget; heap is sampled from the actual JVM, not device RAM. */
internal object DownloadResourceBudget {
    fun heapPercent(): Int = Runtime.getRuntime().let {
        ((it.totalMemory() - it.freeMemory()) * 100 / it.maxMemory().coerceAtLeast(1)).toInt()
    }

    fun runtimeActiveLimit(): Int = activeLimit().let { if (downloadPlaybackBusy()) minOf(it, 1) else it }

    // A transfer has a single writer. Cap read-ahead when foreground playback needs bandwidth.
    fun transferLanes(heap: Int = heapPercent(), playing: Boolean = downloadPlaybackBusy()): Int = when {
        playing || heap >= 70 -> 1
        heap >= 55 -> minOf(2, DownloadsSettingsRepository.connections.value)
        else -> DownloadsSettingsRepository.connections.value
    }

    // Each of ten possible owners has a base lane. Extra lanes never block a new owner.
    private val extras = kotlinx.coroutines.sync.Semaphore(10)
    private class Allocation(val count: Int) : kotlin.coroutines.AbstractCoroutineContextElement(Key) {
        companion object Key : kotlin.coroutines.CoroutineContext.Key<Allocation>
    }

    suspend fun allocatedLanes(): Int = minOf(
        kotlin.coroutines.coroutineContext[Allocation]?.count ?: 1, transferLanes()
    )

    suspend fun <T> withLanes(requested: Int, block: suspend (Int) -> T): T {
        var count = 1
        try {
            while (count < requested.coerceIn(1, 10) && extras.tryAcquire()) count++
            return kotlinx.coroutines.withContext(Allocation(count)) { block(count) }
        } finally {
            repeat(count - 1) { extras.release() }
        }
    }

    // User limits are ceilings; recovery cannot override this safety constraint.
    fun activeLimit(heapPercent: Int = heapPercent()): Int = when {
        heapPercent >= 85 -> 0
        heapPercent >= 70 -> 1
        heapPercent >= 55 -> 3
        else -> 10
    }
}
