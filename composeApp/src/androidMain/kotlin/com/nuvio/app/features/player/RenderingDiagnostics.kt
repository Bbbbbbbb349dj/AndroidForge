package com.nuvio.app.features.player

import com.nuvio.app.core.logging.InAppLogger

/** Changed-geometry events only. Unknown decoder metadata is null, never guessed or inferred from UI labels. */
internal object RenderingDiagnostics {
    fun video(engine: String, mode: PlayerResizeMode, viewportWidth: Int, viewportHeight: Int,
        encodedWidth: Int?, encodedHeight: Int?, pixelAspect: Float?, rotation: Int?, outputWidth: Float, outputHeight: Float) {
        val display = if (encodedWidth != null && encodedHeight != null && pixelAspect != null && rotation != null)
            effectiveVideoSize(encodedWidth.toFloat(), encodedHeight.toFloat(), pixelAspect, rotation) else null
        InAppLogger.info("RenderGeometry", "engine=$engine mode=$mode encoded=${encodedWidth}x${encodedHeight} sar=$pixelAspect rotation=$rotation " +
            "displayAspect=${display?.let { if (it.height > 0) it.width / it.height else null }} viewport=${viewportWidth}x$viewportHeight " +
            "surface=${outputWidth}x$outputHeight output=${outputWidth}x$outputHeight offset=${(viewportWidth-outputWidth)/2},${(viewportHeight-outputHeight)/2} " +
            "scale=${display?.let { outputWidth/it.width }},${display?.let { outputHeight/it.height }}")
    }
    fun subtitles(engine: String, renderer: String, width: Float, height: Float, bottomMargin: Float, blockHeight: Float? = null) {
        InAppLogger.info("RenderGeometry", "engine=$engine subtitleRenderer=$renderer safe=${width}x$height bottomMargin=$bottomMargin measuredBlockHeight=$blockHeight")
    }
}

private val lastSubtitleMeasurements = java.util.concurrent.ConcurrentHashMap<String, List<Int>>()
internal actual fun reportSubtitleMeasurement(engine: String, safeWidth: Float, safeHeight: Float, blockHeight: Float, margin: Float) {
    val state = listOf(safeWidth.toInt(), safeHeight.toInt(), blockHeight.toInt(), margin.toInt())
    if (lastSubtitleMeasurements.put(engine, state) != state) {
        RenderingDiagnostics.subtitles(engine, "Compose measured text", safeWidth, safeHeight, margin, blockHeight)
    }
}
