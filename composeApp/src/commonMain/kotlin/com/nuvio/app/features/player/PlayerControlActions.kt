package com.nuvio.app.features.player

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.ListAlt
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.Toc
import androidx.compose.material.icons.rounded.NightsStay
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.StayCurrentLandscape
import androidx.compose.material.icons.rounded.StayCurrentPortrait
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.AppIconResource
import com.nuvio.app.core.ui.NuvioBackButton
import com.nuvio.app.core.ui.appIconPainter
import com.nuvio.app.core.ui.nuvioTypeScale
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.features.settings.NuvioEnhancedSettingsRepository

internal val LocalPlayerNightModeAction = staticCompositionLocalOf<(() -> Unit)?> { null }

internal fun playerOrientationToggleIcon(isPortraitPlayback: Boolean): ImageVector =
    if (isPortraitPlayback) Icons.Rounded.StayCurrentLandscape else Icons.Rounded.StayCurrentPortrait

internal fun playerOrientationToggleLabel(isPortraitPlayback: Boolean): StringResource =
    if (isPortraitPlayback) Res.string.player_action_rotate_landscape else Res.string.player_action_rotate_portrait

@Composable
internal fun PlayerToolbar(
    isLocked: Boolean,
    onLockToggle: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Top actions moved to the bottom actions pill, except lock, which is
    // reverted to its original top position, in its glass capsule, before back.
    // hidePlayerLock hides only this capsule; back stays, and the centre
    // locked overlay still unlocks, so hiding it can never trap the player
    // in a locked state.
    val enhancedSettings by remember {
        NuvioEnhancedSettingsRepository.ensureLoaded()
        NuvioEnhancedSettingsRepository.uiState
    }.collectAsStateWithLifecycle()
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (!enhancedSettings.playerBackButtonOnRight) PlayerBackControl(onBack)
            Spacer(Modifier.weight(1f))
            if (!enhancedSettings.hidePlayerLock) {
                PlayerLockControl(isLocked, onLockToggle)
            }
            if (enhancedSettings.playerBackButtonOnRight) {
                Spacer(Modifier.width(8.dp))
                PlayerBackControl(onBack)
            }
        }
    }
}

@Composable
private fun PlayerBackControl(onBack: () -> Unit) {
    NuvioBackButton(
        onClick = onBack,
        modifier = Modifier.playerLiquidGlass(CircleShape, refractionHeight = 8.dp, refractionAmount = 12.dp),
        shape = CircleShape,
        containerColor = Color.Transparent,
        contentColor = playerControlForeground,
        buttonSize = 48.dp,
        iconSize = 24.dp,
        contentDescription = stringResource(Res.string.compose_player_close),
    )
}

