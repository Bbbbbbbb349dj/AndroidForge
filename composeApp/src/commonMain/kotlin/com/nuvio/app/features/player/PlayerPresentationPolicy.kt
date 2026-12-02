package com.nuvio.app.features.player

/** Never substitutes a requested variant or recommendation for decoded dimensions. */
internal fun actualPlayingQualityLabel(width: Int?, height: Int?, adaptive: Boolean, selectable: Boolean): String {
    val actual = playerQualityNameForResolution(width, height, forButton = true) ?: return "Quality"
    return if (adaptive && selectable) "Auto · $actual" else actual
}
