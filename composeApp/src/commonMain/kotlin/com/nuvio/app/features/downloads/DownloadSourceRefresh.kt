package com.nuvio.app.features.downloads

import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.player.sanitizePlaybackHeaders
import com.nuvio.app.features.player.sanitizePlaybackResponseHeaders
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.streams.StreamSourceLoader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.core.auth.AuthState
import com.nuvio.app.features.addons.AddonRepository
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

internal fun DownloadItem.needsQueuedSourceRefresh(nowMs: Long): Boolean =
    sourceRefreshPreference != null && sourceProfileId != null && sourceAccountId != null &&
        (sourceResolvedAtEpochMs <= 0L || nowMs - sourceResolvedAtEpochMs >= 1_800_000L)

/** Never use another profile's provider/account configuration to renew a queued link. */
internal object DownloadSourceRefresh {
    private val slots = Semaphore(1)
    private val contextLock = Mutex()
    private val inFlightLock = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val inFlight = mutableMapOf<String, Deferred<DownloadItem?>>()

    private suspend fun preparePersistedProviderContext() = contextLock.withLock {
        // A reboot/worker has no Activity. Initialize persisted identity/providers before matching,
        // but never switch into another profile/account merely to make a renewal succeed.
        withContext(Dispatchers.Main.immediate) { AuthRepository.initialize() }
        withTimeoutOrNull(20_000L) { AuthRepository.state.first { it !is AuthState.Loading } }
        withContext(Dispatchers.Main.immediate) {
            if (!ProfileRepository.state.value.isLoaded) ProfileRepository.loadCachedProfiles()
            AddonRepository.initialize()
        }
        withTimeoutOrNull(20_000L) { AddonRepository.uiState.first { state -> state.addons.none { it.enabled && it.isRefreshing } } }
    }

