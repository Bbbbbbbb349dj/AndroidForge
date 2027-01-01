package com.nuvio.app.features.player

import com.nuvio.app.features.watching.application.WatchingState
import com.nuvio.app.features.home.MetaPreview
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.layout.onSizeChanged
import com.nuvio.app.features.player.seekpreview.rememberSeekPreviewController
import com.nuvio.app.features.player.skip.PlayerNextEpisodeRules
import com.nuvio.app.core.logging.InAppLogger
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.NuvioStatusModal
import com.nuvio.app.features.p2p.P2pStreamingState
import com.nuvio.app.features.downloads.LocalEpisodePlaylistRegistry
import com.nuvio.app.features.party.PartyRepository
import com.nuvio.app.features.p2p.formatP2pMegabytes
import com.nuvio.app.features.p2p.formatP2pSpeed
import com.nuvio.app.features.player.skip.internalSkipAction
import com.nuvio.app.features.servers.ServerStreams
import com.nuvio.app.features.settings.NuvioEnhancedSettingsRepository
import com.nuvio.app.features.streams.streamAddonInstanceId
import com.nuvio.app.features.usenet.UsenetPlayback
import com.nuvio.app.isIos
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.nuvio.app.core.i18n.localizedSeasonEpisodeCode
import com.nuvio.app.features.ratings.UserRatingPlayerOverlay
import com.nuvio.app.features.ratings.rememberCanRate
import com.nuvio.app.features.ratings.rememberUserRating
import com.nuvio.app.features.ratings.toUserRatingTarget
import com.nuvio.app.features.tracking.TrackingRatingTarget
import com.nuvio.app.features.livetv.LiveTvRepository
import com.nuvio.app.features.livetv.currentProgram
import com.nuvio.app.features.livetv.rememberLiveTvEpgNowMillis
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun PlayerScreenRuntime.RenderPlayerRuntimeUi(
    partyPanelWidth: Dp,
    partyPanelInset: Dp,
    dockPartyPanel: Boolean,
) {
    val runtime = this
    val viewingPreferences by remember(profileId) {
        com.nuvio.app.features.home.RecommendationPreferencesStore.observe(profileId)
    }.collectAsStateWithLifecycle()
    val recommendationHomeSettings by remember {
        NuvioEnhancedSettingsRepository.ensureLoaded()
        NuvioEnhancedSettingsRepository.uiState
    }.collectAsStateWithLifecycle()
    val recordViewing = viewingPreferences.enabled && recommendationHomeSettings.enhancedHomeFeaturesEnabled &&
        recommendationHomeSettings.smartShelvesEnabled
    val viewingRecorder = remember(profileId, parentMetaType, parentMetaId, activeVideoId, recordViewing) {
        if (recordViewing && !isLiveTvPlayback && parentMetaId.isNotBlank())
            RecommendationViewingRecorder(profileId, parentMetaType, parentMetaId) else null
    }
    DisposableEffect(viewingRecorder) {
        onDispose { viewingRecorder?.flush() }
    }
    val isInPip = rememberIsInPictureInPicture()
    val isEpisode = activeSeasonNumber != null && activeEpisodeNumber != null
    val currentGestureFeedback = liveGestureFeedback ?: gestureFeedback
    val isP2pPlaybackActive = activeTorrentInfoHash != null
    val p2pConnecting = p2pStreamingState as? P2pStreamingState.Connecting
    val p2pStats = p2pStreamingState as? P2pStreamingState.Streaming
    val p2pPeerInfo = p2pStats?.let { stats ->
        org.jetbrains.compose.resources.stringResource(
            nuvio.composeapp.generated.resources.Res.string.player_torrent_peer_info,
            stats.seeds,
            stats.peers,
        )
    }
    val p2pDownloadSpeed = p2pStats?.let { formatP2pSpeed(it.downloadSpeed) }
    val p2pLoadingBytes = p2pStats?.let { maxOf(it.downloadedBytes, it.deliveredBytes) } ?: 0L
    val connectingPeerInfo = p2pConnecting?.let { state ->
        org.jetbrains.compose.resources.stringResource(
            nuvio.composeapp.generated.resources.Res.string.player_torrent_peer_info,
            state.seeds,
            state.peers,
        )
    }
    val p2pInitialLoadingMessage = when {
        !isP2pPlaybackActive || initialLoadCompleted -> null
        p2pConnecting != null -> {
            if (p2pSettingsUiState.hideTorrentStats) {
                p2pConnectingPhaseLabel(p2pConnecting.phase)
            } else {
                org.jetbrains.compose.resources.stringResource(
                    nuvio.composeapp.generated.resources.Res.string.player_torrent_connecting_status,
                    p2pConnectingPhaseLabel(p2pConnecting.phase),
                    connectingPeerInfo.orEmpty(),
                    formatP2pSpeed(p2pConnecting.downloadSpeed),
                )
            }
        }
        p2pStats != null -> {
            if (p2pSettingsUiState.hideTorrentStats) {
                null
            } else {
                org.jetbrains.compose.resources.stringResource(
                    nuvio.composeapp.generated.resources.Res.string.player_torrent_loading_status,
                    formatP2pMegabytes(p2pLoadingBytes),
                    p2pPeerInfo.orEmpty(),
                    p2pDownloadSpeed.orEmpty(),
                )
            }
        }
        else -> org.jetbrains.compose.resources.stringResource(
            nuvio.composeapp.generated.resources.Res.string.player_torrent_starting_engine,
        )
    }
    val p2pInitialLoadingProgress = when {
        !isP2pPlaybackActive || initialLoadCompleted || p2pStats == null -> null
        else -> {
            val bufferedAheadMs = (playbackSnapshot.bufferedPositionMs - playbackSnapshot.positionMs)
                .coerceAtLeast(0L)
            p2pInitialLoadingProgress(
                bufferedAheadMs = bufferedAheadMs,
                downloadedBytes = p2pStats.downloadedBytes,
                deliveredBytes = p2pStats.deliveredBytes,
            )
        }
    }
    val showP2pRebufferStats = isP2pPlaybackActive &&
        initialLoadCompleted &&
        playbackSnapshot.isLoading &&
        p2pStats != null &&
        !p2pSettingsUiState.hideTorrentStats
    val p2pRebufferMessage = when {
        !showP2pRebufferStats -> null
        else -> {
            val bufferedSeconds = ((playbackSnapshot.bufferedPositionMs - playbackSnapshot.positionMs) / 1000L)
                .coerceAtLeast(0L)
            "${bufferedSeconds}s buffered · ${p2pPeerInfo.orEmpty()} · ${p2pDownloadSpeed.orEmpty()}"
        }
    }
    val p2pRebufferProgress = when {
        !showP2pRebufferStats -> null
        else -> {
            val bufferedSeconds = ((playbackSnapshot.bufferedPositionMs - playbackSnapshot.positionMs) / 1000f)
                .coerceAtLeast(0f)
            (bufferedSeconds / 10f).coerceIn(0f, 1f)
        }
    }
    val gestureCallbacks = rememberSurfaceGestureCallbacks()
    val onPinchZoom = rememberUpdatedState<(Float) -> Unit> { factor -> pinchVideoZoom(factor) }
    LaunchedEffect(playerController, resizeMode, videoZoom) {
        playerController?.setResizeMode(resizeMode)
        playerController?.setVideoZoom(videoZoom)
    }
    val playbackGesturesEnabled = initialLoadCompleted && errorMessage == null

    LaunchedEffect(activeSourceUrl, activeSourceAudioUrl, activeSourceHeaders, activeTorrentInfoHash) {
        val resolvingSourceUrl = activeSourceUrl
        val resolvingAudioUrl = activeSourceAudioUrl
        val resolvingHeaders = activeSourceHeaders
        val resolvingTorrentInfoHash = activeTorrentInfoHash

        videoZoom = 1f
        sourceQualityApplied = false
        selectedPlayerQualityId = null
        val shouldInspectHls = activeTorrentInfoHash == null &&
            activeSourceAudioUrl == null &&
            (activeSourceUrl.contains(".m3u8", ignoreCase = true) ||
                activeStreamType?.lowercase() in setOf("hls", "m3u8", "application/vnd.apple.mpegurl", "application/x-mpegurl"))
        activePlaybackSourceUrl = activeSourceUrl
        playerQualityState = PlayerQualitySelectionState(
            isLoading = shouldInspectHls,
            sourceUrl = activeSourceUrl,
        )
        InAppLogger.debug(
            "Player/Quality",
            "source changed inspectHls=$shouldInspectHls url=${InAppLogger.redactUrl(resolvingSourceUrl)} " +
                "audio=${!resolvingAudioUrl.isNullOrBlank()} torrent=${!resolvingTorrentInfoHash.isNullOrBlank()} " +
                "requestHeaders=${InAppLogger.headerKeys(resolvingHeaders)}",
        )

        if (shouldInspectHls) {
            // A second master-playlist request must not compete with first-frame loading.
            // This effect is cancelled on a source/header change while waiting or inspecting.
            snapshotFlow {
                isControllerOnActivePlayback() &&
                    (playbackSnapshot.isPlaying || (!playbackSnapshot.isLoading && playbackSnapshot.durationMs > 0L))
            }.first { it }
            if (playerController?.supportsNativeVideoQualitySelection == true) {
                // Native HLS/DASH parsing has already obtained the master and its renditions.
                // Reuse actual supported tracks rather than re-fetching/re-writing that playlist.
                refreshTracks()
                return@LaunchedEffect
            }
            val resolved = runCatching {
                kotlinx.coroutines.withTimeout(5_000L) {
                    PlayerQualityResolver.resolve(
                        sourceUrl = resolvingSourceUrl,
                        requestHeaders = resolvingHeaders,
                    )
                }
            }.getOrElse { error ->
                if (error is kotlinx.coroutines.CancellationException &&
                    error !is kotlinx.coroutines.TimeoutCancellationException) throw error
                InAppLogger.warn(
                    "Player/Quality",
                    "resolve quality failed url=${InAppLogger.redactUrl(resolvingSourceUrl)} " +
                        "error=${InAppLogger.throwableSummary(error)}",
                )
                PlayerQualitySelectionState(
                    sourceUrl = resolvingSourceUrl,
                    errorMessage = error.message ?: "Unable to inspect HLS quality variants.",
                )
            }

            if (activeSourceUrl != resolvingSourceUrl ||
                activeSourceAudioUrl != resolvingAudioUrl ||
                activeTorrentInfoHash != resolvingTorrentInfoHash
            ) {
                InAppLogger.debug(
                    "Player/Quality",
                    "discard stale quality result url=${InAppLogger.redactUrl(resolvingSourceUrl)}",
                )
                return@LaunchedEffect
            }

            playerQualityState = resolved
            if (!sourceQualityApplied && selectedPlayerQualityId == null) {
                val height = sourceResolution(activeStreamTitle)
                resolved.variants.firstOrNull { it.height == height && height != null && it.runtimeSupported != false }
                    ?.let { selectPlayerQuality(it.id) }
            }
            InAppLogger.info(
                "Player/Quality",
                "quality state ready variants=${resolved.variants.size} " +
                    "recommended=${resolved.labelFor(null).orEmpty()} " +
                    "playbackUrl=${InAppLogger.redactUrl(activePlaybackSourceUrl)}",
            )
        } else {
            playerQualityState = PlayerQualitySelectionState(sourceUrl = resolvingSourceUrl)
        }
    }

    // Compose only delivers key events to the focused subtree, and overlays take focus while they
    // are open, so focus is re-requested whenever the last one closes.
    val keyboardFocusRequester = remember { FocusRequester() }
    val keyboardShortcutsEnabled = remember {
        derivedStateOf { !isAnyOverlayVisible && !playerControlsLocked && !isMiniPresentation }
    }
    val onKeyboardShortcut = rememberUpdatedState(::handleKeyboardShortcut)
    LaunchedEffect(keyboardShortcutsEnabled.value) {
        if (keyboardShortcutsEnabled.value) {
            runCatching { keyboardFocusRequester.requestFocus() }
        }
    }

    BindAutoSyncRuntimeEffects() // AutoSync hook

    val subtitleClearance = if (controlsVisible && !playerControlsLocked && !isInPip && !isMiniPresentation) {
        with(LocalDensity.current) { subtitleControlsBottomPx.toDp() } + 8.dp
    } else 0.dp
    val reportSubtitleClearance: (Float) -> Unit = remember(runtime) {
        { value -> runtime.subtitleControlsBottomPx = value }
    }
    val visual = remember(profileId,parentMetaType,parentMetaId,isAnimePlayback) {
        VisualSession("$parentMetaType:$parentMetaId",isAnimePlayback)
    }
    CompositionLocalProvider(
        LocalVisualSession provides visual,
        LocalPlaybackWarningIdentity provides parentalGuidePlaybackIdentity,
        LocalPlayerSubtitleTextLayoutSupported provides !isAssSubtitleStyleActive,
        LocalApplyPlaybackSubtitleStyle provides { style -> playerController?.commitSubtitleStyle(style); Unit },
        LocalPlayerSubtitleEngine provides (playerController?.playbackEngine?.name ?: "primary"),
        LocalLiveExternalSubtitleStyling provides (playerController?.supportsLiveExternalSubtitleStyling == true),
        LocalPlayerSubtitleVerticalPositionSupported provides (playerController?.playbackEngine != AndroidPlaybackEngine.VLC || playerController?.supportsLiveExternalSubtitleStyling == true),
        LocalPlayerSubtitleBottomClearance provides subtitleClearance,
        LocalPlayerSubtitleClearanceReporter provides reportSubtitleClearance,
    ) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { layoutSize = it }
            .playerKeyboardShortcuts(
                focusRequester = keyboardFocusRequester,
                enabledState = keyboardShortcutsEnabled,
                onShortcutState = onKeyboardShortcut,
            )
            .playerSurfaceTapGestures(
                layoutSize = layoutSize,
                playbackGesturesEnabled = playbackGesturesEnabled,
                playerControlsLockedState = gestureCallbacks.playerControlsLocked,
                onSurfaceTap = gestureCallbacks.onSurfaceTap,
                onSurfaceDoubleTap = gestureCallbacks.onSurfaceDoubleTap,
                activateHoldToSpeedState = gestureCallbacks.activateHoldToSpeed,
                deactivateHoldToSpeedState = gestureCallbacks.deactivateHoldToSpeed,
                revealLockedOverlayState = gestureCallbacks.revealLockedOverlay,
            )
            .playerSurfaceDragGestures(
                gestureController = gestureController,
                playerController = playerController,
                layoutSize = layoutSize,
                playbackGesturesEnabled = playbackGesturesEnabled,
                sideGestureSystemEdgeExclusionPx = sideGestureSystemEdgeExclusionPx,
                horizontalSeekSystemEdgeExclusionPx = horizontalSeekSystemEdgeExclusionPx,
                playerControlsLockedState = gestureCallbacks.playerControlsLocked,
                touchGesturesEnabledState = gestureCallbacks.touchGesturesEnabled,
                swipeToSeekEnabledState = gestureCallbacks.swipeToSeekEnabled,
                isHoldToSpeedGestureActiveState = gestureCallbacks.isHoldToSpeedGestureActive,
                currentPositionMsState = gestureCallbacks.currentPositionMs,
                currentDurationMsState = gestureCallbacks.currentDurationMs,
                deactivateHoldToSpeedState = gestureCallbacks.deactivateHoldToSpeed,
                showHorizontalSeekPreviewState = gestureCallbacks.showHorizontalSeekPreview,
                showBrightnessFeedbackState = gestureCallbacks.showBrightnessFeedback,
                showVolumeFeedbackState = gestureCallbacks.showVolumeFeedback,
                clearLiveGestureFeedbackState = gestureCallbacks.clearLiveGestureFeedback,
                revealLockedOverlayState = gestureCallbacks.revealLockedOverlay,
                commitHorizontalSeekState = gestureCallbacks.commitHorizontalSeek,
            )
            .playerSurfacePinchGestures(
                playbackGesturesEnabled = playbackGesturesEnabled,
                playerControlsLockedState = gestureCallbacks.playerControlsLocked,
                touchGesturesEnabledState = gestureCallbacks.touchGesturesEnabled,
                onPinchZoomState = onPinchZoom,
            ),
    ) {
        val playerSurfaceSourceUrl = if (isP2pPlaybackActive) p2pResolvedSourceUrl else activePlaybackSourceUrl
        val playbackKey = activePlaybackKey
        val initialPositionRequestKey = currentInitialPositionRequestKey()
        if (playerSurfaceSourceUrl != null) {
            key(playbackKey) {
                val active = remember { mutableStateOf(true) }
                DisposableEffect(Unit) {
                    InAppLogger.info(
                        "Player",
                        "Surface attached runtime=${this@RenderPlayerRuntimeUi.hashCode()} " +
                            "video=${playbackKey.videoId} s=${playbackKey.seasonNumber} e=${playbackKey.episodeNumber} " +
                            "engine=${playbackKey.playbackEngine} source=${playbackKey.sourceIdentity.hashCode()}",
                    )
                    onDispose {
                        active.value = false
                        InAppLogger.info("Player", "Surface detached runtime=${this@RenderPlayerRuntimeUi.hashCode()}")
                    }
                }
                // Genres/country come from metadata that can load after first composition, so
                // the resolution re-runs while the source is still loading; once playback has
                // loaded the engine is frozen, because a late metadata update must never
                // restart a playing stream.
                val resolvedAutoEngineState =
                    remember(playbackKey.copy(playbackEngine = null)) { mutableStateOf<AndroidPlaybackEngine?>(null) }
                if (!initialLoadCompleted || resolvedAutoEngineState.value == null) {
                    resolvedAutoEngineState.value = resolveAutoPlaybackEngine(
                        playbackEngineSetting = playerSettingsUiState.androidPlaybackEngine,
                        videoId = activeVideoId,
                        streamFilename = activeTorrentFilename ?: activeStreamFilename,
                        streamName = activeStreamTitle,
                        streamDescription = activeStreamSubtitle,
                        contentTitle = title,
                        genres = playerMeta?.genres.orEmpty(),
                        country = playerMeta?.country,
                        animeEnhancementEnabled = playerSettingsUiState.androidAnimeUpscaleEnabled || playerSettingsUiState.androidAnimeLineSharpenEnabled,
                    )
                }
                val resolvedAutoEngine = resolvedAutoEngineState.value
                // Source-scoped reset is owned by resetIdentityStateIfNeeded(), outside
                // key(playbackKey). Resetting it here on engine reattachment would erase
                // a deliberate engine switch and re-arm failover on the same source.
                PlatformPlayerSurface(
                    sourceUrl = playerSurfaceSourceUrl,
                    sourceAudioUrl = activeSourceAudioUrl,
                    sourceHeaders = activeSourceHeaders,
                    sourceResponseHeaders = activeSourceResponseHeaders,
                    externalSubtitles = externalSubtitles,
                    streamType = activeStreamType,
                    // Rendering uses the already measured viewport, never an overlay's
                    // intrinsic size. Safe-area/toolbar/subtitle padding belongs to siblings.
                    modifier = Modifier.matchParentSize(),
                    playWhenReady = shouldPlay,
                    initialPositionMs = activeInitialPositionMs.takeIf { it > 0L },
                    initialPositionRequestKey = initialPositionRequestKey,
                    resizeMode = resizeMode,
                    playbackEngine = playbackEngineOverride ?: resolvedAutoEngine,
                    animeContent = isAnimePlayback,
                    discPlaybackEnabled = !isLiveTvPlayback,
                    liveStream = isLiveTvPlayback,
                    onInitialPositionHandled = { key, handled ->
                        if (active.value && playbackKey == activePlaybackKey && key == currentInitialPositionRequestKey()) {
                            initialSeekApplied = handled
                        }
                    },
                    onControllerReady = { controller ->
                        if (active.value && playbackKey == activePlaybackKey) {
                            playerController = controller
                            playerControllerSourceUrl = playerSurfaceSourceUrl
                        }
                    },
                    onSnapshot = { snapshot ->
                        if (!active.value || !updatePlaybackSnapshot(snapshot, playbackKey)) return@PlatformPlayerSurface
                        viewingRecorder?.sample(snapshot, isScrubbingTimeline || scrubbingPositionMs != null)
                        checkAutoSubtitleRewindWatermark(snapshot.positionMs)
                        refreshAudioTracksIfChanged()
                        if (!snapshot.isLoading && !snapshot.isOpening && (snapshot.isPlaying || snapshot.positionMs > 0L)) initialLoadCompleted = true
                        if (snapshot.isPlaying && !snapshot.isLoading) UsenetPlayback.onFirstFrame(activeSourceUrl)
                        if (snapshot.isEnded) {
                            shouldPlay = false
                            controlsVisible = !playerControlsLocked
                        }
                    },
                    onError = { message ->
                        if (!active.value || playbackKey != activePlaybackKey) return@PlatformPlayerSurface
                        // Android local surfaces own the one engine fallback for this source.
                        val localPlayback = activeSourceUrl.startsWith("file:",true) ||
                            activeSourceUrl.startsWith("content:",true) || activeSourceUrl.startsWith("/")
                        if (!localPlayback && message != null && tryRefreshExpiredLinkAfterError(message)) {
                            return@PlatformPlayerSurface
                        }
                        if (!localPlayback && message != null && tryNextUsenetReleaseAfterError(message)) return@PlatformPlayerSurface
                        // A decoder failure needs another engine, not another provider URL.
                        if (!localPlayback && message != null && maybeFailoverPlaybackEngine(resolvedAutoEngine, message)) {
                            return@PlatformPlayerSurface
                        }
                        if (!localPlayback && message != null && tryFallbackToNextSourceAfterError(message)) {
                            return@PlatformPlayerSurface
                        }
                        errorMessage = message
                        if (message != null) {
                            scrubbingPositionMs = null
                            controlsVisible = !playerControlsLocked
                            removeFailedStreamFromCache()
                        }
                    },
                )
            }
        }

        val introKey = listOf(parentMetaId,activeSeasonNumber,activeEpisodeNumber,
            if (isEpisode || parentMetaId.isNotBlank()) null else activeVideoId).joinToString("|")
        PlayerTitleIntroduction(
            identity = introKey, settings = playerSettingsUiState.titleIntro,
            enabled = playerSettingsUiState.pauseOverlayEnabled && !isLiveTvPlayback,
            playing = playbackSnapshot.isPlaying && !playbackSnapshot.isLoading,
            unobstructed = !isMiniPresentation && !isInPip && !controlsVisible && !isAnyOverlayVisible && errorMessage == null,
            title = title, logo = logo, season = activeSeasonNumber, episode = activeEpisodeNumber,
            episodeTitle = activeEpisodeTitle, year = (playerMeta ?: metaUiState.meta?.takeIf { it.id == parentMetaId })?.releaseInfo,
            safe = horizontalSafePadding,
        )
        if (!isMiniPresentation) {
        RenderPlayerControls(isEpisode = isEpisode)
        RenderPlaybackOverlays(
            runtime = runtime,
            currentGestureFeedback = currentGestureFeedback,
            p2pInitialLoadingMessage = p2pInitialLoadingMessage,
            p2pInitialLoadingProgress = p2pInitialLoadingProgress,
            showP2pRebufferStats = showP2pRebufferStats,
            p2pRebufferMessage = p2pRebufferMessage,
            p2pRebufferProgress = p2pRebufferProgress,
        )
        SubtitleSyncByEarCard(
            visible = showSubtitleSyncByEar,
            subtitleDelayMs = subtitleDelayMs,
            heardCaptured = subtitleSyncHeardPositionMs != null,
            sawCaptured = subtitleSyncSawPositionMs != null,
            onHeard = { captureSubtitleSyncHeard() },
            onSaw = { captureSubtitleSyncSaw() },
            onClose = { closeSubtitleSyncByEar() },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 16.dp, start = horizontalSafePadding, end = horizontalSafePadding),
        )
        RenderPlayerModals()
        RenderParty(
            runtime = runtime,
            panelWidth = partyPanelWidth,
            modal = !dockPartyPanel,
            panelVisible = showPartyPanel && !isInPip,
        )
        }
    }
    }
}

