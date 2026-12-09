package com.nuvio.app.features.player

import android.view.View
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import java.util.WeakHashMap

private data class VideoGeometryState(var mode: PlayerResizeMode = PlayerResizeMode.Fit, var zoom: Float = 1f)
// UI-thread only. Weak keys do not retain released PlayerViews or playback sessions.
private val videoGeometryStates = WeakHashMap<PlayerView, VideoGeometryState>()

@androidx.annotation.OptIn(UnstableApi::class)
internal fun PlayerView.applyVideoManualZoom(scale: Float) {
    videoGeometryStates.getOrPut(this) { VideoGeometryState() }.zoom = scale.coerceIn(.8f, 4f)
    applyVideoGeometryTransform()
}

@androidx.annotation.OptIn(UnstableApi::class)
private fun PlayerView.applyVideoGeometryTransform() {
    val state = videoGeometryStates[this] ?: return
    val target = findViewById<View>(androidx.media3.ui.R.id.exo_content_frame) ?: return
    val size = player?.videoSize
    val nativeWidth = (size?.width ?: 0) * (size?.pixelWidthHeightRatio ?: 1f)
    val nativeHeight = (size?.height ?: 0).toFloat()
    val originalScale = if (state.mode == PlayerResizeMode.Original && nativeWidth > 0 && nativeHeight > 0 && width > 0 && height > 0) {
        1f / minOf(width / nativeWidth, height / nativeHeight)
    } else 1f
    target.scaleX = originalScale * state.zoom
    target.scaleY = originalScale * state.zoom
}

/** Updates the existing native container, never the player/source/audio/track selection. */
@androidx.annotation.OptIn(UnstableApi::class)
internal fun PlayerView.applyVideoResizeMode(mode: PlayerResizeMode, force: Boolean = false) {
    val state = videoGeometryStates.getOrPut(this) { VideoGeometryState() }
    val changed = state.mode != mode
    state.mode = mode
    val nativeMode = when (mode) {
        PlayerResizeMode.Fit, PlayerResizeMode.Original -> AspectRatioFrameLayout.RESIZE_MODE_FIT
        PlayerResizeMode.Fill -> AspectRatioFrameLayout.RESIZE_MODE_FILL
        PlayerResizeMode.Zoom -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
    }
    if (!force && !changed && resizeMode == nativeMode) { applyVideoGeometryTransform(); return }
    resizeMode = nativeMode
    clipChildren = true
    requestLayout()
    postOnAnimation {
        if (!isAttachedToWindow || width <= 0 || height <= 0) return@postOnAnimation
        findViewById<View>(androidx.media3.ui.R.id.exo_content_frame)?.forceLayout()
        videoSurfaceView?.forceLayout()
        forceLayout()
        measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        layout(left, top, right, bottom)
        applyVideoGeometryTransform()
        invalidate()
    }
}
