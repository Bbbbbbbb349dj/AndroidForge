package com.nuvio.app.features.player

import android.graphics.RectF
import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.compose.ui.geometry.Rect

/** The view may occupy only a portrait video pane: subtract only insets intersecting that pane. */
internal fun androidSubtitleVisibleRect(view: View, renderedVideo: RectF? = null): RectF {
    val root = view.rootView
    val origin = IntArray(2); val rootOrigin = IntArray(2)
    view.getLocationInWindow(origin); root.getLocationInWindow(rootOrigin)
    val windowInsets = ViewCompat.getRootWindowInsets(view)?.getInsetsIgnoringVisibility(
        WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
    val safe = SubtitleSafeInsets(
        ((windowInsets?.left ?: 0) + rootOrigin[0] - origin[0]).coerceAtLeast(0).toFloat(),
        ((windowInsets?.top ?: 0) + rootOrigin[1] - origin[1]).coerceAtLeast(0).toFloat(),
        (origin[0] + view.width - (rootOrigin[0] + root.width - (windowInsets?.right ?: 0))).coerceAtLeast(0).toFloat(),
        (origin[1] + view.height - (rootOrigin[1] + root.height - (windowInsets?.bottom ?: 0))).coerceAtLeast(0).toFloat(),
    )
    val rect = subtitleVisibleRect(view.width.toFloat(), view.height.toFloat(),
        renderedVideo?.let { Rect(it.left, it.top, it.right, it.bottom) }, safe)
    return RectF(rect.left, rect.top, rect.right, rect.bottom)
}

internal fun subtitleRenderedChildBounds(child: View, parent: View): RectF {
    val rect = RectF(0f, 0f, child.width.toFloat(), child.height.toFloat())
    child.matrix.mapRect(rect)
    rect.offset(child.left.toFloat(), child.top.toFloat())
    var ancestor = child.parent
    while (ancestor is View && ancestor !== parent) {
        ancestor.matrix.mapRect(rect)
        rect.offset(ancestor.left.toFloat() - ancestor.scrollX, ancestor.top.toFloat() - ancestor.scrollY)
        ancestor = ancestor.parent
    }
    return rect
}
