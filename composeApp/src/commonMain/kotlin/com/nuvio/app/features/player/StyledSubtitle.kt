package com.nuvio.app.features.player

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.*
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.roundToInt
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.sqrt

// Transient control avoidance, not a persisted change to the user's subtitle position.
internal val LocalPlayerSubtitleTextLayoutSupported = staticCompositionLocalOf { true }
internal val LocalApplyPlaybackSubtitleStyle = staticCompositionLocalOf<(SubtitleStyleState) -> Unit> { {} }
internal val LocalPlayerSubtitleEngine = staticCompositionLocalOf { "Compose" }
internal val LocalLiveExternalSubtitleStyling = staticCompositionLocalOf { false }
internal val LocalPlayerSubtitleVerticalPositionSupported = staticCompositionLocalOf { true }
internal val LocalPlayerSubtitleBottomClearance = staticCompositionLocalOf { 0.dp }
internal val LocalPlayerSubtitleClearanceReporter = staticCompositionLocalOf<(Float) -> Unit> { {} }

private const val TOP_SUBTITLE_INSET_FRACTION = 0.08f
private const val SIDE_SUBTITLE_INSET_FRACTION = 0.05f

@Composable
internal fun StyledSubtitleOverlay(
    cues: StyledSubtitleCues,
    style: SubtitleStyleState,
    modifier: Modifier = Modifier,
    videoAspectRatio: Float = 0f,
    videoResizeMode: PlayerResizeMode = PlayerResizeMode.Fit,
    videoPixelWidth: Int = 0,
    videoPixelHeight: Int = 0,
    videoZoom: Float = 1f,
) {
    val fontFamily = rememberSubtitleFontFamily(style.appearance.fontId)
    if (cues.isEmpty) return
    val layoutCues = remember(cues, style.appearance) { cues.withLayoutOverrides(style.appearance) }
    val density = LocalDensity.current
    val subtitleEngine = LocalPlayerSubtitleEngine.current
    val controlsClearance = LocalPlayerSubtitleBottomClearance.current
    val window = LocalWindowInfo.current.containerSize
    val safe = WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout)
    var origin by remember { mutableStateOf(Offset.Zero) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    val insets = SubtitleSafeInsets(
        (safe.getLeft(density, LayoutDirection.Ltr) - origin.x).coerceAtLeast(0f),
        (safe.getTop(density) - origin.y).coerceAtLeast(0f),
        (origin.x + viewport.width - (window.width - safe.getRight(density, LayoutDirection.Ltr))).coerceAtLeast(0f),
        (origin.y + viewport.height - (window.height - safe.getBottom(density))).coerceAtLeast(0f),
    )
    BoxWithConstraints(modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInWindow(); viewport = it.size }) {
        val width = constraints.maxWidth.toFloat()
        val height = constraints.maxHeight.toFloat()
        val bounds = subtitleVideoBoundsPx(width,height,videoAspectRatio,videoResizeMode)
        val w = bounds.width * videoZoom.coerceAtLeast(.1f)
        val h = bounds.height * videoZoom.coerceAtLeast(.1f)
        val rendered = Rect((width-w)/2,(height-h)/2,(width+w)/2,(height+h)/2)
        val visible = subtitleVisibleRect(width, height, rendered, insets)
        val margin = with(density) { style.subtitleBottomMarginDp.coerceIn(0, 96).dp.toPx() }
        val preferred = if (style.appearance.bottomMarginDp < 0 && style.bottomOffset == 15) visible.height * .06f else margin
        val controlBottom = with(density) { controlsClearance.toPx() }
        val bottom = minOf(visible.bottom - preferred, height - controlBottom).coerceAtLeast(visible.top + 1)
        val side = if (style.appearance.horizontalMarginDp == 16) visible.width * .055f else with(density) { style.appearance.horizontalMarginDp.coerceIn(0, 96).dp.toPx() }.coerceAtMost(visible.width * .2f)
        Layout(modifier = Modifier.fillMaxSize(), content = {
            layoutCues.blocks.forEach { block ->
                var measuredHeight by remember(block.text, style) { mutableStateOf(0) }
                val safeHeight = with(density) { (bottom - visible.top).coerceAtLeast(1f).toDp() }
                Column(Modifier.heightIn(max = safeHeight).verticalScroll(rememberScrollState())) {
                    if (measuredHeight > bottom - visible.top) {
                        Text("Subtitle exceeds safe area · scroll to read", color = Color.White,
                            style = MaterialTheme.typography.labelSmall)
                    }
                    StyledSubtitleText(block.text, style, modifier = Modifier.onSizeChanged {
                        measuredHeight = it.height
                        reportSubtitleMeasurement(subtitleEngine, visible.width, bottom - visible.top, it.height.toFloat(), preferred)
                    },
                        scale = 1f, videoWidthPx = visible.width, videoHeightPx = visible.height,
                        fontFamily = fontFamily, horizontal = block.horizontal)
                }
            }
        }) { measurables, parent ->
            val textWidth = (visible.width - side * 2).roundToInt().coerceAtLeast(1)
            // No maxHeight from the viewport: measure all lines before choosing their top edge.
            val children = measurables.map { it.measure(Constraints(minWidth = textWidth, maxWidth = textWidth)) }
            layout(parent.maxWidth, parent.maxHeight) {
                children.forEachIndexed { index, child ->
                    val block = layoutCues.blocks[index]
                    val position = if (style.appearance.verticalPosition >= 0) style.appearance.verticalPosition / 100f else when (block.vertical) {
                        SubtitleVerticalPosition.TOP -> 0f
                        SubtitleVerticalPosition.MIDDLE -> .5f
                        SubtitleVerticalPosition.BOTTOM -> 1f
                    }
                    val y = subtitleBlockTop(visible.top, bottom, child.height.toFloat(), position)
                    child.place((visible.left + side).roundToInt(), y.roundToInt())
                }
            }
        }
    }
}