    suspend fun resolve(item: DownloadItem, replacement: Boolean = false): DownloadItem? {
        val owner = item.sourceProfileId ?: return null
        val preference = item.sourceRefreshPreference ?: return null
        fun ownsRecipe() = owner == ProfileRepository.activeProfileId && item.sourceAccountId != null &&
            item.sourceAccountId == downloadSourceAccountId()
        val refreshKey = "${item.id}:$replacement"
        val deferred = inFlightLock.withLock {
            inFlight[refreshKey]?.takeIf { !it.isCompleted && !it.isCancelled } ?: scope.async {
                try {
                    slots.withPermit {
                        // Another episode's search must not consume this episode's timeout.
                        withTimeoutOrNull(90_000L) {
                            preparePersistedProviderContext()
                            if (!ownsRecipe()) return@withTimeoutOrNull null
                            val meta = MetaDetails(id = item.parentMetaId, type = item.parentMetaType, name = item.title,
                                imdbId = item.subtitleIdentity?.imdbId)
                            fun match(streams: List<StreamItem>): DownloadItem? {
                                val now = DownloadsClock.nowEpochMs()
                                if (!replacement) return renewedDownloadSource(item, streams, now)
                                // A single scan can renew an expired signed URL or find a new release.
                                return recoveryDownloadSource(item, streams, now)
                            }
                            val streams = scanBatchEpisodeSources(
                                timeoutMs = 85_000L, resultGraceMs = 0L,
                                isUsable = { match(it) != null },
                                onProgress = {},
                            ) { progress ->
                                StreamSourceLoader.loadStreams(
                                    type = item.contentType, videoId = item.videoId, season = item.seasonNumber,
                                    episode = item.episodeNumber, embeddedStreams = emptyList(), timeoutMs = 85_000L,
                                    meta = meta, parentMetaId = item.parentMetaId, forceRefresh = true, onProgress = progress,
                                    includeAddon = { replacement || it.equals(preference.addonName, ignoreCase = true) }, includePlugin = { replacement || it.equals(preference.addonName, ignoreCase = true) },
                                )
                            }
                            if (!ownsRecipe()) return@withTimeoutOrNull null
                            match(streams)
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null // Caller retains the old link or reports the access failure; never switches provider.
                }
            }.also { created ->
                inFlight[refreshKey] = created
                created.invokeOnCompletion {
                    scope.launch {
                        inFlightLock.withLock { if (inFlight[refreshKey] === created) inFlight.remove(refreshKey) }
                    }
                }
            }
        }
        return try { deferred.await() } catch (e: CancellationException) { deferred.cancel(); throw e }
    }
}

internal fun recoveryDownloadSource(item: DownloadItem, streams: List<StreamItem>, nowMs: Long): DownloadItem? {
    val changed = streams.filter { stream ->
        stream.playableDirectUrl != item.sourceUrl || stream.behaviorHints.audioUrl != item.sourceAudioUrl ||
            sanitizePlaybackHeaders(stream.behaviorHints.proxyHeaders?.request) != item.sourceHeaders
    }
    val accepts = batchDownloadFilterPredicate(item.recoveryFilters)
    val sameRelease = changed.filter { stream ->
        stream.matchesBatchSourceFilter(item.recoverySourceFilter) && accepts(stream) &&
            (item.selectedAudioLanguage == null || item.selectedAudioLanguage == stream.behaviorHints.selectedAudioLanguage ||
                item.selectedAudioLanguage in stream.batchFilterLanguages()) &&
            (item.selectedVideoHeight == null || stream.behaviorHints.selectedVideoHeight == null ||
                item.selectedVideoHeight == stream.behaviorHints.selectedVideoHeight)
    }
    return renewedDownloadSource(item, sameRelease, nowMs)?.copy(
        recoveryAttempted = true, recoverySearchInProgress = false, replacementSelected = false,
        transferMessage = "Continuing with a refreshed link", errorMessage = null,
    ) ?: replacementDownloadSource(item, changed, nowMs)
}

/** A refreshed URL is not permission to change quality, episode, provider or partial-file identity. */
internal fun renewedDownloadSource(item: DownloadItem, streams: List<StreamItem>, nowMs: Long): DownloadItem? {
    val preference = item.sourceRefreshPreference ?: return null
    val oldKind = downloadTransportKind(item.streamFormat, item.sourceUrl, item.sourceAudioUrl)
    // Resuming a new adaptive manifest safely requires segment/representation identity, not byte offsets.
    val stream = streams.firstOrNull {
        preference.matches(it) && preference.prefers(it) && isDownloadableDirectUrl(it.playableDirectUrl) &&
            downloadTransportKind(it.streamType, it.playableDirectUrl.orEmpty(), it.behaviorHints.audioUrl) == oldKind
    } ?: return null
    return item.copy(
        sourceUrl = requireNotNull(stream.playableDirectUrl),
        sourceHeaders = sanitizePlaybackHeaders(stream.behaviorHints.proxyHeaders?.request),
        sourceResponseHeaders = sanitizePlaybackResponseHeaders(stream.behaviorHints.proxyHeaders?.response),
        sourceAudioUrl = stream.behaviorHints.audioUrl,
        sourceSubtitles = stream.externalSubtitles,
        sourceResolvedAtEpochMs = nowMs,
        // Preserve the original source title verbatim for notifications and preserve partial progress.
    )
}

private fun downloadTransportKind(format: String?, url: String, audioUrl: String?): String =
    if (audioUrl != null) "paired" else adaptiveDownloadFormat(format, url) ?: "direct"

internal fun downloadSourceAccountId(): String =
    (com.nuvio.app.core.auth.AuthRepository.state.value as? com.nuvio.app.core.auth.AuthState.Authenticated)
        ?.userId ?: "local_user"

/** Match only the exact episode request supplied to the resolver; fail closed for known preferences.
 * A replacement is always a new transfer, never permission to append incompatible data. */
internal fun replacementDownloadSource(item: DownloadItem, streams: List<StreamItem>, nowMs: Long): DownloadItem? {
    val preference = item.sourceRefreshPreference ?: return null
    val accepts = batchDownloadFilterPredicate(item.recoveryFilters)
    val limits = item.recoveryFilters
    val ranked = if (limits.recoveryFields.isEmpty() && limits.minimumSizeMb == null) rankBatchCandidates(streams, limits)
        else Criteria(limits.recoveryFields,limits.flexibleFields,limits.priority,limits.minimumSizeMb,limits.maximumSizeMb).ranked(streams)
    val stream = ranked.asSequence().filter {
        val candidate = BatchSourcePreference.from(it)
        val url = it.playableDirectUrl
        !url.isNullOrBlank() && url != item.sourceUrl && isDownloadableDirectUrl(url) &&
            downloadTransportKind(it.streamType, url, it.behaviorHints.audioUrl) ==
                downloadTransportKind(item.streamFormat, item.sourceUrl, item.sourceAudioUrl) &&
            !(candidate.addonId == preference.addonId && candidate.sourceName == preference.sourceName &&
                candidate.releaseName == preference.releaseName) &&
            (preference.quality == null || preference.quality == candidate.quality ||
                (item.recoveryFilters.allowHigherQuality && (batchQualityHeight(candidate.quality) ?: 0) >= (batchQualityHeight(item.recoveryFilters.quality ?: preference.quality) ?: Int.MAX_VALUE))) &&
            (item.selectedVideoHeight == null ||
                (it.behaviorHints.selectedVideoHeight ?: batchQualityHeight(candidate.quality)) == item.selectedVideoHeight ||
                (item.recoveryFilters.allowHigherQuality && (it.behaviorHints.selectedVideoHeight ?: batchQualityHeight(candidate.quality) ?: 0) >= item.selectedVideoHeight)) &&
            (item.audioVariant == null || item.audioVariant == candidate.audioVariant) &&
            (item.selectedAudioLanguage == null || item.selectedAudioLanguage == it.behaviorHints.selectedAudioLanguage ||
                item.selectedAudioLanguage in it.batchFilterLanguages()) &&
            (item.recoveryLanguages.size != 1 || item.recoveryFilters.languageCode != null ||
                it.batchFilterLanguages().containsAll(item.recoveryLanguages)) &&
            it.matchesBatchSourceFilter(item.recoverySourceFilter) && accepts(it)
    }.firstOrNull() ?: return null
    val url = requireNotNull(stream.playableDirectUrl)
    return item.copy(
        providerName = stream.addonName, providerAddonId = stream.addonId,
        streamTitle = stream.streamLabel, streamSubtitle = stream.streamSubtitle,
        sourceUrl = url, sourceHeaders = sanitizePlaybackHeaders(stream.behaviorHints.proxyHeaders?.request),
        sourceResponseHeaders = sanitizePlaybackResponseHeaders(stream.behaviorHints.proxyHeaders?.response),
        sourceAudioUrl = stream.behaviorHints.audioUrl, streamFormat = stream.streamType,
        sourceSubtitles = stream.externalSubtitles, sourceResolvedAtEpochMs = nowMs,
        sourceRefreshPreference = BatchSourcePreference.from(stream),
        selectedVideoRepresentation = stream.behaviorHints.selectedVideoRepresentation,
        selectedVideoHeight = stream.behaviorHints.selectedVideoHeight ?: item.selectedVideoHeight,
        selectedAudioLanguage = stream.behaviorHints.selectedAudioLanguage ?: item.selectedAudioLanguage,
        subtitleRequests = com.nuvio.app.features.player.addonSubtitleRequests(type = item.contentType, videoId = item.videoId,
            extras = com.nuvio.app.features.player.SubtitleRequestExtras.from(stream.behaviorHints, url)),
        subtitleIdentity = stream.behaviorHints.subtitleIdentity ?: item.subtitleIdentity?.copy(filename = stream.behaviorHints.filename, size = stream.behaviorHints.videoSize, hash = stream.behaviorHints.videoHash, durationMs = 0, releaseIdentity = url),
        offlineSkip = null, localFileUri = null, storedBytes = null, estimatedBytes = null, totalBytes = null, downloadedBytes = 0, verifiedMedia = null,
        recoveryAttempted = true, recoverySearchInProgress = false, replacementSelected = true, errorMessage = null,
        transferMessage = "Downloading replacement source",
    )
}