@Composable
private fun p2pConnectingPhaseLabel(phase: String): String = when (phase) {
    "add_magnet" -> org.jetbrains.compose.resources.stringResource(
        nuvio.composeapp.generated.resources.Res.string.player_torrent_fetching_metadata,
    )
    "prepare_stream", "attach_route" -> org.jetbrains.compose.resources.stringResource(
        nuvio.composeapp.generated.resources.Res.string.player_torrent_preparing_stream,
    )
    else -> org.jetbrains.compose.resources.stringResource(
        nuvio.composeapp.generated.resources.Res.string.player_torrent_starting_engine,
    )
}

private val PlayerScreenRuntime.activeAddonLogo: String?
    get() = addonsUiState.addons.firstNotNullOfOrNull { addon ->
        addon.manifest?.takeIf { addon.streamAddonInstanceId(it.id) == activeProviderAddonId }?.logoUrl
    }

private fun PlayerScreenRuntime.currentInitialPositionRequestKey(): String? {
    val positionMs = activeInitialPositionMs.takeIf { it > 0L } ?: return null
    return "$activePlaybackIdentity:${activeVideoId.orEmpty()}:$positionMs"
}

@Composable
private fun PlayerScreenRuntime.RenderPlayerControls(isEpisode: Boolean) {
    val warningIdentity = parentalGuidePlaybackIdentity
    val isInPip = rememberIsInPictureInPicture()
    val seekPreview = rememberSeekPreviewController(
        url = activePlaybackSourceUrl?.takeIf {
            playerSettingsUiState.seekPreviewEnabled &&
                !isLiveTvPlayback &&
                activeTorrentInfoHash == null
        },
        headers = activeSourceHeaders,
    )
    val seekPreviewHasDuration by remember(seekPreview) { derivedStateOf { playbackSnapshot.durationMs > 0L } }
    LaunchedEffect(seekPreview, seekPreviewHasDuration) {
        if (seekPreviewHasDuration) seekPreview?.warmUpFeed(playbackSnapshot.positionMs, playbackSnapshot.durationMs)
    }
    LaunchedEffect(seekPreview, playbackSnapshot.isLoading) {
        seekPreview?.playbackBuffering = playbackSnapshot.isLoading
    }
    val userRatingTarget = currentUserRatingTarget()
    val canRate = rememberCanRate(userRatingTarget)
    val userRating = rememberUserRating(userRatingTarget.takeIf { canRate })
    val liveTvEpgNowMillis = rememberLiveTvEpgNowMillis()
    LaunchedEffect(isLiveTvPlayback) {
        if (isLiveTvPlayback) LiveTvRepository.ensureChannelsLoaded()
    }
    val liveTvEpgState by LiveTvRepository.uiState.collectAsStateWithLifecycle()
    val liveTvNowProgramTitle = if (isLiveTvPlayback) {
        activeVideoId?.let { channelId -> liveTvEpgState.epgPrograms[channelId] }
            ?.currentProgram(liveTvEpgNowMillis)
            ?.title
    } else {
        null
    }
    val partyState by PartyRepository.state.collectAsStateWithLifecycle()
    val partyActive = partyState.party != null
    val playerBadges = rememberPlayerBadges()
    val enhancedSettings by remember {
        NuvioEnhancedSettingsRepository.ensureLoaded()
        NuvioEnhancedSettingsRepository.uiState
    }.collectAsStateWithLifecycle()
        PlayerRecommendationsDialog(
            visible = showManualRecommendations,
            items = movieRecommendationCandidates,
            onOpen = { preview ->
                showManualRecommendations = false
                flushWatchProgress()
                args.onOpenMetaDetails?.invoke(preview)
            },
            onDismiss = { showManualRecommendations = false },
        )
    AnimatedVisibility(
        visible = (controlsVisible || showParentalGuide) && !playerControlsLocked && !isInPip,
        enter = fadeIn(),
        exit = fadeOut(),
    ) {
        @OptIn(ExperimentalAnimationApi::class)
        val controlsFadingOut = transition.targetState == EnterExitState.PostExit
        val shownBeforeExit = remember { booleanArrayOf(controlsVisible) }
        if (!controlsFadingOut) shownBeforeExit[0] = controlsVisible
        val displayedPositionMs = scrubbingPositionMs ?: playbackSnapshot.positionMs
        val orientationToggleSupported = rememberPlayerOrientationToggleSupported()
        val portraitPlayback by PlayerOrientationPreference.portrait.collectAsStateWithLifecycle()
        val pipAvailable = isIos && enhancedSettings.pictureInPictureEnabled && playerSettingsUiState.miniPlayerEnabled &&
            playerController?.isPictureInPictureSupported() == true
        // Live TV channel artwork is not a title logo; retain the program title text instead.
        val playerTitleLogo = if (isLiveTvPlayback) null else logo
        val showPlayerTitleLogo = playerSettingsUiState.showPlayerTitleLogo && !isLiveTvPlayback
        // Read-only measurement on controls/resize changes; never change the native video surface.
        val nativeGeometry by produceState<PlayerVideoOutputGeometry?>(
            initialValue = null,
            playerController, resizeMode, videoZoom, portraitPlayback,
            playbackSnapshot.videoWidth, playbackSnapshot.videoHeight,
            playerSettingsUiState.playerTitleAtTop, controlsVisible,
        ) {
            value = null
            val controller = playerController
            if (controller != null && controlsVisible && playerSettingsUiState.playerTitleAtTop) {
                // Let the layout settle after rotation or resize before accepting readback.
                repeat(3) {
                    delay(if (it == 0) 32L else 160L)
                    controller.readVideoOutputGeometry { measurement ->
                        launch { if (measurement != null) value = measurement }
                    }
                }
            }
        }
        PlayerControlsShell(
            manualVideoZoom = videoZoom,
            titleAtTop = playerSettingsUiState.playerTitleAtTop,
            titleVideoGeometry = nativeGeometry,
            titleVideoEngine = playerController?.playbackEngine,
            bottomActions = {
        PlayerFeatureActions(
            nightModeVisible = false, // Routed through the shared customizable toolbar, including fold mode.
            nightModeEnabled = playerSettingsUiState.nightModeEnabled,
            nightModeSupported = playerController?.supportsNightMode == true &&
                !playerSettingsUiState.androidAudioPassthroughEnabled && !playerSettingsUiState.tunnelingEnabled,
            glassEnabled = playerSettingsUiState.playerControlGlassEnabled,
            onNightModeToggle = { PlayerSettingsRepository.setNightModeEnabled(!playerSettingsUiState.nightModeEnabled) },
            recommendationsVisible = isMoviePlayback && playerSettingsUiState.movieRecommendationsEnabled,
            onRecommendations = { showManualRecommendations = true },
        )
            },
            title = title,
            titleLogo = playerTitleLogo,
            showTitleLogo = showPlayerTitleLogo,
            streamTitle = activeStreamTitle,
            providerName = liveTvNowProgramTitle?.let { programTitle -> "$activeProviderName · $programTitle" } ?: activeProviderName,
            seasonNumber = activeSeasonNumber,
            episodeNumber = activeEpisodeNumber,
            episodeTitle = activeEpisodeTitle,
            playbackSnapshot = playbackSnapshot,
            displayedPositionMs = displayedPositionMs,
            randomNextEpisodeMode = randomNextEpisodeMode,
            onRandomNextEpisodeModeToggle = if (isSeries && enhancedSettings.randomNextEpisodeEnabled) {
                { randomNextEpisodeMode = !randomNextEpisodeMode }
            } else null,
            metrics = metrics,
            resizeMode = resizeMode,
            isLocked = playerControlsLocked,
            useLegacyLayout = playerSettingsUiState.useLegacyPlayerLayout,
            showRemainingTime = showRemainingTime,
            onRuntimeClick = { showRemainingTime = !showRemainingTime },
            releaseInfo = metaUiState.meta?.takeIf { it.id == parentMetaId }?.releaseInfo,
            badges = playerBadges,
            hideDetails = activeSkipInterval != null && !skipIntervalDismissed,
            onNextEpisodeClick = if (
                (nextEpisodeInfo?.hasAired == true && !nextEpisodeAutoPlaySearching && nextEpisodeAutoPlayCountdown == null) ||
                (isEpisode && enhancedSettings.nextEpisodeButtonEnabled && nextEpisodeInfo != null)
            ) {
                {
                    if (!partyBlocksControl()) playNextEpisode()
                }
            } else null,
            onInteraction = { controlsActivityTick += 1 },
            showPlaybackControls = !showSubtitleModal && (if (controlsFadingOut) shownBeforeExit[0] else controlsVisible),
            onLockToggle = {
                if (playerControlsLocked) unlockPlayerControls() else lockPlayerControls()
            },
            onBack = {
                if (!playerSettingsUiState.miniPlayerEnabled || !handOffToMiniPlayer()) flushWatchProgress()
                args.onBack()
            },
            onPartyClick = if (PartyRepository.available.collectAsStateWithLifecycle().value) {
                { openPartyPanel() }
            } else {
                null
            },
            partyActive = partyActive,
            onTogglePlayback = { togglePlayback() },
            onSeekBack = { seekBy(-skipStepMs(PlayerSeekDirection.Backward)) },
            onSeekForward = { seekBy(skipStepMs(PlayerSeekDirection.Forward)) },
            skipBackwardSeconds = playerSettingsUiState.skipBackwardSeconds,
            skipForwardSeconds = playerSettingsUiState.skipForwardSeconds,
            showSkipButtons = playerSettingsUiState.showSkipButtons,
            onResizeModeClick = { cycleResizeMode() },
            onSpeedClick = if (!isLiveTvPlayback) {
                {
                    showSpeedPanel = !showSpeedPanel
                    controlsActivityTick += 1
                }
            } else null,
            speedPickerVisible = showSpeedPanel,
            onSpeedSelected = { speed ->
                setPlaybackSpeedFromPicker(speed)
                showSpeedPanel = false
                controlsActivityTick += 1
            },
            onSpeedPickerDismiss = {
                showSpeedPanel = false
                controlsActivityTick += 1
            },
            onSubtitleClick = if (!isLiveTvPlayback) {
                {
                    refreshTracks()
                    showSubtitleModal = true
                }
            } else null,
            onAudioClick = {
                refreshTracks()
                showAudioModal = true
            },
            onCastClick = if (playbackSnapshot.castAvailable || playbackSnapshot.castDeviceName != null) {
                { playerController?.showCastDialog() }
            } else null,
            isCasting = playbackSnapshot.castDeviceName != null,
            onPictureInPictureClick = when {
                pipAvailable -> {
                    {
                        InAppLogger.info("Player/PiP", "start requested")
                        playerController?.startPictureInPicture()
                        controlsVisible = false
                    }
                }
                !isIos && enhancedSettings.pictureInPictureEnabled && playerSettingsUiState.miniPlayerEnabled && canHandOffToMiniPlayer() -> {
                    {
                        InAppLogger.info("Player/MiniPlayer", "minimize requested")
                        if (handOffToMiniPlayer()) args.onBack()
                    }
                }
                else -> null
            },
            onOrientationToggleClick = if (orientationToggleSupported) {
                {
                    PlayerOrientationPreference.toggle()
                    controlsActivityTick += 1
                }
            } else null,
            isPortraitPlayback = portraitPlayback,
            onInfoClick = {
                val selectedQuality = playerQualityState.selectedVariantFor(selectedPlayerQualityId)
                InAppLogger.info(
                    "Player/Info",
                    "open playback info selectedQuality=${selectedQuality?.qualityName ?: "source"} " +
                        "actual=${playbackSnapshot.videoWidth ?: 0}x${playbackSnapshot.videoHeight ?: 0} " +
                        "mediaInfoChars=${playbackSnapshot.mediaInfoJson.length} " +
                        "source=${InAppLogger.redactUrl(activePlaybackSourceUrl ?: activeSourceUrl)}",
                )
                showStreamInfoModal = true
            },
            onRateClick = if (canRate) {
                { showUserRatingSheet = true }
            } else null,
            userRating = userRating,
            onVideoSettingsClick = if (isIos || isAnimePlayback || playerController?.playbackEngine in listOf(AndroidPlaybackEngine.ExoPlayer, AndroidPlaybackEngine.VLC)) {
                {
                    showVideoSettingsModal = true
                    controlsVisible = true
                }
            } else {
                null
            },
            onSourcesClick = if (!isLiveTvPlayback && activeVideoId != null) {
                {
                    openSourcesPanel()
                }
            } else null,
            onEpisodesClick = if (isSeries) {
                {
                    openEpisodesPanel()
                }
            } else null,
            onChaptersClick = if (enhancedSettings.showChaptersButton && playbackSnapshot.chapters.isNotEmpty()) {
                {
                    openChaptersPanel()
                }
            } else null,
            onLiveChannelsClick = if (isLiveTvPlayback) {
                {
                    showLiveChannelsPanel = true
                }
            } else null,
            qualityLabel = playerQualityControlLabel(),
            onQualityClick = {
                openQualityPanel()
            },
            onOpenInExternalPlayer = args.onOpenInExternalPlayer
                ?.takeUnless { ServerStreams.isServerSourceId(activeProviderAddonId) }
                ?.let { openExternal ->
                {
                    val loadedSubtitles = addonSubtitles
                        .takeIf { it.isNotEmpty() }
                        ?.map { sub ->
                            SubtitleInput(
                                url = sub.url,
                                name = buildString {
                                    if (!sub.addonName.isNullOrBlank()) append("[${sub.addonName}] ")
                                    append(sub.display)
                                },
                                lang = sub.language,
                            )
                        }
                    PlayerStreamsRepository.pauseSearchForPlayback()
                    openExternal(
                        ExternalPlayerPlaybackRequest(
                            sourceUrl = activeSourceUrl,
                            title = title,
                            streamTitle = activeStreamTitle,
                            sourceHeaders = activeSourceHeaders,
                            resumePositionMs = playbackSnapshot.positionMs,
                            durationMs = playbackSnapshot.durationMs.takeIf { it > 0L },
                            playbackSession = playbackSession,
                            subtitles = loadedSubtitles,
                            season = activeSeasonNumber,
                            episode = activeEpisodeNumber,
                            episodeTitle = activeEpisodeTitle,
                        ),
                    )
                }
            },
            onSubmitIntroClick = if (
                isSeries &&
                playerSettingsUiState.introSubmitEnabled &&
                playerSettingsUiState.introDbApiKey.isNotBlank()
            ) {
                {
                    InAppLogger.info(
                        "Player/SkipIntro",
                        "open submit dialog videoId=${activeVideoId.orEmpty()} s=${activeSeasonNumber ?: 0} " +
                            "e=${activeEpisodeNumber ?: 0} positionMs=$displayedPositionMs",
                    )
                    showSubmitIntroModal = true
                }
            } else {
                null
            },
            onSwitchEngineClick = if (playerController?.playbackEngine != null) {
                { showSwitchEngineConfirm = true }
            } else {
                null
            },
            onCustomizeToolbarClick = {
                showToolbarCustomizer = true
                controlsActivityTick += 1
            },
            onStreamInfoClick = { openStreamInfo() },
            parentalWarnings = parentalWarnings,
            showParentalGuide = showParentalGuide,
            onParentalGuideAnimationComplete = {
                if (parentalGuidePlaybackIdentity == warningIdentity) showParentalGuide = false
            },
            onScrubChange = { positionMs ->
                isScrubbingTimeline = true
                scrubbingPositionMs = positionMs
            },
            onScrubFinished = { positionMs ->
                val clampedMs = clampPlayerSeek(positionMs, playbackSnapshot.durationMs)
                val targetMs = if (isPartyControlLocked) ownSeekTarget(clampedMs) else clampedMs
                if (targetMs == null) {
                    isScrubbingTimeline = false
                    scrubbingPositionMs = null
                } else {
                    finishTimelineScrub(targetMs)
                    playerController?.seekTo(targetMs)
                    scheduleProgressSyncAfterSeek()
                    publishPartyPlayback(positionMs = targetMs)
                }
            },
            horizontalSafePadding = horizontalSafePadding,
            modifier = Modifier.fillMaxSize(),
            seekPreview = seekPreview,
            onTimelineTouchChange = { touching -> isTouchingTimeline = touching },
        )
    }
}