@Composable
private fun PlayerLockControl(isLocked: Boolean, onLockToggle: () -> Unit) {
    Row(
        modifier = Modifier.playerLiquidGlass(PlayerGlassCapsule, refractionHeight = 8.dp, refractionAmount = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlayerAction(
            description = stringResource(if (isLocked) Res.string.compose_player_unlock_controls else Res.string.compose_player_lock_controls),
            icon = if (isLocked) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
            onClick = onLockToggle,
        )
    }
}

private const val ShowUpstreamStreamInfoAction = false

@Composable
internal fun playerToolbarActionMap(
    playbackSnapshot: PlayerPlaybackSnapshot,
    resizeMode: PlayerResizeMode,
    onSubtitleClick: () -> Unit,
    onAudioClick: () -> Unit,
    onSourcesClick: (() -> Unit)?,
    onEpisodesClick: (() -> Unit)?,
    onChaptersClick: (() -> Unit)? = null,
    onNextEpisodeClick: (() -> Unit)?,
    onSpeedClick: () -> Unit,
    speedPickerVisible: Boolean = false,
    onSpeedSelected: (Float) -> Unit = {},
    onSpeedPickerDismiss: () -> Unit = {},
    onResizeModeClick: () -> Unit,
    onVideoSettingsClick: (() -> Unit)?,
    onOpenInExternalPlayer: (() -> Unit)?,
    onStreamInfoClick: () -> Unit,
    onSubmitIntroClick: (() -> Unit)?,
    qualityLabel: String? = null,
    onQualityClick: (() -> Unit)? = null,
    onSwitchEngineClick: (() -> Unit)? = null,
    onInfoClick: (() -> Unit)? = null,
    onRateClick: (() -> Unit)? = null,
    userRating: Int? = null,
    onPartyClick: (() -> Unit)? = null,
    partyActive: Boolean = false,
    onPictureInPictureClick: (() -> Unit)? = null,
    onCastClick: (() -> Unit)? = null,
    isCasting: Boolean = false,
    onOrientationToggleClick: (() -> Unit)? = null,
    isPortraitPlayback: Boolean = false,
    randomNextEpisodeMode: Boolean = false,
    onRandomNextEpisodeModeToggle: (() -> Unit)? = null,
): Map<PlayerToolbarButton, PlayerControlAction> {
    val enhancedSettings by remember {
        NuvioEnhancedSettingsRepository.ensureLoaded()
        NuvioEnhancedSettingsRepository.uiState
    }.collectAsStateWithLifecycle()

    val playerSettings by PlayerSettingsRepository.uiState.collectAsStateWithLifecycle()
    val nightModeAction = LocalPlayerNightModeAction.current
    return listOfNotNull(
        nightModeAction?.takeIf { playerSettings.nightModeButtonEnabled }?.let {
            PlayerToolbarButton.NIGHT_MODE to PlayerControlAction(
                stringResource(Res.string.player_night_mode), it,
                icon = Icons.Rounded.NightsStay,
                tint = if (playerSettings.nightModeEnabled) MaterialTheme.colorScheme.primary else playerControlForeground,
            )
        },
        onPartyClick?.takeIf { !enhancedSettings.hidePlayerWatchParty }?.let {
            PlayerToolbarButton.WATCH_PARTY to PlayerControlAction(
                stringResource(Res.string.party_title), it,
                icon = Icons.Rounded.Groups,
                tint = if (partyActive) MaterialTheme.colorScheme.primary else playerControlForeground,
            )
        },
        onPictureInPictureClick?.takeIf { !enhancedSettings.hidePlayerPip }?.let {
            PlayerToolbarButton.PICTURE_IN_PICTURE to PlayerControlAction(
                stringResource(Res.string.compose_player_picture_in_picture), it,
                icon = Icons.Rounded.PictureInPictureAlt,
            )
        },
        onQualityClick?.let {
            PlayerToolbarButton.QUALITY to PlayerControlAction(
                qualityLabel?.takeIf { label -> label.isNotBlank() } ?: "Quality", it,
                icon = Icons.Rounded.HighQuality,
            )
        },
        PlayerToolbarButton.SUBTITLES to PlayerControlAction(
            stringResource(Res.string.compose_player_subtitles), onSubtitleClick,
            painter = appIconPainter(AppIconResource.PlayerSubtitles),
        ),
        PlayerToolbarButton.AUDIO to PlayerControlAction(
            stringResource(Res.string.compose_player_audio), onAudioClick,
            painter = appIconPainter(AppIconResource.PlayerAudioFilled),
        ),
        onNextEpisodeClick?.let {
            PlayerToolbarButton.NEXT_EPISODE to PlayerControlAction(
                stringResource(Res.string.player_next_episode), it,
                icon = Icons.Rounded.SkipNext, iconSize = 40.dp,
            )
        },
        if (!enhancedSettings.hidePlayerSpeed) {
            PlayerToolbarButton.SPEED to PlayerControlAction(
                "${stringResource(Res.string.compose_player_speed)} ${formatPlaybackSpeedLabel(playbackSnapshot.playbackSpeed)}",
                onSpeedClick, icon = Icons.Rounded.Speed,
                popup = {
                    PlayerSpeedPopup(
                        visible = speedPickerVisible,
                        currentSpeed = playbackSnapshot.playbackSpeed,
                        onSpeedSelected = onSpeedSelected,
                        onDismiss = onSpeedPickerDismiss,
                    )
                },
            )
        } else null,
        if (!enhancedSettings.hidePlayerResizeMode) {
            PlayerToolbarButton.RESIZE to PlayerControlAction(
                stringResource(resizeMode.labelRes), onResizeModeClick,
                painter = appIconPainter(AppIconResource.PlayerAspectRatio),
            )
        } else null,
        onChaptersClick?.let {
            PlayerToolbarButton.CHAPTERS to PlayerControlAction(
                stringResource(Res.string.player_chapters), it,
                icon = Icons.AutoMirrored.Rounded.ListAlt,
            )
        },
        onSwitchEngineClick?.takeIf { !enhancedSettings.hidePlayerEngineSwitch }?.let {
            PlayerToolbarButton.SWITCH_ENGINE to PlayerControlAction(
                stringResource(Res.string.cd_switch_player_engine), it,
                icon = Icons.Rounded.SwapHoriz,
            )
        },
        onRandomNextEpisodeModeToggle?.takeIf { !enhancedSettings.hidePlayerShuffle }?.let {
            PlayerToolbarButton.SHUFFLE to PlayerControlAction(
                if (randomNextEpisodeMode) stringResource(Res.string.player_random_next_enabled)
                else stringResource(Res.string.player_random_next_disabled), it,
                icon = Icons.Rounded.Shuffle,
                tint = if (randomNextEpisodeMode) MaterialTheme.colorScheme.primary else playerControlForeground,
            )
        },
        onOrientationToggleClick?.takeIf { !enhancedSettings.hidePlayerOrientation }?.let {
            PlayerToolbarButton.ORIENTATION to PlayerControlAction(
                stringResource(playerOrientationToggleLabel(isPortraitPlayback)), it,
                icon = playerOrientationToggleIcon(isPortraitPlayback),
            )
        },
        onCastClick?.takeIf { !enhancedSettings.hidePlayerCast }?.let {
            PlayerToolbarButton.CAST to PlayerControlAction(
                stringResource(Res.string.player_cast), it,
                icon = if (isCasting) Icons.Rounded.CastConnected else Icons.Rounded.Cast,
            )
        },
        onSourcesClick?.let {
            PlayerToolbarButton.SOURCES to PlayerControlAction(
                stringResource(Res.string.compose_player_sources), it,
                painter = appIconPainter(AppIconResource.PlayerSource),
            )
        },
        onEpisodesClick?.let {
            PlayerToolbarButton.EPISODES to PlayerControlAction(
                stringResource(Res.string.compose_player_episodes), it,
                painter = appIconPainter(AppIconResource.PlayerEpisodes),
            )
        },
        onRateClick?.takeIf { !enhancedSettings.hidePlayerRating }?.let {
            PlayerToolbarButton.RATE to PlayerControlAction(
                userRating?.let { rating -> stringResource(Res.string.user_rating_action_rated, rating) }
                    ?: stringResource(Res.string.user_rating_action_rate),
                it,
                icon = if (userRating != null) Icons.Rounded.Star else Icons.Rounded.StarBorder,
            )
        },
        onOpenInExternalPlayer?.takeIf { !enhancedSettings.hidePlayerExternalPlayer }?.let {
            PlayerToolbarButton.EXTERNAL_PLAYER to PlayerControlAction(
                stringResource(Res.string.streams_open_external_player), it,
                icon = Icons.AutoMirrored.Rounded.OpenInNew,
            )
        },
        onInfoClick?.takeIf { !enhancedSettings.hidePlayerInfo }?.let {
            PlayerToolbarButton.PLAYBACK_INFO to PlayerControlAction(
                stringResource(Res.string.compose_player_playback_info), it,
                icon = Icons.Rounded.Info,
            )
        },
        onVideoSettingsClick?.takeIf { !enhancedSettings.hidePlayerVideoSettings }?.let {
            PlayerToolbarButton.VIDEO_SETTINGS to PlayerControlAction(
                if (com.nuvio.app.isIos) stringResource(Res.string.player_action_video_settings) else "Cinema",
                it, icon = Icons.Rounded.Build,
            )
        },
        onSubmitIntroClick?.takeIf { !enhancedSettings.hidePlayerSubmitIntro }?.let {
            PlayerToolbarButton.SUBMIT_INTRO to PlayerControlAction(
                stringResource(Res.string.submit_intro_action), it,
                icon = Icons.Rounded.Flag,
            )
        },
    ).toMap()
}

@Composable
internal fun PlayerControlActions(
    playbackSnapshot: PlayerPlaybackSnapshot,
    displayedPositionMs: Long,
    showRemainingTime: Boolean,
    onRuntimeClick: () -> Unit,
    metrics: PlayerLayoutMetrics,
    resizeMode: PlayerResizeMode,
    onSubtitleClick: () -> Unit,
    onAudioClick: () -> Unit,
    onSourcesClick: (() -> Unit)?,
    onEpisodesClick: (() -> Unit)?,
    onChaptersClick: (() -> Unit)? = null,
    onNextEpisodeClick: (() -> Unit)?,
    onSpeedClick: () -> Unit,
    speedPickerVisible: Boolean = false,
    onSpeedSelected: (Float) -> Unit = {},
    onSpeedPickerDismiss: () -> Unit = {},
    onResizeModeClick: () -> Unit,
    onVideoSettingsClick: (() -> Unit)?,
    onOpenInExternalPlayer: (() -> Unit)?,
    onStreamInfoClick: () -> Unit,
    onSubmitIntroClick: (() -> Unit)?,
    qualityLabel: String? = null,
    onQualityClick: (() -> Unit)? = null,
    onSwitchEngineClick: (() -> Unit)? = null,
    onInfoClick: (() -> Unit)? = null,
    onRateClick: (() -> Unit)? = null,
    userRating: Int? = null,
    onPartyClick: (() -> Unit)? = null,
    partyActive: Boolean = false,
    onPictureInPictureClick: (() -> Unit)? = null,
    onCastClick: (() -> Unit)? = null,
    isCasting: Boolean = false,
    onOrientationToggleClick: (() -> Unit)? = null,
    isPortraitPlayback: Boolean = false,
    randomNextEpisodeMode: Boolean = false,
    onRandomNextEpisodeModeToggle: (() -> Unit)? = null,
    onInteraction: () -> Unit,
    extraActions: @Composable () -> Unit = {},
    showRuntime: Boolean = true,
    additionalOverflowActions: List<PlayerControlAction> = emptyList(),
) {
    val availableActions = playerToolbarActionMap(
        playbackSnapshot = playbackSnapshot,
        resizeMode = resizeMode,
        onSubtitleClick = onSubtitleClick,
        onAudioClick = onAudioClick,
        onSourcesClick = onSourcesClick,
        onEpisodesClick = onEpisodesClick,
        onChaptersClick = onChaptersClick,
        onNextEpisodeClick = onNextEpisodeClick,
        onSpeedClick = onSpeedClick,
        speedPickerVisible = speedPickerVisible,
        onSpeedSelected = onSpeedSelected,
        onSpeedPickerDismiss = onSpeedPickerDismiss,
        onResizeModeClick = onResizeModeClick,
        onVideoSettingsClick = onVideoSettingsClick,
        onOpenInExternalPlayer = onOpenInExternalPlayer,
        onStreamInfoClick = onStreamInfoClick,
        onSubmitIntroClick = onSubmitIntroClick,
        qualityLabel = qualityLabel,
        onQualityClick = onQualityClick,
        onSwitchEngineClick = onSwitchEngineClick,
        onInfoClick = onInfoClick,
        onRateClick = onRateClick,
        userRating = userRating,
        onPartyClick = onPartyClick,
        partyActive = partyActive,
        onPictureInPictureClick = onPictureInPictureClick,
        onCastClick = onCastClick,
        isCasting = isCasting,
        onOrientationToggleClick = onOrientationToggleClick,
        isPortraitPlayback = isPortraitPlayback,
        randomNextEpisodeMode = randomNextEpisodeMode,
        onRandomNextEpisodeModeToggle = onRandomNextEpisodeModeToggle,
    )
    val playerSettings by remember {
        PlayerSettingsRepository.ensureLoaded()
        PlayerSettingsRepository.uiState
    }.collectAsStateWithLifecycle()
    val layout = playerSettings.toolbarLayout
    val cinema = PlayerToolbarButton.VIDEO_SETTINGS
    val promoteCinema = !com.nuvio.app.isIos && cinema !in layout.hiddenButtons && availableActions.containsKey(cinema)
    val primaryButtons = if (promoteCinema) listOf(cinema) + layout.visibleButtons.filterNot { it == cinema } else layout.visibleButtons
    val primaryActions = primaryButtons.mapNotNull { availableActions[it] }
    val overflowActions = layout.overflowButtons.filterNot { promoteCinema && it == cinema }
        .mapNotNull { availableActions[it] } + additionalOverflowActions
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        androidx.compose.foundation.layout.Column(Modifier.fillMaxWidth()) {
            PlayerBottomActionRow(primaryActions, overflowActions, onInteraction, extraActions, layout.alignment)
            if (showRuntime) Box(
                modifier = Modifier.align(Alignment.End)
                    .height(44.dp)
                    .widthIn(min = 48.dp)
                    .playerLiquidGlass(
                        shape = PlayerGlassCapsule,
                        refractionHeight = 6.dp,
                        refractionAmount = 8.dp,
                    )
                    .clickable(
                        role = Role.Button,
                        onClickLabel = stringResource(
                            if (showRemainingTime) Res.string.compose_player_show_elapsed_time else Res.string.compose_player_show_remaining_time,
                        ),
                        onClick = {
                            onRuntimeClick()
                            onInteraction()
                        },
                    )
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = formatPlaybackRuntime(displayedPositionMs, playbackSnapshot.durationMs, showRemainingTime),
                    style = MaterialTheme.nuvioTypeScale.bodyMd.copy(fontSize = (metrics.timeSize.value + 2).sp),
                    color = playerControlForeground.copy(alpha = 0.9f),
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun PlayerAction(
    description: String,
    onClick: () -> Unit,
    icon: ImageVector? = null,
    painter: Painter? = null,
    iconSize: Dp = 24.dp,
    tint: Color = playerControlForeground,
) {
    IconButton(onClick = onClick, modifier = Modifier.padding(horizontal = 3.dp).size(42.dp).playerLiquidGlass(RoundedCornerShape(10.dp))) {
        if (painter != null) {
            Icon(painter, description, tint = tint, modifier = Modifier.size(iconSize))
        } else if (icon != null) {
            Icon(icon, description, tint = tint, modifier = Modifier.size(iconSize))
        }
    }
}

internal val PlayerGlassCapsule = RoundedCornerShape(percent = 50)

// Upstream's flat action list, used by the fold layout (FoldControls). The regular toolbar
// builds its actions from the fork's customizable toolbar layout above.
@Composable
internal fun playerControlActions(
    playbackSnapshot: PlayerPlaybackSnapshot,
    resizeMode: PlayerResizeMode,
    onSubtitleClick: () -> Unit,
    onAudioClick: () -> Unit,
    onSourcesClick: (() -> Unit)?,
    onEpisodesClick: (() -> Unit)?,
    onChaptersClick: (() -> Unit)?,
    onNextEpisodeClick: (() -> Unit)?,
    onSpeedClick: () -> Unit,
    onResizeModeClick: () -> Unit,
    onVideoSettingsClick: (() -> Unit)?,
    onOpenInExternalPlayer: (() -> Unit)?,
    onStreamInfoClick: () -> Unit,
    onSubmitIntroClick: (() -> Unit)?,
): List<PlayerControlAction> =
    listOfNotNull(
        onNextEpisodeClick?.let {
            PlayerControlAction(
                stringResource(Res.string.player_next_episode), it,
                icon = Icons.Rounded.SkipNext, iconSize = 40.dp,
                button = PlayerToolbarButton.NEXT_EPISODE,
            )
        },
        PlayerControlAction(
            stringResource(Res.string.compose_player_subtitles), onSubtitleClick,
            painter = appIconPainter(AppIconResource.PlayerSubtitles),
            button = PlayerToolbarButton.SUBTITLES,
            ),
        PlayerControlAction(
            stringResource(Res.string.compose_player_audio), onAudioClick,
            painter = appIconPainter(AppIconResource.PlayerAudioFilled),
            button = PlayerToolbarButton.AUDIO,
            ),
        onChaptersClick?.let {
            PlayerControlAction(
                stringResource(Res.string.compose_player_chapters), it,
                icon = Icons.AutoMirrored.Rounded.Toc,
                button = PlayerToolbarButton.CHAPTERS,
            )
        },
        onSourcesClick?.let {
            PlayerControlAction(
                stringResource(Res.string.compose_player_sources), it,
                painter = appIconPainter(AppIconResource.PlayerSource),
                button = PlayerToolbarButton.SOURCES,
            )
        },
        onEpisodesClick?.let {
            PlayerControlAction(
                stringResource(Res.string.compose_player_episodes), it,
                painter = appIconPainter(AppIconResource.PlayerEpisodes),
                button = PlayerToolbarButton.EPISODES,
            )
        },
        PlayerControlAction(
            "${stringResource(Res.string.compose_player_speed)} ${formatPlaybackSpeedLabel(playbackSnapshot.playbackSpeed)}",
            onSpeedClick, icon = Icons.Rounded.Speed,
            button = PlayerToolbarButton.SPEED,
            ),
        PlayerControlAction(
            stringResource(resizeMode.labelRes), onResizeModeClick,
            painter = appIconPainter(AppIconResource.PlayerAspectRatio),
            button = PlayerToolbarButton.RESIZE,
            ),
        onOpenInExternalPlayer?.let {
            PlayerControlAction(
                stringResource(Res.string.streams_open_external_player), it,
                icon = Icons.AutoMirrored.Rounded.OpenInNew,
                button = PlayerToolbarButton.EXTERNAL_PLAYER,
            )
        },
        PlayerControlAction(
            stringResource(Res.string.cd_stream_info), onStreamInfoClick,
            icon = Icons.Rounded.Info,
            button = PlayerToolbarButton.PLAYBACK_INFO,
            ),
        onVideoSettingsClick?.let {
            PlayerControlAction(
                stringResource(Res.string.player_action_video_settings), it,
                icon = Icons.Rounded.Build,
                button = PlayerToolbarButton.VIDEO_SETTINGS,
            )
        },
        onSubmitIntroClick?.let {
            PlayerControlAction(
                stringResource(Res.string.submit_intro_action), it,
                icon = Icons.Rounded.Flag,
                button = PlayerToolbarButton.SUBMIT_INTRO,
            )
        },
    )

internal data class PlayerControlAction(
    val description: String,
    val onClick: () -> Unit,
    val icon: ImageVector? = null,
    val painter: Painter? = null,
    val iconSize: Dp = 24.dp,
    val popup: (@Composable () -> Unit)? = null,
    val tint: Color? = null,
    val button: PlayerToolbarButton? = null,
)
