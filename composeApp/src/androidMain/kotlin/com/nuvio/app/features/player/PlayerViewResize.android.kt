package com.nuvio.app.features.player

import android.view.View
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView

/** Apply to the native video container, not the controls or a label in Compose.
 * AndroidView does not always propagate an embedded view's requestLayout back
 * through its Compose host. Re-measure the existing view at its current bounds
 * on the next UI frame; never recreate the player, Surface or media source.
 */
@androidx.annotation.OptIn(UnstableApi::class)
internal fun PlayerView.applyVideoResizeMode(mode: PlayerResizeMode, force: Boolean = false) {
    val nativeMode = when (mode) {
        PlayerResizeMode.Fit -> AspectRatioFrameLayout.RESIZE_MODE_FIT
        PlayerResizeMode.Fill -> AspectRatioFrameLayout.RESIZE_MODE_FILL
        PlayerResizeMode.Zoom -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
    }
    if (!force && resizeMode == nativeMode) return
    resizeMode = nativeMode
    requestLayout()
    postOnAnimation {
        if (!isAttachedToWindow || width <= 0 || height <= 0) return@postOnAnimation
        findViewById<View>(androidx.media3.ui.R.id.exo_content_frame)?.forceLayout()
        videoSurfaceView?.forceLayout()
        forceLayout()
        measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        layout(left, top, right, bottom)
        invalidate()
    }
}
