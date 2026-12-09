package com.nuvio.app.features.player

import android.graphics.Matrix
import android.graphics.RectF
import android.view.View

/** Native view matrices, not a calculation from a requested resize-mode enum. UI thread only. */
internal fun View.readOutputGeometry(viewport: View, evidence: String): PlayerVideoOutputGeometry? {
    if (width <= 0 || height <= 0 || viewport.width <= 0 || viewport.height <= 0) return null
    val matrix = Matrix()
    fun accumulate(view: View) {
        val parent = view.parent as? View
        if (parent != null) {
            accumulate(parent)
            matrix.preTranslate(-parent.scrollX.toFloat(), -parent.scrollY.toFloat())
        }
        matrix.preTranslate(view.left.toFloat(), view.top.toFloat())
        matrix.preConcat(view.matrix)
    }
    accumulate(this)
    val rendered = RectF(0f, 0f, width.toFloat(), height.toFloat())
    matrix.mapRect(rendered)
    return PlayerVideoOutputGeometry(viewport.width.toFloat(), viewport.height.toFloat(), rendered.width(), rendered.height(), evidence)
}
