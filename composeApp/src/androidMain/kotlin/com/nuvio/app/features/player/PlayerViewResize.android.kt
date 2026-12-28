package com.nuvio.app.features.player

import android.view.View
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import java.util.WeakHashMap

private data class NativeResizeState(
    var mode: PlayerResizeMode = PlayerResizeMode.Fit,
    var manualZoom: Float = 1f,
    var observing: Boolean = false,
)
private val states = WeakHashMap<PlayerView, NativeResizeState>()

/** Standard modes use Media3's native aspect-ratio frame. No per-frame layout,
 * forced measure/layout, subtitle margins or manually sized output surfaces. */
@androidx.annotation.OptIn(UnstableApi::class)
internal fun PlayerView.applyVideoResizeMode(mode: PlayerResizeMode, force: Boolean = false) {
    val state = states.getOrPut(this) { NativeResizeState() }
    state.mode = mode
    val nativeMode = when (mode) {
        PlayerResizeMode.Fit, PlayerResizeMode.Original -> AspectRatioFrameLayout.RESIZE_MODE_FIT
        PlayerResizeMode.Fill -> AspectRatioFrameLayout.RESIZE_MODE_FILL
        PlayerResizeMode.Zoom -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
    }
    if (resizeMode != nativeMode) resizeMode = nativeMode
    val frame = findViewById<View>(androidx.media3.ui.R.id.exo_content_frame) ?: return
    if (!state.observing) {
        state.observing = true
        // Only respond to real layout changes, not to compositor pre-draw.
        frame.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> applyExplicitZoom() }
    }
    applyExplicitZoom()
}

@androidx.annotation.OptIn(UnstableApi::class)
internal fun PlayerView.applyVideoManualZoom(scale: Float) {
    states.getOrPut(this) { NativeResizeState() }.manualZoom =
        scale.takeIf { it.isFinite() }?.coerceIn(.8f, 4f) ?: 1f
    applyExplicitZoom()
}

@androidx.annotation.OptIn(UnstableApi::class)
private fun PlayerView.applyExplicitZoom() {
    val state = states[this] ?: return
    val frame = findViewById<View>(androidx.media3.ui.R.id.exo_content_frame) ?: return
    if (frame.width <= 0 || frame.height <= 0) return
    val originalScale = if (state.mode == PlayerResizeMode.Original) {
        val size = player?.videoSize
        val display = effectiveVideoSize((size?.width ?: 0).toFloat(), (size?.height ?: 0).toFloat(),
            size?.pixelWidthHeightRatio ?: 1f, size?.unappliedRotationDegrees ?: 0)
        if (display.width > 0f) minOf(1f, display.width / frame.width) else 1f
    } else 1f
    val zoom = originalScale * state.manualZoom
    if (frame.scaleX != zoom) frame.scaleX = zoom
    if (frame.scaleY != zoom) frame.scaleY = zoom
}
