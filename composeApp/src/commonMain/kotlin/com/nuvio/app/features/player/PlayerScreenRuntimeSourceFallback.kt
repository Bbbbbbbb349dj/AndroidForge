package com.nuvio.app.features.player

import com.nuvio.app.features.streams.SmartStreamRanking
import com.nuvio.app.features.streams.SmartStreamSettingsRepository
import com.nuvio.app.features.streams.currentSmartDeviceProfile
import co.touchlab.kermit.Logger
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.addons.enabledAddons
import com.nuvio.app.features.debrid.DebridSettingsRepository
import com.nuvio.app.features.debrid.DirectDebridPlayableResult
import com.nuvio.app.features.debrid.DirectDebridPlaybackResolver
import com.nuvio.app.features.streams.StreamAutoPlaySelector
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.usenet.UsenetPlayback
import com.nuvio.app.isIos
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect

private const val SOURCE_FALLBACK_POLL_COUNT = 30
private const val SOURCE_FALLBACK_POLL_INTERVAL_MS = 500L

private val log = Logger.withTag("PlayerSourceFallback")

/**
 * Plays [stream] at [url] in place of the current source. Before playback has started the
 * pending resume position is kept, otherwise playback continues from the current position.
 */
internal fun PlayerScreenRuntime.playReplacementSource(stream: StreamItem, url: String, videoId: String) {
    if (playerSettingsUiState.streamReuseLastLinkEnabled) {
        saveDirectStreamForReuse(stream, url, videoId, activeSeasonNumber, activeEpisodeNumber)
    }
    if (activeSourceUrl == autoSelectedSourceUrl) autoSelectedSourceUrl = url
    if (initialLoadCompleted) {
        activeInitialPositionMs = playbackSnapshot.positionMs.coerceAtLeast(0L)
        activeInitialProgressFraction = null
    }
    flushWatchProgress()
    stopActiveP2pStream()
    // A newer engine session has already replaced it; otherwise the source it played is left.
    UsenetPlayback.release(activeSourceUrl)
    externalSubtitles = stream.externalSubtitles
    activeSourceUrl = url
    activeSourceAudioUrl = null
    activeSourceHeaders = sanitizePlaybackHeaders(stream.behaviorHints.proxyHeaders?.request)
    activeSourceResponseHeaders = sanitizePlaybackResponseHeaders(stream.behaviorHints.proxyHeaders?.response)
    activeStreamType = stream.streamType
    activeSourceIdentityKey = stream.playerSourceIdentityKey() ?: activeSourceIdentityKey
    activeSourceFilename = stream.behaviorHints.filename
    activeStreamTitle = stream.streamLabel
    activeStreamSubtitle = stream.streamSubtitle
    activeStreamFilename = streamPlaybackFilename(stream, url)
    activeProviderName = stream.addonName
    activeProviderAddonId = stream.addonId
    activeStream = stream
    currentStreamBingeGroup = stream.behaviorHints.bingeGroup
    activeSubtitleExtras = SubtitleRequestExtras.from(stream.behaviorHints, url)
    currentStreamFilename = stream.behaviorHints.filename
    currentStreamInfoHash = stream.infoHash
    showSourcesPanel = false
    controlsVisible = true
}

/** Shows [message] as the playback error unless the next matching source is tried instead. */
internal fun PlayerScreenRuntime.showErrorUnlessSourceFallback(message: String?) {
    if (tryNextUsenetReleaseAfterError(message)) return
    if (tryFallbackToNextSourceAfterError(message)) return
    errorMessage = message
    controlsVisible = !playerControlsLocked
}

/**
 * When the engine gave up on the Usenet release playing now, plays the next release of its
 * automatic Usenet fallback, from the current position. It applies to releases the user picked
 * too, and only while Automatic Usenet fallback is on.
 *
 * Returns `true` when a fallback was started and the error must not be shown yet.
 */
