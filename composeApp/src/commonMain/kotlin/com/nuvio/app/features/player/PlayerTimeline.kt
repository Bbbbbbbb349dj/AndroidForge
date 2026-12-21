package com.nuvio.app.features.player

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.i18n.localizedEpisodeTitle
import com.nuvio.app.core.ui.accentBrush
import com.nuvio.app.core.ui.nuvioTypeScale
import com.nuvio.app.core.ui.themePalette
import com.nuvio.app.features.player.seekpreview.SeekPreviewController
import com.nuvio.app.features.player.seekpreview.SeekPreviewOverlay
import com.nuvio.app.features.streams.StreamBadge
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

internal val PlayerTimelineContentInset = 2.dp

internal val PlayerChapterMarkWidth = 1.dp

internal val PlayerChapterMarkColor = Color.Black.copy(alpha = 0.6f)

@Composable
internal fun PlayerTimelineDetails(
    title: String,
    seasonNumber: Int?,
    episodeNumber: Int?,
    episodeTitle: String?,
    releaseInfo: String?,
    metrics: PlayerLayoutMetrics,
    badges: List<StreamBadge> = emptyList(),
    qualityLabel: String? = null,
    onHeightChanged: (Dp) -> Unit = {},
    titleLogo: String? = null,
    showTitleLogo: Boolean = false,
    transparentTopTitle: Boolean = false,
) {
    val typeScale = MaterialTheme.nuvioTypeScale
    val density = LocalDensity.current
    val titleShadow = Shadow(Color.Black, Offset(0f, 2f), 5f)
    // Screenshot-style title block, default player only (legacy uses
    // ProgressControls and does not call this). Order matches the
    // screenshot: large title, badge pills, then the meta line, with
    // the seekbar (PlayerTimeline) directly underneath in the shell.
    val formatPills = listOfNotNull(
        qualityLabel?.trim()?.takeIf { it.isNotBlank() && !it.equals("Quality", ignoreCase = true) },
    )
    Column(
        Modifier
            .padding(horizontal = if (transparentTopTitle) 0.dp else PlayerTimelineContentInset)
            .padding(bottom = 4.dp)
            .onSizeChanged { size -> onHeightChanged(with(density) { size.height.toDp() }) },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        PlayerTitleArtwork(
            title = title,
            logoUrl = titleLogo,
            showLogo = showTitleLogo,
            textStyle = typeScale.titleLg.copy(
                fontSize = metrics.titleSize,
                lineHeight = metrics.titleSize * 1.16f,
                fontWeight = FontWeight.ExtraBold,
                shadow = titleShadow,
            ),
            textColor = playerControlForeground,
            maxLines = 1,
            maxLogoHeight = metrics.timelineLogoMaxHeight,
            maxLogoWidth = metrics.logoMaxWidth,
        )
        if (formatPills.isNotEmpty() || badges.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                formatPills.forEach { pill ->
                    Box(
                        modifier = Modifier
                            .border(
                                width = 1.dp,
                                color = LocalPlayerControlAccent.current.copy(alpha=.72f),
                                shape = RoundedCornerShape(999.dp),
                            )
                            .then(if (transparentTopTitle) Modifier else Modifier.playerLiquidGlass(RoundedCornerShape(999.dp)))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = pill,
                            style = typeScale.labelSm.copy(fontWeight = FontWeight.Bold, shadow = titleShadow),
                            color = playerControlForeground,
                            maxLines = 1,
                        )
                    }
                }
                if (badges.isNotEmpty()) {
                    PlayerBadges(badges = badges)
                }
            }
        }
        if (seasonNumber != null && episodeNumber != null) {
            val episodeCode = stringResource(Res.string.compose_player_episode_code_full, seasonNumber, episodeNumber)
            val displayEpisodeTitle = localizedEpisodeTitle(episodeTitle, episodeNumber)
            Text(
                text = if (displayEpisodeTitle.isNullOrBlank()) episodeCode else "$episodeCode • $displayEpisodeTitle",
                style = typeScale.bodyMd.copy(fontSize = metrics.episodeInfoSize, shadow = titleShadow),
                color = playerControlForeground.copy(alpha = 0.9f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (!releaseInfo.isNullOrBlank()) {
            Text(
                text = releaseInfo,
                style = typeScale.bodyMd.copy(fontSize = metrics.metadataSize, shadow = titleShadow),
                color = playerControlForeground.copy(alpha = 0.85f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun ReportTimelineTouch(touching: Boolean, onTouchChange: (Boolean) -> Unit) {
    val latestOnTouchChange by rememberUpdatedState(onTouchChange)
    LaunchedEffect(touching) { latestOnTouchChange(touching) }
    DisposableEffect(Unit) {
        onDispose { latestOnTouchChange(false) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerTimeline(
    snapshot: PlayerPlaybackSnapshot,
    displayedPositionMs: Long,
    onScrubChange: (Long) -> Unit,
    onScrubFinished: (Long) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    seekPreview: SeekPreviewController? = null,
    onTouchChange: (Boolean) -> Unit = {},
    chapters: List<PlayerChapter> = emptyList(),
) {
    val baseTrackColor = PlayerBaseTrackColor
    val bufferedTrackColor = PlayerBufferedTrackColor
    val durationMs = snapshot.durationMs.coerceAtLeast(0L)
    val rangeEnd = durationMs.coerceAtLeast(1L).toFloat()
    val bufferedFraction = playerBufferedFraction(snapshot.bufferedPositionMs, durationMs)
    val effectiveChapters = chapters.ifEmpty { snapshot.chapters }
    val chapterMarks = remember(effectiveChapters, durationMs) {
        effectiveChapters.chapterMarkFractions(durationMs)
    }
    val accentBrush = Brush.horizontalGradient(listOf(LocalPlayerControlAccent.current, LocalPlayerControlAccent.current))
    val description = stringResource(Res.string.player_seek_position)
    var scrubPosition by remember(durationMs) { mutableStateOf<Long?>(null) }
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val isDragged by interactionSource.collectIsDraggedAsState()
    val isInteracting = enabled && durationMs > 0L && (isPressed || isDragged)
    ReportTimelineTouch(isInteracting, onTouchChange)
    val trackThickness by animateDpAsState(
        targetValue = if (isInteracting) 10.dp else 6.dp,
        animationSpec = tween(durationMillis = if (isInteracting) 140 else 180),
        label = "playerTimelineThickness",
    )

    val sliderState = remember(rangeEnd) { SliderState(trackRange = 0f..rangeEnd) }
    sliderState.value = (scrubPosition ?: displayedPositionMs).coerceIn(0L, durationMs).toFloat()

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Box {
            Slider(
                state = sliderState,
                onValueChange = { value ->
                    val position = value.toLong().coerceIn(0L, durationMs)
                    scrubPosition = position
                    onScrubChange(position)
                },
                onValueChangeFinished = {
                    onScrubFinished((scrubPosition ?: displayedPositionMs).coerceIn(0L, durationMs))
                    scrubPosition = null
                },
                enabled = enabled && durationMs > 0L,
                interactionSource = interactionSource,
                thumb = {},
                track = { state ->
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .drawBehind {
                                val trackHeight = trackThickness.toPx()
                                // Center the visible track in its 48dp touch target instead of
                                // leaving 40dp of invisible space underneath it.
                                val trackOrigin = Offset(0f, (size.height - trackHeight) / 2)
                                val radius = CornerRadius(trackHeight / 2)
                                drawRoundRect(
                                    color = baseTrackColor,
                                    topLeft = trackOrigin,
                                    size = Size(size.width, trackHeight),
                                    cornerRadius = radius,
                                )
                                drawRoundRect(
                                    color = bufferedTrackColor,
                                    topLeft = trackOrigin,
                                    size = Size(size.width * bufferedFraction, trackHeight),
                                    cornerRadius = radius,
                                )
                                drawRoundRect(
                                    brush = accentBrush,
                                    topLeft = trackOrigin,
                                    size = Size(size.width * (state.value / rangeEnd).coerceIn(0f, 1f), trackHeight),
                                    cornerRadius = radius,
                                )
                                if (durationMs>0 && size.width>0f) {
                                    val radiusPx = if (isInteracting) 8.dp.toPx() else 5.dp.toPx()
                                    val x = (size.width * (state.value / rangeEnd).coerceIn(0f,1f)).coerceIn(0f,size.width)
                                    val centerPoint = Offset(x,size.height/2f)
                                    drawCircle(Color.Black.copy(alpha=.55f),radiusPx+1.dp.toPx(),centerPoint)
                                    drawCircle(Color.White,radiusPx,centerPoint)
                                }
                                val markWidth = PlayerChapterMarkWidth.toPx()
                                chapterMarks.forEach { fraction ->
                                    drawRect(
                                        color = PlayerChapterMarkColor,
                                        topLeft = Offset(size.width * fraction - markWidth / 2f, trackOrigin.y),
                                        size = Size(markWidth, trackHeight),
                                    )
                                }
                            },
                    )
                },
                modifier = modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .semantics { contentDescription = description },
            )
            SeekPreviewOverlay(
                controller = seekPreview,
                active = isInteracting,
                positionMs = displayedPositionMs.coerceIn(0L, durationMs),
                durationMs = durationMs,
                modifier = Modifier.matchParentSize(),
            )
        }
    }
}

/**
 * The name of the chapter at [positionMs], or "Chapter N" when the file gives it none. Hidden when
 * "Show Chapter Title" is off.
 */
@Composable
internal fun PlayerChapterTitle(
    chapters: List<PlayerChapter>,
    positionMs: Long,
    modifier: Modifier = Modifier,
) {
    val settings by PlayerSettingsRepository.uiState.collectAsState()
    if (!settings.chapterTitleEnabled) return
    val index = PlayerChapters.indexAt(chapters, positionMs)
    if (index < 0) return
    val title = chapters[index].title.ifBlank {
        stringResource(Res.string.compose_player_chapter_number, index + 1)
    }
    Text(
        text = title,
        style = MaterialTheme.nuvioTypeScale.bodyMd,
        color = playerControlForeground.copy(alpha = 0.9f),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.padding(horizontal = PlayerTimelineContentInset),
    )
}
