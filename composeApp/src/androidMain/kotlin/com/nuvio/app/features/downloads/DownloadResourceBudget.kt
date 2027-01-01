package com.nuvio.app.features.downloads

/** Process-wide admission budget; heap is sampled from the actual JVM, not device RAM. */
internal object DownloadResourceBudget {
    fun heapPercent(): Int = Runtime.getRuntime().let {
        ((it.totalMemory() - it.freeMemory()) * 100 / it.maxMemory().coerceAtLeast(1)).toInt()
    }

    // Only admission changes. A pressure signal never cancels a running transfer.
    fun runtimeActiveLimit(context:android.content.Context?=null):Int {
        val heap=heapPercent()
        val baseline=activeLimit(heap)
        if(baseline==0 || downloadPlaybackBusy()) return minOf(baseline,1)
        if(context==null || heap>=50 || Runtime.getRuntime().maxMemory()<512L*1024*1024) return baseline
        return runCatching {
            val power=context.getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager
            val network=context.getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
            val memory=android.app.ActivityManager.MemoryInfo()
            (context.getSystemService(android.content.Context.ACTIVITY_SERVICE) as android.app.ActivityManager).getMemoryInfo(memory)
            when {
                memory.lowMemory || power.isPowerSaveMode -> 1
                android.os.Build.VERSION.SDK_INT>=29 && power.currentThermalStatus>=android.os.PowerManager.THERMAL_STATUS_MODERATE -> 1
                network.isActiveNetworkMetered -> baseline
                else -> 3
            }
        }.getOrDefault(baseline)
    }
    fun runtimeLanes():Int {
        val count=DownloadsPlatformDownloader.activeWorkerCount()
        return minOf(transferLanes(),when {count>=3 -> 1;count==2 -> 2;else -> 3})
    }

    // A transfer has a single writer. Cap read-ahead when foreground playback needs bandwidth.
    fun transferLanes(heap: Int = heapPercent(), playing: Boolean = downloadPlaybackBusy()): Int = when {
        playing || heap >= 70 -> 1
        heap >= 55 -> 2
        else -> 3
    }

    // User limits are ceilings; recovery cannot override this safety constraint.
    fun activeLimit(heapPercent: Int = heapPercent()): Int = when {
        heapPercent >= 85 -> 0
        heapPercent >= 70 -> 1
        else -> 2
    }
}