internal fun PlayerScreenRuntime.tryNextUsenetReleaseAfterError(message: String?): Boolean {
    if (usenetFallbackJob?.isActive == true) return true
    val failedUrl = activeSourceUrl
    if (!UsenetPlayback.failedForGood(failedUrl)) return false
    val session = usenetFallbackSession?.takeIf { it.ownsPlayback(failedUrl) }
        ?: UsenetPlayback.takeFallback(failedUrl)?.also { usenetFallbackSession = it }
        ?: return false
    if (!session.canFallbackFrom(failedUrl)) return false
    val videoId = activeVideoId ?: return false
    val season = activeSeasonNumber
    val episode = activeEpisodeNumber
    session.playbackFailed()
    errorMessage = null

    usenetFallbackJob = scope.launch {
        val next = session.resolveNext { candidate, attempt ->
            NuvioToastController.show(UsenetPlayback.nextReleaseMessage(attempt, session.lastFailureReason))
            UsenetPlayback.prepare(candidate, season, episode)
        }
        // The user switched source or left meanwhile; that choice wins.
        if (activeSourceUrl != failedUrl || usenetFallbackSession !== session) return@launch
        val url = next?.playableDirectUrl
        if (next == null || url.isNullOrBlank()) {
            errorMessage = UsenetPlayback.exhaustedMessage(session, otherwise = message)
            controlsVisible = !playerControlsLocked
            return@launch
        }
        log.i { "Usenet release failed, falling back to the next release from ${next.addonName}" }
        playReplacementSource(next, url, videoId)
    }
    return true
}

/**
 * When the auto-selected source fails before playback starts, quietly plays the next source that
 * auto source selection would pick, up to the configured number of further sources. It never
 * applies to a source the user picked, and it excludes the engine switch on error.
 *
 * Returns `true` when a fallback was started and the error must not be shown yet.
 */