private fun StyledSubtitleBlock.alignment(): Alignment = when (vertical) {
    SubtitleVerticalPosition.TOP -> when (horizontal) {
        SubtitleHorizontalPosition.START -> Alignment.TopStart
        SubtitleHorizontalPosition.CENTER -> Alignment.TopCenter
        SubtitleHorizontalPosition.END -> Alignment.TopEnd
    }
    SubtitleVerticalPosition.MIDDLE -> when (horizontal) {
        SubtitleHorizontalPosition.START -> Alignment.CenterStart
        SubtitleHorizontalPosition.CENTER -> Alignment.Center
        SubtitleHorizontalPosition.END -> Alignment.CenterEnd
    }
    SubtitleVerticalPosition.BOTTOM -> when (horizontal) {
        SubtitleHorizontalPosition.START -> Alignment.BottomStart
        SubtitleHorizontalPosition.CENTER -> Alignment.BottomCenter
        SubtitleHorizontalPosition.END -> Alignment.BottomEnd
    }
}

@Composable
internal fun StyledSubtitleText(
    text: String,
    style: SubtitleStyleState,
    modifier: Modifier = Modifier,
    scale: Float = 1f,
    videoWidthPx: Float = SUBTITLE_BLUR_REFERENCE_WIDTH_PX,
    videoHeightPx: Float = SUBTITLE_BLUR_REFERENCE_HEIGHT_PX,
    fontFamily: FontFamily = rememberSubtitleFontFamily(style.appearance.fontId),
) {
    StyledSubtitleText(
        text = AnnotatedString(text),
        style = style,
        modifier = modifier,
        scale = scale,
        videoWidthPx = videoWidthPx,
        videoHeightPx = videoHeightPx,
        fontFamily = fontFamily,
    )
}

