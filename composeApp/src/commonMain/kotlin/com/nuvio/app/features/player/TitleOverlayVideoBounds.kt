package com.nuvio.app.features.player

import androidx.compose.ui.geometry.Rect
import kotlin.math.abs

/** Read-only geometry for centered native output. No renderer sizing is changed. */
internal fun titleOverlayVideoBounds(
    viewportWidth: Float, viewportHeight: Float,
    videoWidth: Float, videoHeight: Float,
    mode: PlayerResizeMode, zoom: Float,
    engine: AndroidPlaybackEngine?,
    native: PlayerVideoOutputGeometry?,
): Rect {
    val w = viewportWidth.takeIf { it.isFinite() && it > 0f } ?: 1f
    val h = viewportHeight.takeIf { it.isFinite() && it > 0f } ?: 1f
    // Media3 and VLC may map Original to native best-fit; use the conservative
    // aspect-fit picture when no trustworthy native readback is available.
    val fallbackMode = if (mode == PlayerResizeMode.Original && engine != null &&
        !engine.name.contains("mpv", ignoreCase = true)) PlayerResizeMode.Fit else mode
    val expected = videoRenderSize(videoWidth, videoHeight, w, h, fallbackMode, zoom)
    val measurement = native?.takeIf {
        listOf(it.viewportWidthPx, it.viewportHeightPx, it.renderedWidthPx, it.renderedHeightPx)
            .all { n -> n.isFinite() && n > 0f } &&
            abs(it.viewportWidthPx / it.viewportHeightPx / (w / h) - 1f) < .08f
    }?.let {
        VideoRenderSize(it.renderedWidthPx * w / it.viewportWidthPx,
            it.renderedHeightPx * h / it.viewportHeightPx)
    }?.takeIf {
        // Some native surfaces occupy the window but letterbox internally.
        // Reject that full-window measurement for an aspect-preserving mode.
        val fullWindowSurface = abs(it.width / w - 1f) < .02f && abs(it.height / h - 1f) < .02f
        val expectedLetterbox = expected.width > 0f && expected.height > 0f &&
            (expected.width < w * .98f || expected.height < h * .98f)
        mode == PlayerResizeMode.Fill || !fullWindowSurface || !expectedLetterbox
    }
    val size = measurement ?: expected
    val visibleWidth = if (size.width > 0f) size.width.coerceAtMost(w) else w
    val visibleHeight = if (size.height > 0f) size.height.coerceAtMost(h) else h
    return Rect((w - visibleWidth) / 2f, (h - visibleHeight) / 2f,
        (w + visibleWidth) / 2f, (h + visibleHeight) / 2f)
}
