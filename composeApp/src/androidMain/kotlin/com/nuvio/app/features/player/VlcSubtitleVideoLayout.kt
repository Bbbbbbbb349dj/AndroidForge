package com.nuvio.app.features.player

import android.content.Context
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.SurfaceView
import android.widget.FrameLayout
import kotlin.math.roundToInt

/** Two independent native surfaces. Never give the subtitle surface Zoom's oversized video bounds. */
internal class VlcSubtitleVideoLayout(context: Context) : FrameLayout(context) {
    val video = SurfaceView(context)
    val subtitles = SurfaceView(context).apply {
        setZOrderMediaOverlay(true)
        holder.setFormat(PixelFormat.TRANSLUCENT)
    }
    init {
        clipChildren = true
        clipToPadding = true
        addView(video, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.CENTER))
        addView(subtitles, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.TOP or Gravity.LEFT))
    }
    private var lastVideoSize: Pair<Int, Int>? = null
    private var lastSubtitleBounds: List<Int> = emptyList()
    private var lastViewportSize: Pair<Int, Int>? = null
    fun arrange(videoWidth: Int, videoHeight: Int, visibleWidth: Int, visibleHeight: Int, sar: Float,
        mode: PlayerResizeMode, zoom: Float, style: SubtitleStyleState, controlsBottomPx: Int, onViewportWindow: (Int, Int) -> Unit) {
        if (width <= 0 || height <= 0) return
        val vw = visibleWidth.takeIf { it > 0 } ?: videoWidth
        val vh = visibleHeight.takeIf { it > 0 } ?: videoHeight
        val rendered = videoRenderSize(vw.toFloat() * sar, vh.toFloat(), width.toFloat(), height.toFloat(), mode, zoom)
        val safe = androidSubtitleVisibleRect(this)
        val density = resources.displayMetrics.density
        val margin = style.subtitleBottomMarginDp * density
        val bottom = minOf(safe.bottom - margin, height - controlsBottomPx.toFloat()).coerceAtLeast(safe.top + 1)
        val side = style.appearance.horizontalMarginDp * density
        safe.left = (safe.left + side).coerceAtMost(safe.right - 1)
        safe.right = (safe.right - side).coerceAtLeast(safe.left + 1)
        val textWidth = safe.width().roundToInt().coerceAtLeast(1)
        val textHeight = (bottom - safe.top).roundToInt().coerceAtLeast(1)
        val outputWidth = if (vw > 0) (rendered.width * videoWidth / vw).roundToInt().coerceAtLeast(1) else width
        val outputHeight = if (vh > 0) (rendered.height * videoHeight / vh).roundToInt().coerceAtLeast(1) else height
        // The shared native output window is the complete viewport, not the subtitle
        // clearance rectangle. Never shrink or shift video when the controls become visible.
        val viewportSize = width to height
        if (viewportSize != lastViewportSize) {
            lastViewportSize = viewportSize
            onViewportWindow(width, height)
        }
        val videoSize = outputWidth to outputHeight
        if (videoSize != lastVideoSize) {
            lastVideoSize = videoSize
            video.layoutParams = LayoutParams(outputWidth, outputHeight, Gravity.CENTER)
            RenderingDiagnostics.video("VLC", mode, width, height, videoWidth, videoHeight, sar, null, outputWidth.toFloat(), outputHeight.toFloat())
        }
        val subtitleBounds = listOf(safe.left.roundToInt(), safe.top.roundToInt(), textWidth, textHeight)
        if (subtitleBounds != lastSubtitleBounds) {
            lastSubtitleBounds = subtitleBounds
            subtitles.layoutParams = LayoutParams(textWidth, textHeight, Gravity.TOP or Gravity.LEFT).apply {
                leftMargin = safe.left.roundToInt(); topMargin = safe.top.roundToInt()
            }
            RenderingDiagnostics.subtitles("VLC", "libVLC native subpicture", textWidth.toFloat(), textHeight.toFloat(), margin)
        }
    }
}
