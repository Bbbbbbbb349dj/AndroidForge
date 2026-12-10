package com.nuvio.app.features.player

import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import java.util.WeakHashMap
import kotlin.math.roundToInt

private data class VideoGeometryState(var mode: PlayerResizeMode = PlayerResizeMode.Fit, var zoom: Float = 1f, var installed: Boolean = false)
private val videoGeometryStates = WeakHashMap<PlayerView, VideoGeometryState>()

@androidx.annotation.OptIn(UnstableApi::class)
internal fun PlayerView.applyVideoManualZoom(scale: Float) {
    videoGeometryStates.getOrPut(this) { VideoGeometryState() }.zoom = scale.takeIf { it.isFinite() }?.coerceIn(.8f, 4f) ?: 1f
    applyVideoGeometryLayout()
}

/** One geometry owner. PlayerView still handles decoder/TextureView rotation; its aspect-ratio
 * frame is in FILL mode so it cannot fit an already calculated rectangle for a second time. */
@androidx.annotation.OptIn(UnstableApi::class)
private fun PlayerView.applyVideoGeometryLayout() {
    val state = videoGeometryStates[this] ?: return
    if (width <= 0 || height <= 0) return
    val frame = findViewById<View>(androidx.media3.ui.R.id.exo_content_frame) ?: return
    // Raja Ji's player delegates normal aspect handling to Media3. Do not
    // manually resize the native video frame for standard fit/fill/zoom.
    if (state.mode != PlayerResizeMode.Original && state.zoom == 1f) {
        val nativeMode = when (state.mode) {
            PlayerResizeMode.Fit -> AspectRatioFrameLayout.RESIZE_MODE_FIT
            PlayerResizeMode.Fill -> AspectRatioFrameLayout.RESIZE_MODE_FILL
            PlayerResizeMode.Zoom -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            PlayerResizeMode.Original -> AspectRatioFrameLayout.RESIZE_MODE_FIT
        }
        val params = frame.layoutParams as? FrameLayout.LayoutParams ?: return
        if (params.width != FrameLayout.LayoutParams.MATCH_PARENT ||
            params.height != FrameLayout.LayoutParams.MATCH_PARENT || params.gravity != Gravity.CENTER) {
            params.width = FrameLayout.LayoutParams.MATCH_PARENT
            params.height = FrameLayout.LayoutParams.MATCH_PARENT
            params.gravity = Gravity.CENTER
            frame.layoutParams = params
        }
        if (resizeMode != nativeMode) resizeMode = nativeMode
        return
    }
    // Retain the added original-pixel and pinch zoom modes as explicit opt-ins.
    if (resizeMode != AspectRatioFrameLayout.RESIZE_MODE_FILL) resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FILL
    val size = player?.videoSize
    val display = effectiveVideoSize((size?.width ?: 0).toFloat(), (size?.height ?: 0).toFloat(),
        size?.pixelWidthHeightRatio ?: 1f, size?.unappliedRotationDegrees ?: 0)
    val output = videoRenderSize(display.width, display.height, width.toFloat(), height.toFloat(), state.mode, state.zoom)
    val w = if (output.width > 0) output.width.roundToInt().coerceAtLeast(1) else width
    val h = if (output.height > 0) output.height.roundToInt().coerceAtLeast(1) else height
    frame.scaleX = 1f; frame.scaleY = 1f; frame.translationX = 0f; frame.translationY = 0f
    val params = frame.layoutParams as? FrameLayout.LayoutParams ?: return
    if (params.width != w || params.height != h || params.gravity != Gravity.CENTER) {
        params.width = w; params.height = h; params.gravity = Gravity.CENTER
        frame.layoutParams = params
        RenderingDiagnostics.video("Media3", state.mode, width, height, size?.width, size?.height,
            size?.pixelWidthHeightRatio, size?.unappliedRotationDegrees, w.toFloat(), h.toFloat())
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
internal fun PlayerView.applyVideoResizeMode(mode: PlayerResizeMode, force: Boolean = false) {
    val state = videoGeometryStates.getOrPut(this) { VideoGeometryState() }
    state.mode = mode
    if (!state.installed) {
        state.installed = true
        // WeakHashMap values hold no View. Listener lives only with its owning view.
        viewTreeObserver.addOnPreDrawListener { applyVideoGeometryLayout(); true }
    }
    clipChildren = true
    applyVideoGeometryLayout()
}
