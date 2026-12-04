package com.nuvio.app.features.player

/** Pure policy; changes only after sustained samples. A single seek or dropped frame is not overload. */
internal class CinemaAdaptivePolicy {
    data class Decision(val tier: Int, val waitSeconds: Int)
    private var tier = 2
    private var wait = 1
    private var lastDrops: Long? = null
    private var bad = 0
    private var good = 0
    private var stalls = 0
    private var stable = 0
    fun reset() { tier = 2; wait = 1; lastDrops = null; bad = 0; good = 0; stalls = 0; stable = 0 }
    fun sample(drops: Long?, playing: Boolean, buffering: Boolean, thermal: Boolean): Decision {
        if (thermal) { tier = 0; good = 0; bad = 0 }
        val previous = lastDrops
        lastDrops = drops
        if (playing && !buffering && drops != null && previous != null && drops >= previous) {
            if (drops - previous >= 3) { bad++; good = 0 } else { good++; bad = 0 }
            if (bad >= 2) { tier = (tier - 1).coerceAtLeast(0); bad = 0 }
            if (good >= 12 && !thermal) { tier = (tier + 1).coerceAtMost(2); good = 0 }
        } else { bad = 0; good = 0 }
        if (buffering) { stalls++; stable = 0; if (stalls >= 2) { wait = (wait + 1).coerceAtMost(5); stalls = 0 } }
        else if (playing) { stalls = 0; stable++; if (stable >= 20) { wait = (wait - 1).coerceAtLeast(1); stable = 0 } }
        return Decision(tier, wait)
    }
    companion object {
        fun rendererOptions(tier: Int): Map<String, String> = when (tier) {
            2 -> mapOf("scale" to "spline36", "cscale" to "bilinear", "deband" to "yes", "deband-iterations" to "1", "sigmoid-upscaling" to "yes")
            1 -> mapOf("scale" to "bicubic", "cscale" to "bilinear", "deband" to "no", "sigmoid-upscaling" to "no")
            else -> mapOf("scale" to "bilinear", "cscale" to "bilinear", "deband" to "no", "sigmoid-upscaling" to "no")
        }
    }
}