@Composable
private fun BoxScope.RenderPlaybackOverlays(
    runtime: PlayerScreenRuntime,
    currentGestureFeedback: GestureFeedbackState?,
    p2pInitialLoadingMessage: String?,
    p2pInitialLoadingProgress: Float?,
    showP2pRebufferStats: Boolean,
    p2pRebufferMessage: String?,
    p2pRebufferProgress: Float?,
) {
    runtime.run {
        val overlaySnapshot = if (playerControlsLocked && lockedOverlayVisible) {
            playbackSnapshot
        } else {
            Snapshot.withoutReadObservation { playbackSnapshot }
        }
        val snapshotIsLoading by remember(runtime) { derivedStateOf { playbackSnapshot.isLoading } }
        val snapshotDurationMs by remember(runtime) { derivedStateOf { playbackSnapshot.durationMs } }
        val displayedPositionMs = scrubbingPositionMs ?: overlaySnapshot.positionMs
        val openingOverlayVisible = playerSettingsUiState.showLoadingOverlay && !initialLoadCompleted && errorMessage == null
        val showNetworkSpeed = openingOverlayVisible &&
            playerSettingsUiState.showPlayerLoadingStatus &&
            p2pInitialLoadingMessage == null
        val networkSpeedText by produceState<String?>(null, playerController, showNetworkSpeed) {
            value = null
            if (!showNetworkSpeed) return@produceState
            var seenTraffic = false
            while (true) {
                val bytesPerSecond = playerController?.networkSpeedBytesPerSecond()
                if (bytesPerSecond != null && bytesPerSecond > 0L) seenTraffic = true
                value = if (bytesPerSecond != null && seenTraffic) formatNetworkSpeed(bytesPerSecond) else null
                delay(1_000L)
            }
        }
        val overlayEnhancedSettings by remember {
            NuvioEnhancedSettingsRepository.ensureLoaded()
            NuvioEnhancedSettingsRepository.uiState
        }.collectAsStateWithLifecycle()
        PlayerPlaybackOverlays(
            playerControlsLocked = playerControlsLocked,
            useLegacyLayout = playerSettingsUiState.useLegacyPlayerLayout,
            lockedOverlayVisible = lockedOverlayVisible,
            showRemainingTime = showRemainingTime,
            playbackSnapshot = overlaySnapshot,
        displayedPositionMs = displayedPositionMs,
        metrics = metrics,
        horizontalSafePadding = horizontalSafePadding,
        onUnlock = { unlockPlayerControls() },
        showOpeningOverlay = openingOverlayVisible,
        backdropArtwork = if (isLiveTvPlayback) activeLogo?.takeIf(String::isNotBlank) ?: background ?: poster else background ?: poster,
        logo = if (isLiveTvPlayback) activeLogo else logo,
        title = if (isLiveTvPlayback) activeStreamTitle else title,
        onBackWithProgress = {
            exitPlayer()
        },
        openingLoadingMessage = if (playerSettingsUiState.showPlayerLoadingStatus) {
            p2pInitialLoadingMessage ?: playerLoadingStatusMessage(
                showStatus = true,
                controllerReady = playerController != null,
                snapshot = playbackSnapshot,
            )
        } else null,
        openingNetworkSpeed = networkSpeedText,
        p2pInitialLoadingProgress = p2pInitialLoadingProgress,
        showP2pRebufferStats = showP2pRebufferStats,
        p2pRebufferMessage = p2pRebufferMessage,
        p2pRebufferProgress = p2pRebufferProgress,
        currentGestureFeedback = currentGestureFeedback,
        renderedGestureFeedback = renderedGestureFeedback,
        sourceFallbackStatus = sourceFallbackStatus,
        subtitleDelayMs = subtitleDelayMs,
        playerStatusOverlayEnabled = overlayEnhancedSettings.playerStatusOverlayEnabled,
        initialLoadCompleted = initialLoadCompleted,
        pausedOverlayVisible = pausedOverlayVisible && !showSubtitleModal,
        activeSkipInterval = activeSkipInterval,
        skipsToPostCredits = activeSkipInterval?.internalSkipAction(skipIntervals, snapshotDurationMs)?.skipsToPostCredits == true,
        skipIntervalDismissed = skipIntervalDismissed,
        controlsVisible = controlsVisible,
        onSkipInterval = { interval ->
            interval.internalSkipAction(skipIntervals, playbackSnapshot.durationMs)?.let { action ->
                val durationMs = playbackSnapshot.durationMs
                val requestedMs = if (durationMs > 0L) action.targetMs.coerceAtMost(durationMs - 1) else action.targetMs
                val seekMs = if (isPartyControlLocked) ownSeekTarget(requestedMs) else requestedMs
                if (seekMs != null) {
                    InAppLogger.info(
                        "Player/SkipIntro",
                        "skip type=${interval.type} provider=${interval.provider} " +
                            "fromMs=${playbackSnapshot.positionMs} targetMs=$seekMs rawMs=${action.targetMs} " +
                            "postCredits=${action.skipsToPostCredits} " +
                            "startSec=${interval.startTime} endSec=${interval.endTime}",
                    )
                    com.nuvio.app.core.diagnostics.Observability.event("skip-markers", "skip-seek-request",
                        metrics = mapOf("fromMs" to playbackSnapshot.positionMs, "targetMs" to seekMs,
                            "durationMs" to durationMs), correlation = com.nuvio.app.core.diagnostics.Observability.privateId("playback", activeVideoId.orEmpty()))
                    playerController?.seekTo(seekMs)
                    scheduleProgressSyncAfterSeek()
                    publishPartyPlayback(positionMs = seekMs)
                    skipIntervalDismissed = true
                }
            }
        },
        onDismissSkipInterval = {
            activeSkipInterval?.let { interval ->
                InAppLogger.debug(
                    "Player/SkipIntro",
                    "dismiss type=${interval.type} provider=${interval.provider} " +
                        "positionMs=${playbackSnapshot.positionMs}",
                )
            }
            skipIntervalDismissed = true
        },
        sliderEdgePadding = sliderEdgePadding,
        overlayBottomPadding = overlayBottomPadding,
        isSeries = isSeries,
        nextEpisodeInfo = nextEpisodeInfo,
        showNextEpisodeCard = showNextEpisodeCard,
        nextEpisodeAutoPlaySearching = nextEpisodeAutoPlaySearching,
        nextEpisodeAutoPlaySourceName = nextEpisodeAutoPlaySourceName,
        nextEpisodeAutoPlayCountdown = nextEpisodeAutoPlayCountdown,
        blurUnwatchedEpisodes = metaScreenSettingsUiState.blurUnwatchedEpisodes,
        onPlayNextEpisode = {
            if (!partyBlocksControl()) playNextEpisode()
        },
        onDismissNextEpisode = {
            cancelNextEpisodeAutoPlay()
            nextEpisodeCardDismissed = true
            showNextEpisodeCard = false
        },
        movieRecommendations = if (isMoviePlayback && args.onOpenMetaDetails != null) {
            movieRecommendationCandidates
        } else {
            emptyList()
        },
        showMovieRecommendationCard = showMovieRecommendationCard,
        movieRecommendationStage = movieRecommendationStage,
        onOpenMovieRecommendation = { preview ->
            flushWatchProgress()
            args.onOpenMetaDetails?.invoke(preview)
        },
        onBrowseMovieRecommendations = { showManualRecommendations = true },
        onDismissMovieRecommendations = {
            movieRecommendationDismissedStage = PlayerNextEpisodeRules.movieRecommendationStage(
                positionMs = playbackSnapshot.positionMs,
                durationMs = playbackSnapshot.durationMs,
                isEnded = playbackSnapshot.isEnded,
            )
            showMovieRecommendationCard = false
        },
        errorMessage = errorMessage,
            onDismissError = {
                exitPlayer()
            },
        )
    }
}

