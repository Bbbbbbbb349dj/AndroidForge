package com.nuvio.app.features.downloads

/** Process-wide admission budget; heap is sampled from the actual JVM, not device RAM. */
internal object DownloadResourceBudget {
    fun heapPercent(): Int = Runtime.getRuntime().let {
        ((it.totalMemory() - it.freeMemory()) * 100 / it.maxMemory().coerceAtLeast(1)).toInt()
    }

    fun runtimeActiveLimit(): Int = activeLimit().let { if (downloadPlaybackBusy()) minOf(it, 1) else it }

    // User limits are ceilings; recovery cannot override this safety constraint.
    fun activeLimit(heapPercent: Int = heapPercent()): Int = when {
        heapPercent >= 85 -> 0
        heapPercent >= 70 -> 1
        else -> 2
    }
}