@Composable
internal fun StyledSubtitleText(
    text: AnnotatedString,
    style: SubtitleStyleState,
    modifier: Modifier = Modifier,
    scale: Float = 1f,
    videoWidthPx: Float = SUBTITLE_BLUR_REFERENCE_WIDTH_PX,
    videoHeightPx: Float = SUBTITLE_BLUR_REFERENCE_HEIGHT_PX,
    fontFamily: FontFamily = rememberSubtitleFontFamily(style.appearance.fontId),
    horizontal: SubtitleHorizontalPosition = SubtitleHorizontalPosition.CENTER,
) {
    val displayText = remember(text, style.appearance.uppercase, style.appearance.removeSubtitleAds) {
        subtitleDisplayText(text, style.appearance.uppercase, style.appearance.removeSubtitleAds)
    }
    if (displayText.isEmpty()) return
    val measurer = rememberTextMeasurer(cacheSize = 4)
    val density = LocalDensity.current
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val paddingX = with(density) { (8.dp * scale).toPx() }
        val paddingY = with(density) { (4.dp * scale).toPx() }
        val availableWidth = constraints.maxWidth.toFloat()

        val outline = with(density) { (style.outlineWidth.dp * scale).toPx() } / 2f
        val outlineEnabled = style.outlineEnabled && outline > 0f
        val outlineBlur = style.appearance.outlineBlur.coerceIn(
            SUBTITLE_OUTLINE_BLUR_MIN,
            SUBTITLE_OUTLINE_BLUR_MAX,
        )
        val outlineBlurSigmaXPx = subtitleOutlineBlurSigmaXPx(outlineBlur, videoWidthPx)
        val outlineBlurSigmaYPx = subtitleOutlineBlurSigmaYPx(outlineBlur, videoHeightPx)
        val outlineBlurSigmaXDp = with(density) { outlineBlurSigmaXPx.toDp() }
        val outlineBlurSigmaYDp = with(density) { outlineBlurSigmaYPx.toDp() }
        val legacyBlurRadiusPx = sqrt(outlineBlurSigmaXPx * outlineBlurSigmaYPx)
        val useNativeBlur = supportsNativeSubtitleBlur()
        val blurBleedPx = if (outlineEnabled && outlineBlur > 0) {
            maxOf(outlineBlurSigmaXPx, outlineBlurSigmaYPx) * SUBTITLE_BLUR_OUTSET_SIGMAS
        } else {
            0f
        }
        val shadowBleedPx = if (style.appearance.shadowEnabled) with(density) { (style.appearance.shadowSize.dp * scale).toPx() } * 3f else 0f
        val reliefPx = if (style.appearance.relief != "none") with(density) { 2.dp.toPx() } else 0f
        val edgePaddingPx = maxOf(if (outlineEnabled) outline + blurBleedPx else 0f, shadowBleedPx, reliefPx)
        val edgePadding = with(density) { edgePaddingPx.toDp() }

        val textStyle = TextStyle(
            fontFamily = fontFamily,
            fontSize = (style.fontSizeSp * scale).sp,
            fontWeight = if (style.bold) FontWeight.Bold else FontWeight.Normal,
            fontStyle = if (style.appearance.italic) FontStyle.Italic else FontStyle.Normal,
            lineHeight = if (style.appearance.lineSpacingDp > 0) with(density) {
                ((style.fontSizeSp * scale).sp.toPx() * 1.2f + style.appearance.lineSpacingDp.dp.toPx()).toSp()
            } else androidx.compose.ui.unit.TextUnit.Unspecified,
            textAlign = when (horizontal) {
                SubtitleHorizontalPosition.START -> TextAlign.Left
                SubtitleHorizontalPosition.CENTER -> TextAlign.Center
                SubtitleHorizontalPosition.END -> TextAlign.Right
            },
            textDirection = TextDirection.ContentOrLtr,
        )
        val availableTextWidth = (availableWidth - paddingX * 2 - edgePaddingPx * 2).coerceAtLeast(1f).toInt()
        val textConstraints = Constraints(maxWidth = availableTextWidth)
        val textAlpha = style.textColor.alpha
        val layout = measurer.measure(
            text = displayText.mapColors { subtitleFileColor(it, textAlpha) },
            style = textStyle,
            constraints = textConstraints,
        )
        val plainLayout = if (displayText.spanStyles.any { it.item.color.isSpecified }) {
            measurer.measure(text = displayText.mapColors { Color.Unspecified }, style = textStyle, constraints = textConstraints)
        } else {
            layout
        }
        val lineLeft = (0 until layout.lineCount).minOfOrNull { layout.getLineLeft(it) } ?: 0f
        val lineRight = (0 until layout.lineCount).maxOfOrNull { layout.getLineRight(it) } ?: 0f
        val (contentWidth, textInset) = when (horizontal) {
            SubtitleHorizontalPosition.CENTER -> (layout.size.width + paddingX * 2) to paddingX
            else -> (lineRight - lineLeft + paddingX * 2) to (paddingX - lineLeft)
        }
        val contentHeight = with(density) { (layout.size.height + paddingY * 2).toDp() }
        val boxWidthPx = contentWidth + edgePaddingPx * 2
        val boxWidth = with(density) { boxWidthPx.toDp() }
        val leftPx = when (horizontal) {
            SubtitleHorizontalPosition.START -> 0f
            SubtitleHorizontalPosition.CENTER -> (availableWidth - boxWidthPx) / 2f
            SubtitleHorizontalPosition.END -> availableWidth - boxWidthPx
        }
        val left = with(density) { leftPx.toDp() }
        val origin = Offset(edgePaddingPx + textInset, paddingY + edgePaddingPx)
        val radius = with(density) { (style.appearance.backgroundRadius.dp * scale).toPx() }
        val shadowSize = with(density) { (style.appearance.shadowSize.dp * scale).toPx() }
        val shadowOffset = with(density) { (style.appearance.shadowOffsetDp.dp * scale).toPx() }
        val shadowColor = remember(style.appearance.shadowColorHex) { subtitleColorFromStorage(style.appearance.shadowColorHex) ?: Color.Black }
        val shadowOpacity = style.appearance.shadowOpacity.coerceIn(0, 100) / 100f

        Box(
            Modifier.requiredWidth(boxWidth)
                .requiredHeight(contentHeight + edgePadding * 2)
                .offset(x = left)
                .semantics { this.text = displayText },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val window = subtitleColorFromStorage(style.appearance.windowColorHex) ?: Color.Transparent
                if (window.alpha > 0f) drawRoundRect(color = window, cornerRadius = CornerRadius(radius))
                if (style.appearance.backgroundPerLine) {
                    val lastLine = layout.lineCount - 1
                    for (line in 0..lastLine) {
                        val start = layout.getLineLeft(line)
                        val end = layout.getLineRight(line)
                        if (end <= start) continue
                        val top = origin.y + layout.getLineTop(line) - if (line == 0) paddingY else 0f
                        val bottom = origin.y + layout.getLineBottom(line) + if (line == lastLine) paddingY else 0f
                        drawRoundRect(
                            color = style.backgroundColor,
                            topLeft = Offset(origin.x + start - paddingX, top),
                            size = androidx.compose.ui.geometry.Size(end - start + paddingX * 2, bottom - top),
                            cornerRadius = CornerRadius(radius),
                        )
                    }
                } else {
                    drawRoundRect(
                        color = style.backgroundColor,
                        topLeft = Offset(edgePaddingPx, edgePaddingPx),
                        size = androidx.compose.ui.geometry.Size(
                            contentWidth,
                            (size.height - edgePaddingPx * 2).coerceAtLeast(0f),
                        ),
                        cornerRadius = CornerRadius(radius),
                    )
                }
            }

            if (style.appearance.shadowEnabled && shadowOpacity > 0f) {
                Canvas(Modifier.fillMaxSize()) {
                    drawText(
                        plainLayout,
                        color = Color.Transparent,
                        topLeft = origin,
                        drawStyle = Fill,
                        shadow = Shadow(
                            color = shadowColor.copy(alpha = shadowOpacity),
                            offset = Offset(0f, shadowOffset),
                            blurRadius = (shadowSize * 1.25f).coerceAtLeast(1f),
                        ),
                    )
                }
            }

            if (style.appearance.relief != "none") {
                val raised = style.appearance.relief == "raised"
                Canvas(Modifier.fillMaxSize()) {
                    val light = Color.White.copy(alpha = style.textColor.alpha * .85f)
                    val dark = style.outlineColor.copy(alpha = style.outlineColor.alpha * style.textColor.alpha)
                    drawText(plainLayout, color = if (raised) light else dark,
                        topLeft = origin - Offset(reliefPx, reliefPx), drawStyle = Fill, shadow = Shadow.None)
                    drawText(plainLayout, color = if (raised) dark else light,
                        topLeft = origin + Offset(reliefPx, reliefPx), drawStyle = Fill, shadow = Shadow.None)
                }
            }
            if (outlineEnabled) {
                val outlineBlurOpacity = subtitleOutlineBlurOpacity(outlineBlur)
                val outlineColor = style.outlineColor.copy(
                    alpha = style.outlineColor.alpha * style.textColor.alpha * outlineBlurOpacity,
                )
                if (outlineBlur > 0) {
                    if (useNativeBlur) {
                        Canvas(
                            Modifier.fillMaxSize().blur(
                                radiusX = outlineBlurSigmaXDp,
                                radiusY = outlineBlurSigmaYDp,
                                edgeTreatment = BlurredEdgeTreatment.Unbounded,
                            ),
                        ) {
                            drawText(
                                plainLayout,
                                color = outlineColor,
                                topLeft = origin,
                                drawStyle = Stroke(outline * 2f, join = androidx.compose.ui.graphics.StrokeJoin.Round),
                                shadow = Shadow.None,
                            )
                        }
                    } else {
                        val maskShadowColor = outlineColor.copy(
                            alpha = outlineColor.alpha.coerceAtMost(0.999f),
                        )
                        Canvas(Modifier.fillMaxSize()) {
                            drawText(
                                plainLayout,
                                color = Color.Transparent,
                                topLeft = origin,
                                drawStyle = Stroke(outline * 2f, join = androidx.compose.ui.graphics.StrokeJoin.Round),
                                shadow = Shadow(
                                    color = maskShadowColor,
                                    offset = Offset.Zero,
                                    blurRadius = legacyBlurRadiusPx,
                                ),
                            )
                        }
                    }
                } else {
                    Canvas(Modifier.fillMaxSize()) {
                        drawText(
                            plainLayout,
                            color = outlineColor,
                            topLeft = origin,
                            drawStyle = Stroke(outline * 2f, join = androidx.compose.ui.graphics.StrokeJoin.Round),
                            shadow = Shadow.None,
                        )
                    }
                }
            }

            Canvas(Modifier.fillMaxSize()) {
                drawText(
                    layout,
                    color = style.textColor,
                    topLeft = origin,
                    drawStyle = Fill,
                    shadow = Shadow.None,
                )
            }
        }
    }
}