private fun PlayerScreenRuntime.openQualityPanel() {
    InAppLogger.info(
        "Player/Quality",
        "open quality panel selected=${selectedPlayerQualityId ?: "auto"} " +
            "variants=${playerQualityState.variants.size} loading=${playerQualityState.isLoading} " +
            "actual=${playbackSnapshot.videoWidth ?: 0}x${playbackSnapshot.videoHeight ?: 0}",
    )
    showQualityPanel = true
    showSourcesPanel = false
    showEpisodesPanel = false
    controlsVisible = false
}

private fun PlayerScreenRuntime.playerQualityControlLabel(): String = actualPlayingQualityLabel(
    width = playbackSnapshot.videoWidth,
    height = playbackSnapshot.videoHeight,
    adaptive = selectedPlayerQualityId.isNullOrBlank() || selectedPlayerQualityId == PlayerQualityAutoId,
    selectable = playerQualityState.hasSelectableQualities,
)

private fun PlayerScreenRuntime.currentQualityPanelResolutionLabel(): String? {
    playbackResolutionLabel(forButton = false)?.let { return it }
    return playerQualityState.labelFor(selectedPlayerQualityId, forButton = false)
}

private fun PlayerScreenRuntime.playbackResolutionLabel(forButton: Boolean): String? =
    playerQualityNameForResolution(
        width = playbackSnapshot.videoWidth,
        height = playbackSnapshot.videoHeight,
        forButton = forButton,
    )

