package com.nuvio.app.features.library

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.nuvio.app.features.profiles.ProfileRepository
import kotlin.math.*

@Composable
internal fun browseOption(name: String, initial: String): MutableState<String> {
    val key = "${ProfileRepository.activeProfileId}.$name"
    val value = remember(key) { mutableStateOf(LibraryStorage.option(key) ?: initial) }
    LaunchedEffect(key, value.value) { LibraryStorage.putOption(key, value.value) }
    return value
}

@Composable
internal fun BrowseCanvas(
    name: String, count: Int, landscape: Boolean = false,
    more: (() -> Unit)? = null, cell: @Composable (Int) -> Unit,
) = key(name) {
    var axis by browseOption("$name.axis", "Columns")
    var density by browseOption("$name.count", "6")
    var scale by browseOption("$name.scale", "1.0")
    var left by browseOption("$name.left", "0")
    var top by browseOption("$name.top", "0")
    val n = density.toIntOrNull()?.coerceIn(1, 20) ?: 6
    val cols = if (axis == "Columns") n else max(1, (count + n - 1) / n)
    val rows = (count + cols - 1) / cols
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TextButton(onClick = {
                axis = if (axis == "Columns") "Rows" else "Columns"
                left = "0"; top = "0"
            }) { Text("$axis ↔") }
            listOf(2,3,4,5,6,8,10,12,15,20).forEach { size ->
                FilterChip(n == size, { density = size.toString(); left = "0"; top = "0" }, { Text("$size") })
            }
            TextButton(onClick = { scale = "1"; left = "0"; top = "0" }) { Text("Reset zoom") }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
            val w = constraints.maxWidth.toFloat()
            val h = constraints.maxHeight.toFloat()
            val base = with(androidx.compose.ui.platform.LocalDensity.current) { (if (landscape) 174.dp else 122.dp).toPx() }
            val zoom = scale.toFloatOrNull()?.coerceIn(.55f, 2.2f) ?: 1f
            val dx = base * zoom
            val dy = dx * (if (landscape) .5625f else 1.5f) + base * .39f
            val x = (left.toFloatOrNull() ?: 0f).coerceIn(0f, max(0f, cols * dx - w))
            val y = (top.toFloatOrNull() ?: 0f).coerceIn(0f, max(0f, rows * dy - h))
            val endRow = min(rows, ceil((y+h)/dy).toInt())
            val endCol = min(cols, ceil((x+w)/dx).toInt())
            if (more != null && count > 0 && endRow >= rows - 1 && endCol >= cols - 1) {
                LaunchedEffect(count, cols) { more() }
            }
            val local = androidx.compose.ui.platform.LocalDensity.current
            Box(Modifier.fillMaxSize().pointerInput(w,h,cols,rows,base) {
                detectTransformGestures { center, pan, factor, _ ->
                    val old = scale.toFloat()
                    val next = (old * factor).coerceIn(.55f, 2.2f)
                    val stride = base * (if (landscape) .5625f else 1.5f)
                    val oldHeight = stride * old + base * .39f
                    val height = stride * next + base * .39f
                    fun move(raw: Float, focus: Float, delta: Float, before: Float, after: Float, cells: Int, view: Float): String {
                        val pos = raw.coerceIn(0f, max(0f, before * cells - view))
                        return ((pos + focus) * after / before - focus - delta)
                            .coerceIn(0f, max(0f, after * cells - view)).toString()
                    }
                    left = move(left.toFloat(), center.x, pan.x, old*base, next*base, cols, w)
                    top = move(top.toFloat(), center.y, pan.y, oldHeight, height, rows, h)
                    scale = next.toString()
                }
            }) {
                for (r in (y/dy).toInt() until endRow) {
                    for (c in (x/dx).toInt() until endCol) {
                        val i = r * cols + c
                        if (i < count) key(i) {
                            Box(Modifier.offset { androidx.compose.ui.unit.IntOffset((c*dx-x).roundToInt(), (r*dy-y).roundToInt()) }
                                .requiredSize(with(local){dx.toDp()},with(local){dy.toDp()})
                                .padding(4.dp).clipToBounds()) { cell(i) }
                        }
                    }
                }
            }
        }
    }
}
