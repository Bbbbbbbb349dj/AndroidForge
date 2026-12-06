package com.nuvio.app.features.player

/** Conservative startup policy, not a promise about a GPU model's speed. */
internal data class AnimePerformancePolicy(val longSide: Int, val shortSide: Int, val allowCnn: Boolean) {
    companion object {
        fun resolve(screenLong: Int, screenShort: Int, lowMemory: Boolean, powerSave: Boolean,
                    memoryClassMb: Int, performanceClass: Int): AnimePerformancePolicy {
            val low = lowMemory || powerSave || memoryClassMb < 192
            val high = !low && memoryClassMb >= 384 && performanceClass >= 33
            val cap = when { low -> 1280 to 720; high -> 2560 to 1440; else -> 1920 to 1080 }
            val scale = minOf(1.0, cap.first.toDouble() / screenLong.coerceAtLeast(1),
                cap.second.toDouble() / screenShort.coerceAtLeast(1))
            return AnimePerformancePolicy((screenLong * scale).toInt().coerceAtLeast(1),
                (screenShort * scale).toInt().coerceAtLeast(1), high)
        }
    }
}