@Composable
private fun PlayerScreenRuntime.RenderPlayerModals() {
    // Hidden panels must not subscribe the entire player to progressive source updates.
    val sourceStreamsState = if (showSourcesPanel) PlayerStreamsRepository.sourceState.collectAsStateWithLifecycle().value
        else com.nuvio.app.features.streams.StreamsUiState()
    val episodeStreamsRepoState = if (showEpisodesPanel) PlayerStreamsRepository.episodeStreamsState.collectAsStateWithLifecycle().value
        else com.nuvio.app.features.streams.StreamsUiState()
    val episodeProgress = if (showEpisodesPanel) remember(watchProgressUiState, parentMetaId) {
        watchProgressUiState.byVideoIdForContent(parentMetaId)
    } else emptyMap()

    val displayedPositionMs = if (showChaptersPanel || showSubmitIntroModal) {
        scrubbingPositionMs ?: playbackSnapshot.positionMs
    } else {
        Snapshot.withoutReadObservation { scrubbingPositionMs ?: playbackSnapshot.positionMs }
    }
    val snapshotChapters by remember(this) { derivedStateOf { playbackSnapshot.chapters } }
    val snapshotMediaInfoJson by remember(this) { derivedStateOf { playbackSnapshot.mediaInfoJson } }
    PlayerScreenModalHosts(
        pendingP2pSwitch = pendingP2pSwitch,
        onPendingP2pSwitchChanged = { pendingP2pSwitch = it },
        onP2pEpisodeStreamSelected = { stream, episode, isAutoPlay ->
            switchToP2pEpisodeStream(stream, episode, isAutoPlay)
        },
        onP2pSourceStreamSelected = { stream -> switchToP2pSourceStream(stream) },
        onNextEpisodeAutoPlaySearchingChanged = { nextEpisodeAutoPlaySearching = it },
        onNextEpisodeAutoPlayCountdownChanged = { nextEpisodeAutoPlayCountdown = it },
        onNextEpisodeAutoPlaySourceNameChanged = { nextEpisodeAutoPlaySourceName = it },
        showAudioModal = showAudioModal,
        audioTracks = serverAudioTracks.ifEmpty { audioTracks },
        selectedAudioIndex = serverAudioTracks.firstOrNull { it.isSelected }?.index ?: selectedAudioIndex,
        onAudioTrackSelected = { index ->
            if (serverAudioTracks.isNotEmpty()) {
                selectServerAudioTrack(index)
            } else {
                selectedAudioIndex = index
                persistAudioPreference(audioTracks.firstOrNull { it.index == index })
                playerController?.selectAudioTrack(index)
            }
            scope.launch {
                kotlinx.coroutines.delay(200)
                showAudioModal = false
            }
        },
        onAudioModalDismissed = { showAudioModal = false },
        showAudioDelay = playerController?.supportsAudioDelay == true,
        supportsAssStyleCustomization = playerController?.supportsAssStyleCustomization == true,
        audioDelayMs = audioDelayMs,
        onAudioDelayChanged = { delayMs -> setAudioDelay(delayMs) },
        showAudioAmplification = playerController?.supportsAudioAmplification == true,
        audioAmplificationDb = audioAmplificationDb,
        keepAudioAmplification = playerSettingsUiState.persistAudioAmplification,
        onAudioAmplificationChanged = { db -> setAudioAmplification(db) },
        onKeepAudioAmplificationChanged = { keep -> setKeepAudioAmplification(keep) },
        showCenterMix = centerMixAvailable,
        centerMixLevelDb = centerMixLevelDb,
        onCenterMixLevelChanged = { db -> setCenterMixLevel(db) },
        showNightMode = playerSettingsUiState.nightModeButtonEnabled && playerController?.supportsNightMode == true,
        nightMode = playerSettingsUiState.effectiveNightMode,
        onNightModeChanged = { mode -> setNightMode(mode) },
        showSubtitleModal = showSubtitleModal,
        subtitleTracks = serverSubtitleTracks.ifEmpty { subtitleTracks },
        selectedSubtitleIndex = if (serverSubtitleTracks.isEmpty()) {
            selectedSubtitleIndex
        } else {
            serverSubtitleTracks.firstOrNull { it.isSelected }?.index ?: -1
        },
        addonSubtitles = visibleAddonSubtitles,
        selectedAddonSubtitleId = selectedAddonSubtitleId,
        isLoadingAddonSubtitles = isLoadingAddonSubtitles,
        subtitleStyle = activeSubtitleStyle,
        subtitleDelayMs = subtitleDelayMs,
        selectedAddonSubtitle = selectedAddonSubtitle,
        subtitleAutoSyncState = subtitleAutoSyncState,
        onBuiltInSubtitleTrackSelected = { index ->
            clearAutoSubtitleState()
            if (serverSubtitleTracks.isNotEmpty() && index >= 0) {
                selectServerSubtitleTrack(index)
            } else {
                val wasCustom = useCustomSubtitles
                isUserExplicitSubtitleSelection = true
                preferredSubtitleSelectionApplied = true
                selectedSubtitleIndex = index
                selectedAddonSubtitleId = null
                useCustomSubtitles = false
                persistInternalSubtitlePreference(subtitleTracks.firstOrNull { it.index == index })
                if (wasCustom) {
                    playerController?.clearExternalSubtitleAndSelect(index)
                } else {
                    playerController?.selectSubtitleTrack(index)
                }
                if (hasBurnedInServerSubtitle) clearServerSubtitleTrack()
            }
        },
        onAddonSubtitleSelected = { addon ->
            clearAutoSubtitleState()
            isUserExplicitSubtitleSelection = true
            selectedAddonSubtitleId = addon.selectionKey
            selectedSubtitleIndex = -1
            useCustomSubtitles = true
            preferredSubtitleSelectionApplied = true
            subtitleAutoSyncState = SubtitleAutoSyncUiState()
            attachRuntimeAddonSubtitle(addon, AddonSubtitleAttachment.Selected)
            if (hasBurnedInServerSubtitle) clearServerSubtitleTrack()
        },
        onFetchAddonSubtitles = { internetSubtitleRefresh++; fetchAddonSubtitlesForActiveItem() },
        onSubtitleStyleChanged = { style ->
            if (isAssSubtitleStyleActive) {
                PlayerSettingsRepository.setAssSubtitleStyle(style)
            } else {
                PlayerSettingsRepository.setSubtitleStyle(style)
            }
        },
        onSubtitleDelayChanged = { delayMs -> setSubtitleDelay(delayMs) },
        onSubtitleDelayReset = { setSubtitleDelay(0) },
        onSyncByEarClick = { openSubtitleSyncByEar() },
        onAutoSyncCapture = { captureSubtitleAutoSyncTime() },
        onAutoSyncCueSelected = { cue -> applySubtitleAutoSyncCue(cue) },
        onAutoSyncReload = { loadSubtitleAutoSyncCues(force = true) },
        onSubtitleModalDismissed = { showSubtitleModal = false },
        showVideoSettingsModal = showVideoSettingsModal,
        playerSettings = playerSettingsUiState,
        onVideoSettingsChanged = {
            playerController?.configureIosVideoOutput(PlayerSettingsRepository.uiState.value)
        },
        animeEnhancementStatus = playbackSnapshot.animeEnhancement,
        onVideoSettingsModalDismissed = { showVideoSettingsModal = false },
        showSourcesPanel = showSourcesPanel,
        sourceStreamsState = sourceStreamsState,
        contentTitle = title,
        activeEpisodeTitle = activeEpisodeTitle,
        currentStream = PlayerCurrentStream(
            url = activeSourceUrl,
            name = activeStreamTitle,
            description = activeStreamSubtitle,
            addonId = activeProviderAddonId,
            infoHash = activeStream?.p2pInfoHash ?: activeTorrentInfoHash,
            fileIdx = activeStream?.p2pFileIdx ?: activeTorrentFileIdx,
            filename = activeSourceFilename,
        ),
        showQualityPanel = showQualityPanel,
        playerQualityState = playerQualityState,
        selectedPlayerQualityId = selectedPlayerQualityId,
        currentQualityLabel = currentQualityPanelResolutionLabel(),
        selectedQualityVariant = playerQualityState.selectedVariantFor(selectedPlayerQualityId),
        selectedQualityIsAuto = selectedPlayerQualityId == null && playerQualityState.hasSelectableQualities,
        onPlayerQualitySelected = { qualityId -> selectPlayerQuality(qualityId) },
        onQualityPanelDismissed = {
            showQualityPanel = false
            controlsVisible = true
        },
        onSourceFilterSelected = PlayerStreamsRepository::selectSourceFilter,
        onSourceStreamSelected = { stream -> switchToSource(stream) },
        onReloadSources = {
            val vid = sourcePanelVideoId()
            if (vid != null) {
                PlayerStreamsRepository.loadSources(
                    type = contentType ?: parentMetaType,
                    parentMetaId = parentMetaId,
                    videoId = vid,
                    parentMetaType = parentMetaType,
                    season = activeSeasonNumber,
                    episode = activeEpisodeNumber,
                    searchTitle = playerMeta?.name ?: title,
                    forceRefresh = true,
                )
            }
        },
        onSourcesPanelDismissed = {
            showSourcesPanel = false
            PlayerStreamsRepository.stopSourcesLoading()
            controlsVisible = true
        },
        showLiveChannelsPanel = showLiveChannelsPanel,
        liveTvChannels = liveTvUiState.channels,
        activeLiveChannelId = activeVideoId,
        onLiveChannelSelected = { channel -> switchToLiveChannel(channel) },
        onLiveChannelsPanelDismissed = {
            showLiveChannelsPanel = false
            controlsVisible = true
        },
        isSeries = isSeries,
        showEpisodesPanel = showEpisodesPanel,
        allEpisodes = playerMetaVideos,
        parentMetaType = parentMetaType,
        parentMetaId = parentMetaId,
        activeSeasonNumber = activeSeasonNumber,
        activeEpisodeNumber = activeEpisodeNumber,
        watchProgressByVideoId = episodeProgress,
        watchedKeys = watchedUiState.watchedKeys,
        blurUnwatchedEpisodes = metaScreenSettingsUiState.blurUnwatchedEpisodes,
        episodeStreamsPanelState = episodeStreamsPanelState,
        episodeStreamsRepoState = episodeStreamsRepoState,
        onEpisodeSelectedForDownload = { episode ->
            val localEp = LocalEpisodePlaylistRegistry.findEpisode(
                parentMetaId = parentMetaId,
                activeSourceUrl = activeSourceUrl,
                videoId = episode.id,
                season = episode.season,
                episode = episode.episode,
            )
            if (localEp != null) {
                switchToLocalPlaylistEpisode(localEp, episode)
                true
            } else {
                selectDownloadedEpisodeForPlayback(
                    parentMetaId = parentMetaId,
                    episode = episode,
                    onDownloadedEpisodeSelected = { item, video -> switchToDownloadedEpisode(item, video) },
                )
            }
        },
        onEpisodeStreamsRequested = { episode ->
            PlayerStreamsRepository.loadEpisodeStreams(
                type = contentType ?: parentMetaType,
                parentMetaId = parentMetaId,
                videoId = episode.id,
                parentMetaType = parentMetaType,
                season = episode.season,
                episode = episode.episode,
                searchTitle = playerMeta?.name ?: title,
            )
            episodeStreamsPanelState = EpisodeStreamsPanelState(showStreams = true, selectedEpisode = episode)
        },
        onEpisodeStreamFilterSelected = PlayerStreamsRepository::selectEpisodeStreamsFilter,
        onEpisodeStreamSelected = { stream, episode ->
            switchToEpisodeStream(
                stream,
                episode,
                saveForReuse = stream != PartyRepository.sharedStream.value?.toStreamItem(),
            )
        },
        onBackToEpisodes = {
            episodeStreamsPanelState = EpisodeStreamsPanelState()
            PlayerStreamsRepository.clearEpisodeStreams()
        },
        onReloadEpisodeStreams = {
            val episode = episodeStreamsPanelState.selectedEpisode
            if (episode != null) {
                PlayerStreamsRepository.loadEpisodeStreams(
                    type = contentType ?: parentMetaType,
                    parentMetaId = parentMetaId,
                    videoId = episode.id,
                    parentMetaType = parentMetaType,
                    season = episode.season,
                    episode = episode.episode,
                    searchTitle = playerMeta?.name ?: title,
                    forceRefresh = true,
                )
            }
        },
        onEpisodesPanelDismissed = {
            showEpisodesPanel = false
            episodeStreamsPanelState = EpisodeStreamsPanelState()
            PlayerStreamsRepository.clearEpisodeStreams()
            controlsVisible = true
        },
        showChaptersPanel = showChaptersPanel,
        chapters = snapshotChapters,
        onChapterSelected = { chapter ->
            val targetMs = chapter.startMs.coerceAtLeast(0L)
            finishTimelineScrub(targetMs)
            playerController?.seekTo(targetMs)
            scheduleProgressSyncAfterSeek()
            showChaptersPanel = false
            controlsVisible = true
        },
        onChaptersPanelDismissed = {
            showChaptersPanel = false
            controlsVisible = true
        },
        showSubmitIntroModal = showSubmitIntroModal,
        activeVideoId = activeVideoId,
        metaUiState = metaUiState,
        displayedPositionMs = displayedPositionMs,
        submitIntroSegmentType = submitIntroSegmentType,
        onSubmitIntroSegmentTypeChanged = { submitIntroSegmentType = it },
        submitIntroStartTimeStr = submitIntroStartTimeStr,
        onSubmitIntroStartTimeChanged = { submitIntroStartTimeStr = it },
        submitIntroEndTimeStr = submitIntroEndTimeStr,
        onSubmitIntroEndTimeChanged = { submitIntroEndTimeStr = it },
        onSubmitIntroDismissed = { showSubmitIntroModal = false },
        onSubmitIntroSuccess = {
            InAppLogger.info(
                "Player/SkipIntro",
                "submit success videoId=${activeVideoId.orEmpty()} s=${activeSeasonNumber ?: 0} " +
                    "e=${activeEpisodeNumber ?: 0} type=$submitIntroSegmentType " +
                    "start=$submitIntroStartTimeStr end=$submitIntroEndTimeStr",
            )
            submitIntroStartTimeStr = "00:00"
            submitIntroEndTimeStr = "00:00"
            submitIntroSegmentType = "intro"
            showSubmitIntroModal = false
        },
        showStreamInfoModal = showStreamInfoModal,
        mediaInfoJson = snapshotMediaInfoJson,
        onStreamInfoModalDismissed = { showStreamInfoModal = false },
        onPrepareCompatibilityCopy = playerController?.takeIf { it.supportsCompatibilityPreparation }?.let { controller ->
            { mode: CompatibilityPreparationMode ->
                if (!controller.prepareCompatibilityCopy(mode)) com.nuvio.app.core.ui.NuvioToastController.show("Compatibility preparation is already running or unavailable")
            }
        },
        onCancelPreparation = playerController?.takeIf { it.supportsCompatibilityPreparation }?.let { controller ->
            { controller.cancelCompatibilityPreparation(); Unit }
        },
    )

    if (showUserRatingSheet) {
        currentUserRatingTarget()?.let { target ->
            UserRatingPlayerOverlay(
                target = target,
                title = activeEpisodeTitle?.takeIf { target.episode != null && it.isNotBlank() } ?: title,
                subtitle = if (target.episode != null) {
                    listOfNotNull(
                        title,
                        localizedSeasonEpisodeCode(target.season, target.episode),
                    ).joinToString(" · ")
                } else {
                    null
                },
                onDismiss = {
                    showUserRatingSheet = false
                    controlsVisible = true
                },
            )
        }
    }
    StreamInfoOverlay(
        visible = showStreamInfo,
        addonName = activeProviderName,
        addonLogo = activeAddonLogo,
        streamName = activeStreamTitle,
        streamDescription = activeStreamSubtitle,
        playbackEngine = playerController?.playbackEngine,
        serverPlayback = serverPlaybackSummary(),
        mediaInfo = streamMediaInfo,
        audioTrack = audioTracks.firstOrNull { it.index == selectedAudioIndex },
        subtitleTrack = subtitleTracks.firstOrNull { it.index == selectedSubtitleIndex }.takeIf { !useCustomSubtitles },
        addonSubtitle = selectedAddonSubtitle.takeIf { useCustomSubtitles },
        onDismiss = { showStreamInfo = false },
    )
    val switchEngineTarget = playerController?.playbackEngine?.switchTarget
    if (switchEngineTarget != null) {
        NuvioStatusModal(
            isVisible = showSwitchEngineConfirm,
            title = stringResource(Res.string.player_engine_switch_title, switchEngineTarget.label),
            message = stringResource(Res.string.player_engine_switch_message),
            confirmText = stringResource(Res.string.action_switch),
            dismissText = stringResource(Res.string.action_cancel),
            onConfirm = {
                showSwitchEngineConfirm = false
                switchPlaybackEngine()
            },
            onDismiss = { showSwitchEngineConfirm = false },
        )
    }
    val playerSettings by PlayerSettingsRepository.uiState.collectAsStateWithLifecycle()
    val onToolbarCustomizerDismiss = {
        showToolbarCustomizer = false
        controlsVisible = true
        controlsActivityTick += 1
    }
    if (playerSettings.useLegacyPlayerLayout) {
        LegacyPlayerButtonsSidePanel(
            visible = showToolbarCustomizer,
            topLayout = playerSettings.legacyTopButtons,
            bottomLayout = playerSettings.legacyBottomButtons,
            onDismiss = onToolbarCustomizerDismiss,
        )
    } else {
        PlayerToolbarSidePanel(
            visible = showToolbarCustomizer,
            layout = playerSettings.toolbarLayout,
            onLayoutChange = PlayerSettingsRepository::setToolbarLayout,
            onDismiss = onToolbarCustomizerDismiss,
        )
    }
}

