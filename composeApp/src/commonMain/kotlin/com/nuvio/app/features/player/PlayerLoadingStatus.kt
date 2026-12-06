package com.nuvio.app.features.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.player_loading_buffering
import nuvio.composeapp.generated.resources.player_loading_building
import nuvio.composeapp.generated.resources.player_loading_starting
import nuvio.composeapp.generated.resources.player_loading_subtitles
import nuvio.composeapp.generated.resources.player_loading_subtitles_from
import nuvio.composeapp.generated.resources.player_loading_subtitles_progress
import nuvio.composeapp.generated.resources.player_loading_subtitles_addon
import nuvio.composeapp.generated.resources.player_startup_connecting
import nuvio.composeapp.generated.resources.player_startup_validating
import nuvio.composeapp.generated.resources.player_startup_reading_header
import nuvio.composeapp.generated.resources.player_startup_loading_index
import nuvio.composeapp.generated.resources.player_startup_selecting_tracks
import nuvio.composeapp.generated.resources.player_startup_decoder
import nuvio.composeapp.generated.resources.player_startup_waiting_frame
import nuvio.composeapp.generated.resources.player_startup_recovering
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * The player start-up steps, as NuvioTV shows them: the engine is created, then it opens the
 * source and reads its tracks, then it buffers until it can play.
 */
internal fun playerLoadingStatusResource(
    showStatus: Boolean,
    controllerReady: Boolean,
    snapshot: PlayerPlaybackSnapshot,
): StringResource? = when {
    !showStatus -> null
    !controllerReady -> Res.string.player_loading_building
    snapshot.startupProgress != null -> when (snapshot.startupProgress.stage) {
        PlaybackStartupStage.CONNECTING -> Res.string.player_startup_connecting
        PlaybackStartupStage.VALIDATING_RESPONSE -> Res.string.player_startup_validating
        PlaybackStartupStage.READING_MEDIA_HEADER -> Res.string.player_startup_reading_header
        PlaybackStartupStage.LOADING_INDEX -> Res.string.player_startup_loading_index
        PlaybackStartupStage.SELECTING_TRACKS -> Res.string.player_startup_selecting_tracks
        PlaybackStartupStage.INITIALIZING_DECODER -> Res.string.player_startup_decoder
        PlaybackStartupStage.WAITING_FOR_FIRST_FRAME -> Res.string.player_startup_waiting_frame
        PlaybackStartupStage.RECOVERING -> Res.string.player_startup_recovering
        else -> Res.string.player_loading_buffering
    }
    snapshot.isLoading && snapshot.isOpening -> Res.string.player_loading_starting
    else -> Res.string.player_loading_buffering
}

@Composable
internal fun playerLoadingStatusMessage(
    showStatus: Boolean,
    controllerReady: Boolean,
    snapshot: PlayerPlaybackSnapshot,
): String? = playerLoadingStatusResource(showStatus, controllerReady, snapshot)
    ?.let { stringResource(it) }

@Composable
internal fun subtitleLoadingStatusMessage(): String {
    val progress by SubtitleRepository.loadingProgress.collectAsStateWithLifecycle()
    return subtitleLoadingStatusMessage(progress)
}

@Composable
internal fun subtitleLoadingStatusMessage(progress: SubtitleLoadingProgress?): String = when {
    progress == null -> stringResource(Res.string.player_loading_subtitles)
    progress.completed == 0 -> stringResource(Res.string.player_loading_subtitles_from, progress.total)
    !progress.addonName.isNullOrBlank() -> stringResource(
        Res.string.player_loading_subtitles_addon,
        progress.addonName,
        progress.completed,
        progress.total,
    )
    else -> stringResource(Res.string.player_loading_subtitles_progress, progress.completed, progress.total)
}
