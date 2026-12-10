package com.nuvio.app.features.player

/** Decoded pixel geometry. Encoded letterbox pixels cannot be inferred from dimensions:
 * manual zoom deliberately composes with every mode to crop those without a decoder restart.
 */
internal data class VideoRenderSize(val width: Float, val height: Float)
internal fun videoRenderSize(
    videoWidth: Float, videoHeight: Float, viewportWidth: Float, viewportHeight: Float,
    mode: PlayerResizeMode, manualZoom: Float = 1f,
): VideoRenderSize {
    val values = listOf(videoWidth, videoHeight, viewportWidth, viewportHeight)
    if (values.any { !it.isFinite() || it <= 0f }) return VideoRenderSize(0f, 0f)
    val zoom = if (manualZoom.isFinite()) manualZoom.coerceIn(.8f, 4f) else 1f
    if (mode == PlayerResizeMode.Fill) return VideoRenderSize(viewportWidth * zoom, viewportHeight * zoom)
    val x = viewportWidth / videoWidth
    val y = viewportHeight / videoHeight
    val scale = when (mode) {
        PlayerResizeMode.Fit -> minOf(x, y)
        PlayerResizeMode.Zoom -> maxOf(x, y)
        PlayerResizeMode.Original -> 1f
        PlayerResizeMode.Fill -> error("Handled above")
    } * zoom
    return VideoRenderSize(videoWidth * scale, videoHeight * scale)
}

/** Source raster -> intended display pixels. Quarter-turn rotation swaps the SAR-corrected axes. */
internal fun effectiveVideoSize(width: Float, height: Float, pixelAspect: Float = 1f, rotation: Int = 0): VideoRenderSize {
    val sar = pixelAspect.takeIf { it.isFinite() && it > 0f } ?: 1f
    val w = width * sar
    return if (((rotation % 360) + 360) % 180 == 90) VideoRenderSize(height, w) else VideoRenderSize(w, height)
}