/** The movie or episode currently playing, for in-player rating. */
@Composable
private fun PlayerScreenRuntime.currentUserRatingTarget(): TrackingRatingTarget? =
    remember(parentMetaId, contentType, parentMetaType, activeVideoId, activeSeasonNumber, activeEpisodeNumber) {
        if (isLiveTvPlayback) null else currentTrackingMedia().toUserRatingTarget()
    }

private const val MOVIE_RECOMMENDATION_LIMIT = 10

internal val PlayerScreenRuntime.movieRecommendationCandidates: List<MetaPreview>
    get() {
        val watchedKeys = watchedUiState.watchedKeys
        val preferences = com.nuvio.app.features.home.RecommendationPreferencesStore.observe(profileId).value
        val hidden = preferences.reactions.filterValues {
            it.feedback == com.nuvio.app.features.home.RecommendationFeedback.Hidden ||
                it.feedback == com.nuvio.app.features.home.RecommendationFeedback.Watched
        }.keys
        return (playerMoreLikeThis ?: playerMeta?.moreLikeThis).orEmpty()
            .asSequence()
            .filterNot { it.id == parentMetaId }
            .filterNot { WatchingState.isPosterWatched(watchedKeys = watchedKeys, item = it) }
            .filterNot { com.nuvio.app.features.home.recommendationKey(it.type, it.id) in hidden }
            .distinctBy { com.nuvio.app.features.home.recommendationKey(it.type, it.id) }
            .take(MOVIE_RECOMMENDATION_LIMIT)
            .toList()
    }
