package com.nuvio.app.features.player

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.RectF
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
    private var lastSignature: List<Int> = emptyList()
    fun arrange(videoWidth: Int, videoHeight: Int, visibleWidth: Int, visibleHeight: Int, sar: Float,
        mode: PlayerResizeMode, zoom: Float, style: SubtitleStyleState, controlsBottomPx: Int, onSubtitleWindow: (Int, Int) -> Unit) {
        if (width <= 0 || height <= 0) return
        val vw = visibleWidth.takeIf { it > 0 } ?: videoWidth
        val vh = visibleHeight.takeIf { it > 0 } ?: videoHeight
        val rendered = videoRenderSize(vw.toFloat() * sar, vh.toFloat(), width.toFloat(), height.toFloat(), mode, zoom)
        val bounds = if (rendered.width > 0 && rendered.height > 0) RectF((width - rendered.width) / 2, (height - rendered.height) / 2,
            (width + rendered.width) / 2, (height + rendered.height) / 2) else RectF(0f, 0f, width.toFloat(), height.toFloat())
        val safe = androidSubtitleVisibleRect(this)
        val density = resources.displayMetrics.density
        val margin = style.appearance.bottomMarginDp * density + safe.height() * (.0533f + style.bottomOffset / 1000f)
        val bottom = minOf(safe.bottom - margin, height - controlsBottomPx.toFloat()).coerceAtLeast(safe.top + 1)
        val side = style.appearance.horizontalMarginDp * density
        safe.left = (safe.left + side).coerceAtMost(safe.right - 1)
        safe.right = (safe.right - side).coerceAtLeast(safe.left + 1)
        val textWidth = safe.width().roundToInt().coerceAtLeast(1)
        val textHeight = (bottom - safe.top).roundToInt().coerceAtLeast(1)
        val outputWidth = if (vw > 0) (rendered.width * videoWidth / vw).roundToInt().coerceAtLeast(1) else width
        val outputHeight = if (vh > 0) (rendered.height * videoHeight / vh).roundToInt().coerceAtLeast(1) else height
        val signature = listOf(outputWidth, outputHeight, safe.left.roundToInt(), safe.top.roundToInt(), textWidth, textHeight)
        if (signature == lastSignature) return
        lastSignature = signature
        video.layoutParams = LayoutParams(outputWidth, outputHeight, Gravity.CENTER)
        subtitles.layoutParams = LayoutParams(textWidth, textHeight, Gravity.TOP or Gravity.LEFT).apply {
            leftMargin = safe.left.roundToInt(); topMargin = safe.top.roundToInt()
        }
        // VLC renders its subpicture in window coordinates. The video surface is independently
        // sized from decoded pixels; changing subtitle bounds cannot resize the video surface.
        RenderingDiagnostics.video("VLC", mode, width, height, videoWidth, videoHeight, sar, null, outputWidth.toFloat(), outputHeight.toFloat())
        RenderingDiagnostics.subtitles("VLC", "libVLC native subpicture", textWidth.toFloat(), textHeight.toFloat(), margin)
        onSubtitleWindow(textWidth, textHeight)
    }
}