internal fun PlayerScreenRuntime.tryFallbackToNextSourceAfterError(message: String?): Boolean {
    val settings = playerSettingsUiState
    // Alternative files have no verified timeline mapping after playback has begun.
    // A manual selection/opt-out also wins over a previously queued automatic attempt.
    if (initialLoadCompleted || !settings.streamAutoPlayFallbackOnFailure ||
        settings.streamAutoPlayMode == com.nuvio.app.features.streams.StreamAutoPlayMode.MANUAL) {
        sourceFallbackJob?.cancel()
        sourceFallbackJob = null
        sourceFallbackStatus = null
        return false
    }
    if (sourceFallbackJob?.isActive == true) return true
    val failedUrl = activeSourceUrl
    if (!sourceFallbackAllowed(
            settings.streamAutoPlayFallbackOnFailure, settings.externalPlayerEnabled,
            autoSelectedSourceUrl == failedUrl, failedUrl,
        )) return false
    if (failedUrl.isBlank()) return false
    if (sourceFallbackAttempts >= settings.streamAutoPlayFallbackMaxSources) return false
    val videoId = activeVideoId ?: return false

    activeStream?.playerSourceIdentityKey()?.let(sourceFallbackTriedKeys::add)
    val failedInfoHash = activeStream?.p2pInfoHash ?: currentStreamInfoHash
    val failedAddonId = activeProviderAddonId
    val season = activeSeasonNumber
    val episode = activeEpisodeNumber
    errorMessage = null
    sourceFallbackStatus = "Switching to backup stream…"

    sourceFallbackJob = scope.launch {
        try {
            // Joins the shared source search, so results the stream screen already found are reused.
            PlayerStreamsRepository.loadSources(
                type = contentType ?: parentMetaType,
                parentMetaId = parentMetaId,
                videoId = videoId,
                parentMetaType = parentMetaType,
                season = season,
                episode = episode,
                searchTitle = playerMeta?.name ?: title,
            )
            var polls = 0
            while (sourceFallbackAttempts < playerSettingsUiState.streamAutoPlayFallbackMaxSources) {
                // A manual source/episode change wins, including while no candidate exists.
                if (activeSourceUrl != failedUrl || activeVideoId != videoId) return@launch
                if (initialLoadCompleted || !playerSettingsUiState.streamAutoPlayFallbackOnFailure ||
                    playerSettingsUiState.streamAutoPlayMode == com.nuvio.app.features.streams.StreamAutoPlayMode.MANUAL) {
                    if (!initialLoadCompleted) { errorMessage = message; controlsVisible = !playerControlsLocked }
                    return@launch
                }
                val state = PlayerStreamsRepository.sourceState.value
                val next = nextSourceFallbackCandidate(
                    streams = state.groups.flatMap { it.streams },
                    settings = playerSettingsUiState,
                    triedKeys = sourceFallbackTriedKeys,
                    failedAddonId = failedAddonId,
                    failedInfoHash = failedInfoHash,
                    isEpisode = season != null,
                )
                if (next == null) {
                    // Bail quickly when the shared search finished or produced nothing (~3s),
                    // so errors surface promptly instead of hiding behind 15s of polling.
                    val searchDone = state.emptyStateReason != null ||
                        (!state.isAnyLoading && state.groups.isNotEmpty()) ||
                        (!state.isAnyLoading && state.groups.isEmpty() && polls >= 6)
                    if (searchDone || polls >= SOURCE_FALLBACK_POLL_COUNT) break
                    delay(SOURCE_FALLBACK_POLL_INTERVAL_MS)
                    polls++
                    continue
                }
                next.playerSourceIdentityKey()?.let(sourceFallbackTriedKeys::add)
                sourceFallbackAttempts++

                val playable = if (next.needsUsenetPreparation) {
                    try {
                        UsenetPlayback.prepare(next, season, episode)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // The engine remembered a release that cannot play; the next one is tried.
                        null
                    }
                } else {
                    when (val resolved = DirectDebridPlaybackResolver.resolveToPlayableStream(next, season, episode)) {
                        is DirectDebridPlayableResult.Success -> resolved.stream
                        else -> null
                    }
                }
                if (activeSourceUrl != failedUrl || activeVideoId != videoId) return@launch
                // Resolution may suspend: check opt-out again immediately before replacing playback.
                if (initialLoadCompleted || !playerSettingsUiState.streamAutoPlayFallbackOnFailure ||
                    playerSettingsUiState.streamAutoPlayMode == com.nuvio.app.features.streams.StreamAutoPlayMode.MANUAL) {
                    if (next.needsUsenetPreparation) playable?.playableDirectUrl?.let(UsenetPlayback::release)
                    if (!initialLoadCompleted) { errorMessage = message; controlsVisible = !playerControlsLocked }
                    return@launch
                }
                val url = playable?.playableDirectUrl
                if (playable == null || url.isNullOrBlank() || url == failedUrl) {
                    log.d { "Fallback source from ${next.addonName} has no playable link, trying the next one" }
                    continue
                }
                log.i { "Source failed to start, falling back to ${playable.streamLabel} from ${playable.addonName}" }
                playReplacementSource(playable, url, videoId)
                return@launch
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            log.w { "Source fallback recovery failed: ${e.message}" }
            // Fall through to the error display below instead of dying silently.
        } finally {
            if (currentCoroutineContext().isActive) {
                PlayerStreamsRepository.stopSourcesLoading()
                sourceFallbackStatus = null
            }
        }
        if (activeSourceUrl != failedUrl || activeVideoId != videoId) return@launch
        // The last source that failed may have been saved for reuse.
        removeFailedStreamFromCache()
        errorMessage = message
        controlsVisible = !playerControlsLocked
    }
    return true
}

/**
 * The best stream auto source selection would pick from [streams], leaving out the sources
 * already tried and other copies of the torrent that failed.
 */
internal fun nextSourceFallbackCandidate(
    streams: List<StreamItem>,
    settings: PlayerSettingsUiState,
    triedKeys: Set<String>,
    failedAddonId: String?,
    failedInfoHash: String?,
    installedAddonNames: Set<String> = AddonRepository.uiState.value.addons.enabledAddons().map { it.displayTitle }.toSet() +
        UsenetPlayback.autoPlayAddonNames(),
    debridEnabled: Boolean = DebridSettingsRepository.snapshot().canResolvePlayableLinks,
    activeResolverProviderId: String? = DebridSettingsRepository.snapshot().activeResolverProviderId,
    isEpisode: Boolean = false,
): StreamItem? {
    val untried = streams.filterNot { stream ->
        val key = stream.playerSourceIdentityKey()
        (key != null && key in triedKeys) ||
            (failedInfoHash != null && stream.addonId == failedAddonId &&
                stream.p2pInfoHash.equals(failedInfoHash, ignoreCase = true))
    }
    val smartSettings = SmartStreamSettingsRepository.state.value
    if (smartSettings.autoPlay) {
        return SmartStreamRanking.rankForAutoPlay(
            streams = untried,
            settings = smartSettings,
            device = currentSmartDeviceProfile(),
            debridEnabled = debridEnabled,
            isEpisode = isEpisode,
        ).ranked.firstOrNull()?.stream
    }
    StreamAutoPlaySelector.evaluateAutoPlayStream(
        streams = untried,
        mode = settings.streamAutoPlayMode,
        regexPattern = settings.streamAutoPlayRegex,
        source = settings.streamAutoPlaySource,
        installedAddonNames = installedAddonNames,
        selectedAddons = settings.streamAutoPlaySelectedAddons,
        selectedPlugins = settings.streamAutoPlaySelectedPlugins,
        debridEnabled = debridEnabled,
        activeResolverProviderId = activeResolverProviderId,
    ).readyStreams.firstOrNull()?.let { return it }
    // v1.20: MANUAL mode yields no auto-selection candidates; still pick the best-ranked
    // backup (quality/language/device aware) so error fallback works on default installs.
    return SmartStreamRanking.rankForAutoPlay(
        streams = untried,
        settings = smartSettings,
        device = currentSmartDeviceProfile(),
        debridEnabled = debridEnabled,
        isEpisode = isEpisode,
    ).ranked.firstOrNull()?.stream
}

/**
 * Nuvio Enhanced (v1.20): sustained-stall watchdog. When playback should be running but the
 * position makes no progress for the configured grace period, quietly fall back to the next source.
 */
@Composable
internal fun PlayerScreenRuntime.BindSourceFallbackStallWatchdog() {
    LaunchedEffect(activeSourceUrl, activePlaybackKey) {
        val timeSource = TimeSource.Monotonic
        var lastPositionMs = playbackSnapshot.positionMs
        var lastBufferedMs = playbackSnapshot.bufferedPositionMs
        var lastProgressAt = timeSource.markNow()
        var retriedSameSource = false
        var lastBytesRead = 0L
        while (true) {
            delay(STALL_POLL_INTERVAL)
            val snapshot = playbackSnapshot
            if (!isControllerOnActivePlayback()) {
                lastProgressAt = timeSource.markNow()
                continue
            }
            val startup = playerController?.startupProgress()
            val deadline = playerController?.startupDeadline()
            if (deadline != null && shouldPlay && errorMessage == null && sourceFallbackStatus == null) {
                if (!deadline.hardCap && !retriedSameSource) {
                    retriedSameSource = true
                    playerController?.retry()
                } else {
                    if (!maybeFailoverPlaybackEngine(null, deadline.message)) {
                        playerController?.abortStartup()
                        showErrorUnlessSourceFallback(deadline.message)
                    }
                }
                lastProgressAt = timeSource.markNow()
                continue
            }
            val bytesAdvanced = startup != null && startup.bytesRead > lastBytesRead
            lastBytesRead = startup?.bytesRead ?: 0L
            // Buffering progress (e.g. slow HLS start) is NOT a stall — only a
            // frozen position with a frozen buffer counts, so working streams are never swapped.
            val bufferAdvanced = snapshot.bufferedPositionMs > lastBufferedMs
            lastBufferedMs = snapshot.bufferedPositionMs
            if (snapshot.positionMs != lastPositionMs || bufferAdvanced || bytesAdvanced) {
                lastPositionMs = snapshot.positionMs
                lastProgressAt = timeSource.markNow()
                continue
            }
            val shouldCurrentlyPlay = shouldPlay &&
                (snapshot.isPlaying || snapshot.isLoading || snapshot.isOpening) &&
                playerController != null && !isScrubbingTimeline && pendingSeekTarget == null &&
                !snapshot.isEnded
            if (!shouldCurrentlyPlay || errorMessage != null || sourceFallbackStatus != null) {
                lastProgressAt = timeSource.markNow()
                continue
            }
            if (lastProgressAt.elapsedNow() >= maxOf(60, playerSettingsUiState.streamAutoPlayFallbackStartupTimeoutSeconds).seconds) {
                // Try this exact URL once first. Never loop through backups during normal buffering.
                if (!retriedSameSource) {
                    retriedSameSource = true
                    playerController?.retry()
                } else {
                    showErrorUnlessSourceFallback("No playback or buffer progress for 60 seconds. The source may be too slow or unavailable; choose another source or player.")
                }
                lastProgressAt = timeSource.markNow()
                lastPositionMs = playbackSnapshot.positionMs
            }
        }
    }
}

private val STALL_POLL_INTERVAL = 2_000L

/** Never override a manual selection, an explicit opt-out, or an offline source. */
internal fun sourceFallbackAllowed(enabled: Boolean, external: Boolean, autoSelected: Boolean, url: String): Boolean =
    enabled && !external && autoSelected &&
        (url.startsWith("https://", true) || url.startsWith("http://", true))
