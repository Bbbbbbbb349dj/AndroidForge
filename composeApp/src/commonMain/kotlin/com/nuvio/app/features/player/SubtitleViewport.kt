package com.nuvio.app.features.player

import androidx.compose.ui.geometry.Rect

/** Insets in local viewport coordinates; already consumed/outside insets must not be added twice. */
internal data class SubtitleSafeInsets(val left: Float = 0f, val top: Float = 0f, val right: Float = 0f, val bottom: Float = 0f)

/** Intersect the real rendered video with the visible player and safe window, never its crop size. */
internal fun subtitleVisibleRect(width: Float, height: Float, rendered: Rect?, safe: SubtitleSafeInsets): Rect {
    val w = width.coerceAtLeast(1f); val h = height.coerceAtLeast(1f)
    val video = rendered?.takeIf { it.width > 0f && it.height > 0f } ?: Rect(0f, 0f, w, h)
    val left = maxOf(0f, safe.left, video.left).coerceAtMost(w - 1f)
    val top = maxOf(0f, safe.top, video.top).coerceAtMost(h - 1f)
    val right = minOf(w - safe.right, video.right, w).coerceAtLeast(left + 1f).coerceAtMost(w)
    val bottom = minOf(h - safe.bottom, video.bottom, h).coerceAtLeast(top + 1f).coerceAtMost(h)
    return Rect(left, top, right, bottom)
}

/** Bottom anchoring subtracts the ENTIRE measured multiline block, including stroke/shadow bleed. */
internal fun subtitleBlockTop(top: Float, bottom: Float, blockHeight: Float, position: Float): Float {
    val travel = (bottom - top - blockHeight).coerceAtLeast(0f)
    return top + travel * position.coerceIn(0f, 1f)
}

/** Runtime readback from text measurement, not inferred from caption length. */
internal expect fun reportSubtitleMeasurement(engine: String, safeWidth: Float, safeHeight: Float, blockHeight: Float, margin: Float)