internal fun subtitleFileColor(color: Color, textAlpha: Float): Color =
    color.copy(alpha = color.alpha * textAlpha)

private fun AnnotatedString.mapColors(transform: (Color) -> Color): AnnotatedString = buildAnnotatedString {
    append(this@mapColors.text)
    this@mapColors.spanStyles.forEach { range ->
        val color = range.item.color
        addStyle(
            if (color.isSpecified) range.item.copy(color = transform(color)) else range.item,
            range.start,
            range.end,
        )
    }
}


// Transform only the rendered text, never the downloaded subtitle or its timestamps.
// Map old UTF-16 positions to new positions to retain authored span formatting.
internal fun subtitleDisplayText(text: AnnotatedString, uppercase: Boolean, removeAds: Boolean): AnnotatedString {
    if (!uppercase && !removeAds) return text
    val promotional = Regex("""(?i)^\s*(?:subtitles?\s+(?:by|downloaded from|provided by)|sync(?:ed)?\s+(?:and corrected\s+)?by|www\.[^\s]+|https?://[^\s]+|visit\s+www\.[^\s]+).*$""")
    val keep = BooleanArray(text.length) { true }
    if (removeAds) {
        var start = 0
        text.text.split('\n').forEach { line ->
            if (promotional.matches(line)) {
                for (i in start until minOf(start + line.length + 1, text.length)) keep[i] = false
            }
            start += line.length + 1
        }
    }
    val offsets = IntArray(text.length + 1)
    return buildAnnotatedString {
        text.text.forEachIndexed { i, ch ->
            offsets[i] = length
            if (keep[i]) append(if (uppercase) ch.uppercase() else ch.toString())
        }
        offsets[text.length] = length
        text.spanStyles.forEach { span ->
            val start = offsets[span.start]
            val end = offsets[span.end]
            if (start < end) addStyle(span.item, start, end)
        }
    }
}
