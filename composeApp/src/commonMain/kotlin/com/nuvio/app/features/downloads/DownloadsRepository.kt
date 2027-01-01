package com.nuvio.app.features.downloads

import com.nuvio.app.core.diagnostics.DownloadEvidence
import com.nuvio.app.core.diagnostics.Observability

import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.core.sync.AppForegroundMonitor
import com.nuvio.app.core.sync.AppVisibility
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.features.player.SubtitleRequestExtras
import com.nuvio.app.features.player.addonSubtitleRequests
import com.nuvio.app.features.streams.StreamItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.getString

object DownloadsRepository {
    internal val moveStatus = MutableStateFlow("")
    private val _uiState = MutableStateFlow(DownloadsUiState())
    val uiState: StateFlow<DownloadsUiState> = _uiState.asStateFlow()

    private val _hasUnseenCompleted = MutableStateFlow(false)
    val hasUnseenCompleted: StateFlow<Boolean> = _hasUnseenCompleted.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val activeHandles = mutableMapOf<String, DownloadsTaskHandle>()
    private val attemptRegistry = DownloadAttemptRegistry()
    private var hasLoaded = false
    private var isObservingInputs = false
    private var nextDownloadOrdinal = 0L
    private val lastProgressPersistAt = mutableMapOf<String, Long>()

    fun ensureLoaded() {
        if (hasLoaded) return
        loadFromDisk()
        observeInputs()
    }

    /** Restarts queued downloads when limits or network transport allow them again. */
    private fun observeInputs() {
        if (isObservingInputs) return
        isObservingInputs = true
        com.nuvio.app.core.network.NetworkStatusRepository.uiState
            .onEach { if (!com.nuvio.app.features.player.isNetworkOffline()) _uiState.value.items.asSequence().filter { it.isPlayable }.take(2).forEach { refreshOfflineSkipMetadata(it.id) } }
            .launchIn(scope)

        var lastAllowMobile: Boolean? = null
        combine(DownloadsSettingsRepository.concurrencyLimits, DownloadsSettingsRepository.allowMobileDataDownloads, DownloadNetworkGuard.transportState) { limits, allowMobile, _ ->
            Triple(limits, allowMobile, isDownloadNetworkAllowed())
        }
            .distinctUntilChanged()
            .onEach { (_, allowMobile, networkAllowed) ->
                if (!hasLoaded) return@onEach
                // Nuvio Enhanced: transient transportState flickers must not queue running
                // transfers — only act on a denial that still holds after the settle window.
                val networkDenied = if (!networkAllowed) {
                    kotlinx.coroutines.delay(2_500L)
                    !isDownloadNetworkAllowed()
                } else {
                    false
                }
                // Running transfers keep the network rule they started with, so restart them when it
                // changes. Where a restart loses progress (iOS), only do so when the rule gets stricter.
                val ruleChanged = lastAllowMobile != null && lastAllowMobile != allowMobile
                val becameWifiOnly = lastAllowMobile == true && !allowMobile
                lastAllowMobile = allowMobile
                if (networkDenied || becameWifiOnly || (ruleChanged && DownloadsPlatformDownloader.restartKeepsProgress)) {
                    val runningIds = _uiState.value.items
                        .filter { it.status == DownloadStatus.Downloading }
                        .mapTo(mutableSetOf()) { it.id }
                    setStatus(runningIds, DownloadStatus.Queued)
                }
                advanceDownloadQueue()
            }
            .launchIn(scope)
        AppForegroundMonitor.events()
            .onEach { visibility -> if (visibility == AppVisibility.Foreground && hasLoaded) advanceDownloadQueue() }
            .launchIn(scope)
    }

    fun onProfileChanged() {
        loadFromDisk()
    }

    fun markCompletedSeen() {
        _hasUnseenCompleted.value = false
    }

    /**
     * Resets in-memory state on sign-out. Must not write storage: by the time this runs the
     * active profile has already been reset, so a write would land on another profile's key.
     * Unfinished records for every profile are removed by the platform storage wipe.
     */
    fun clearLocalState() {
        attemptRegistry.clear()
        activeHandles.values.forEach(DownloadsTaskHandle::cancel)
        activeHandles.clear()
        lastProgressPersistAt.clear()
        hasLoaded = false
        _hasUnseenCompleted.value = false
        OfflineMetadataRepository.clear()
        _uiState.value = DownloadsUiState()
        notifyLiveStatusPlatform()
    }

    fun getOfflineMetadata(showId: String): StoredOfflineMeta? {
        ensureLoaded()
        return OfflineMetadataRepository[showId]
    }

    fun findPlayableDownloadByVideoId(videoId: String?): DownloadItem? {
        ensureLoaded()
        val normalizedVideoId = videoId?.trim().orEmpty()
        if (normalizedVideoId.isBlank()) return null
        return _uiState.value.items.firstOrNull { item ->
            item.videoId == normalizedVideoId && item.hasPlayableLocalFile()
        }
    }

    fun findPlayableDownload(
        parentMetaId: String,
        seasonNumber: Int? = null,
        episodeNumber: Int? = null,
        videoId: String? = null,
    ): DownloadItem? {
        ensureLoaded()
        val items = _uiState.value.items
        val normalizedParentMetaId = parentMetaId.trim()

        findPlayableDownloadByVideoId(videoId)?.let { return it }

        return if (seasonNumber != null && episodeNumber != null) {
            items.firstOrNull { item ->
                item.parentMetaId == normalizedParentMetaId &&
                    item.seasonNumber == seasonNumber &&
                    item.episodeNumber == episodeNumber &&
                    item.hasPlayableLocalFile()
            }
        } else {
            items.firstOrNull { item ->
                item.parentMetaId == normalizedParentMetaId &&
                    item.seasonNumber == null &&
                    item.episodeNumber == null &&
                    item.hasPlayableLocalFile()
            }
        }
    }

    fun playableLocalFileUri(item: DownloadItem): String? {
        ensureLoaded()
        if (item.status != DownloadStatus.Completed) return null
        val resolvedUri = DownloadsPlatformDownloader.resolveLocalFileUri(
            localFileUri = item.localFileUri,
            destinationFileName = item.fileName,
        ) ?: return null

        if (resolvedUri != item.localFileUri) {
            mutateItem(item.id) { current ->
                if (current.fileName == item.fileName) {
                    current.copy(
                        localFileUri = resolvedUri,
                        updatedAtEpochMs = DownloadsClock.nowEpochMs(),
                    )
                } else {
                    current
                }
            }
        }

        DownloadEvidence.event(item, "local-file-resolved", subsystem = "offline-playback")
        return resolvedUri
    }

    fun enqueueFromStream(
        contentType: String,
        videoId: String,
        parentMetaId: String,
        parentMetaType: String,
        title: String,
        logo: String?,
        poster: String?,
        background: String?,
        seasonNumber: Int?,
        episodeNumber: Int?,
        episodeTitle: String?,
        episodeThumbnail: String?,
        stream: StreamItem,
        episodeOverview: String? = null,
        showMeta: MetaDetails? = null,
        diagnosticBatchId: String? = null,
        recoveryFilters: BatchDownloadFilters = BatchDownloadFilters(),
        recoverySourceFilter: BatchSourceFilter = BatchSourceFilter.All,
    ): DownloadEnqueueResult {
        ensureLoaded()
        val operation = Observability.newOperationId()
        val media = DownloadEvidence.media(videoId)
        fun result(value: DownloadEnqueueResult, task: DownloadItem? = null): DownloadEnqueueResult {
            Observability.event("downloads", "enqueue-result", if (value.isSuccess) "INFO" else "WARN",
                code = value.name, correlation = task?.let { DownloadEvidence.task(it.id) } ?: operation, parent = diagnosticBatchId ?: operation)
            return value
        }
        Observability.event("downloads", "download-request", metrics = mapOf(
            "season" to (seasonNumber ?: -1).toLong(), "episode" to (episodeNumber ?: -1).toLong(),
            "requestedHeight" to (stream.behaviorHints.selectedVideoHeight ?: 0).toLong(),
            "hasHeaders" to if (stream.behaviorHints.proxyHeaders?.request?.isNotEmpty() == true) 1L else 0L,
            "sourceSubtitles" to stream.externalSubtitles.size.toLong(),
        ), correlation = operation, parent = diagnosticBatchId)
        Observability.event("downloads", "media-association", correlation = media, parent = operation)
        Observability.event("downloads", "provider-association",
            correlation = Observability.privateId("provider", stream.addonId), parent = operation)

        val sourceUrl = stream.playableDirectUrl
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: return result(DownloadEnqueueResult.MissingUrl)

        if (!sourceUrl.isSupportedDownloadUrl()) {
            return result(DownloadEnqueueResult.UnsupportedFormat)
        }

        val audioVariant = com.nuvio.app.features.streams.StreamBadgePresentation.audioVariantOf(stream)
        val now = DownloadsClock.nowEpochMs()
        val logicalKey = buildLogicalKey(
            parentMetaId = parentMetaId,
            seasonNumber = seasonNumber,
            episodeNumber = episodeNumber,
            audioVariant = audioVariant,
        )

        _uiState.value.items.firstOrNull { it.id.startsWith("portable-") && it.parentMetaId==parentMetaId &&
            it.seasonNumber==seasonNumber && it.episodeNumber==episodeNumber && it.isPlayable }?.let {
            return result(DownloadEnqueueResult.AlreadyDownloaded,it)
        }
        val existing = _uiState.value.items.firstOrNull { it.logicalContentKey == logicalKey }
        if (existing != null) {
            val repeated = repeatedDownloadResult(existing, sourceUrl)
            if (repeated == DownloadEnqueueResult.AlreadyQueued) return result(repeated, existing)
            if (repeated == DownloadEnqueueResult.AlreadyDownloaded && playableLocalFileUri(existing) != null) return result(repeated, existing)
            if (repeated == DownloadEnqueueResult.Resumed) {
                if (!isDownloadNetworkAllowed()) return result(DownloadEnqueueResult.RequiresWifi)
                resumeDownload(existing.id)
                return result(repeated, existing)
            }
        }

        // Fork: mobile-data gate (OFF = Wi-Fi only, ON = mobile data allowed too).
        // This setting and DownloadNetworkGuard existed for a long time but
        // were never read here, so downloads ran on mobile data regardless.
        // Checked before any mutation, so a blocked enqueue never replaces
        // or deletes an existing download, and never records offline metadata.
        if (!isDownloadNetworkAllowed()) {
            return result(DownloadEnqueueResult.RequiresWifi)
        }

        val matched = showMeta?.takeIf { it.id == parentMetaId && it.type.equals(parentMetaType,true) }
        val artwork = matched?.poster ?: poster
        val backdrop = matched?.background ?: background
        val resolvedEpisodeThumbnail = matched?.videos?.firstOrNull {
            it.id == videoId && it.season == seasonNumber && it.episode == episodeNumber
        }?.thumbnail ?: matched?.videos?.singleOrNull {
            seasonNumber != null && episodeNumber != null && it.season == seasonNumber && it.episode == episodeNumber
        }?.thumbnail ?: episodeThumbnail
        updateOfflineMetadata(
            meta = matched,
            parentMetaId = parentMetaId,
            parentMetaType = parentMetaType,
            title = title,
            logo = logo,
            poster = artwork,
            background = backdrop,
            videoId = videoId,
            episodeTitle = episodeTitle,
            episodeThumbnail = resolvedEpisodeThumbnail,
            episodeOverview = episodeOverview,
            seasonNumber = seasonNumber,
            episodeNumber = episodeNumber,
        )
        val replacement = replaceExistingDownload(logicalKey)
        val replacedExisting = replacement != null
        val currentItems = _uiState.value.items.toMutableList()
        replacement?.let { currentItems.removeAll { item -> item.id == it.id } }
        val downloadId = nextDownloadId(now)
        val originalFileName = buildFileName(
            title = title,
            seasonNumber = seasonNumber,
            episodeNumber = episodeNumber,
            episodeTitle = episodeTitle,
            fallbackTitle = stream.streamLabel,
            sourceUrl = sourceUrl,
            downloadId = downloadId,
        )

        val adaptiveMux = stream.behaviorHints.audioUrl != null || adaptiveDownloadFormat(stream.streamType, sourceUrl) != null
        val fileName = if (adaptiveMux) originalFileName.substringBeforeLast('.') + ".mp4" else originalFileName
        val queuedItem = DownloadItem(
            id = downloadId,
            contentType = contentType,
            parentMetaId = parentMetaId,
            parentMetaType = parentMetaType,
            videoId = videoId,
            title = title,
            logo = logo,
            poster = artwork,
            background = backdrop,
            seasonNumber = seasonNumber,
            episodeNumber = episodeNumber,
            episodeTitle = episodeTitle,
            episodeThumbnail = resolvedEpisodeThumbnail,
            streamTitle = stream.streamLabel,
            streamSubtitle = stream.streamSubtitle,
            providerName = stream.addonName,
            providerAddonId = stream.addonId,
            bingeGroup = stream.behaviorHints.bingeGroup?.trim()?.takeIf { it.isNotEmpty() },
            sourceUrl = sourceUrl,
            sourceRefreshPreference = BatchSourcePreference.from(stream),
            downloadBatchId = diagnosticBatchId,
            recoveryFilters = recoveryFilters,
            recoveryLanguages = stream.batchFilterLanguages().filterNot { it == "?" }.toSet(),
            recoverySourceFilter = recoverySourceFilter,
            originalProviderName = stream.addonName,
            originalStreamTitle = stream.streamLabel,
            sourceProfileId = com.nuvio.app.features.profiles.ProfileRepository.activeProfileId,
            sourceAccountId = downloadSourceAccountId(),
            sourceResolvedAtEpochMs = now,
            sourceAudioUrl = stream.behaviorHints.audioUrl,
            streamFormat = stream.streamType,
            subtitleIdentity = stream.behaviorHints.subtitleIdentity ?: com.nuvio.app.features.player.InternetMediaIdentity(
                parentMetaId, parentMetaType, title, imdbId = showMeta?.imdbId ?: parentMetaId.takeIf { it.startsWith("tt") },
                season = seasonNumber, episode = episodeNumber, episodeTitle = episodeTitle,
                filename = stream.behaviorHints.filename, size = stream.behaviorHints.videoSize, hash = stream.behaviorHints.videoHash,
                releaseIdentity = sourceUrl),
            selectedVideoRepresentation = stream.behaviorHints.selectedVideoRepresentation,
            selectedVideoHeight = stream.behaviorHints.selectedVideoHeight,
            selectedAudioLanguage = stream.behaviorHints.selectedAudioLanguage,
            sourceHeaders = sanitizeRequestHeaders(stream.behaviorHints.proxyHeaders?.request),
            sourceResponseHeaders = sanitizeResponseHeaders(stream.behaviorHints.proxyHeaders?.response),
            subtitleRequests = addonSubtitleRequests(
                type = contentType,
                videoId = videoId,
                extras = SubtitleRequestExtras.from(stream.behaviorHints, sourceUrl),
            ),
            sourceSubtitles = stream.externalSubtitles,
            audioVariant = audioVariant,
            localFileUri = null,
            fileName = fileName,
            status = DownloadStatus.Queued,
            downloadedBytes = 0L,
            totalBytes = stream.behaviorHints.videoSize?.takeIf { it > 0L },
            errorMessage = null,
            createdAtEpochMs = now,
            updatedAtEpochMs = now,
        )
        DownloadEvidence.event(queuedItem, "task-created", mapOf(
            "season" to (seasonNumber ?: -1).toLong(), "episode" to (episodeNumber ?: -1).toLong(),
            "expectedBytes" to (queuedItem.totalBytes ?: -1L),
            "selectedHeight" to (queuedItem.selectedVideoHeight ?: 0).toLong(),
            "headers" to queuedItem.sourceHeaders.size.toLong(),
            "cookiePresent" to if (queuedItem.sourceHeaders.keys.any { it.equals("Cookie", true) }) 1L else 0L,
            "authorizationPresent" to if (queuedItem.sourceHeaders.keys.any { it.equals("Authorization", true) }) 1L else 0L,
            "sourceSubtitles" to queuedItem.sourceSubtitles.size.toLong(),
            "adaptive" to if (adaptiveMux) 1L else 0L
        ), parent = diagnosticBatchId ?: operation)
        Observability.event("downloads", "task-source-association", correlation = DownloadEvidence.task(downloadId), parent = operation)
        currentItems.add(0, queuedItem)
        publish(currentItems)
        persist()
        if (!DownloadsPlatformDownloader.ownsQueue) refreshOfflineSkipMetadata(downloadId)
        advanceDownloadQueue()
        val item = _uiState.value.items.firstOrNull { it.id == downloadId } ?: queuedItem

        return result(if (item.status == DownloadStatus.Queued) {
            DownloadEnqueueResult.Queued
        } else if (replacedExisting) {
            DownloadEnqueueResult.Replaced
        } else {
            DownloadEnqueueResult.Started
        }, item)
    }

    private val skipRefreshInFlight = mutableSetOf<String>()

    fun refreshOfflineSkipMetadata(downloadId: String, force: Boolean = false) {
        val item = _uiState.value.items.firstOrNull { it.id == downloadId } ?: return
        if (!item.recoveryFilters.saveSkipMarkers || com.nuvio.app.features.player.isNetworkOffline() || downloadId in skipRefreshInFlight || skipRefreshInFlight.size >= 2) return
        val age = DownloadsClock.nowEpochMs() - (item.offlineSkip?.checkedAtMs ?: 0)
        if (!force && item.offlineSkip != null && ((item.offlineSkip.segments.isNotEmpty() && (!item.isPlayable || item.offlineSkip.durationMs > 0)) || age < 86_400_000L)) return
        skipRefreshInFlight += downloadId
        val refreshProfile = com.nuvio.app.features.profiles.ProfileRepository.activeProfileId
        scope.launch {
            try {
                val metadata = fetchOfflineSkipMetadata(item)
                val duration = item.localFileUri?.let { uri -> runCatching { offlineVideoDuration(uri) }.getOrNull() } ?: item.offlineSkip?.durationMs ?: 0L
                if (com.nuvio.app.features.profiles.ProfileRepository.activeProfileId != refreshProfile) return@launch
                mutateItem(downloadId) { current ->
                    if (current.offlineSkip?.observedOnSameRelease == true && current.offlineSkip.segments.isNotEmpty()) current
                    else if (current.fileName == item.fileName) current.copy(offlineSkip = metadata.copy(durationMs = duration, segments = if (duration > 0) metadata.segments.validOfflineSegments(duration) else metadata.segments)) else current
                }
                _uiState.value.items.firstOrNull { it.id == downloadId }?.saveOfflineSkipCompanion()
                persist()
            } catch (e: kotlinx.coroutines.CancellationException) { throw e
            } catch (_: Exception) { /* optional metadata never fails video transfer */
            } finally { skipRefreshInFlight -= downloadId }
        }
    }

    internal fun saveOfflineSkipDuration(downloadId: String, durationMs: Long) {
        if (durationMs <= 0) return
        mutateItem(downloadId) { item ->
            val data = item.offlineSkip ?: OfflineSkipMetadata(item.videoId, item.parentMetaId, item.seasonNumber, item.episodeNumber, item.fileName)
            item.copy(offlineSkip = data.copy(durationMs = durationMs, segments = data.segments.validOfflineSegments(durationMs)))
        }
        _uiState.value.items.firstOrNull { it.id == downloadId }?.saveOfflineSkipCompanion()
        persist()
    }

    internal fun saveObservedSkipSegments(sourceUrl: String, videoId: String?, durationMs: Long, segments: List<com.nuvio.app.features.player.skip.SkipInterval>) {
        if (durationMs <= 0 || segments.isEmpty()) return
        val item = _uiState.value.items.firstOrNull { it.videoId == videoId && (it.localFileUri == sourceUrl || it.sourceUrl == sourceUrl) } ?: return
        val data = OfflineSkipMetadata(item.videoId, item.parentMetaId, item.seasonNumber, item.episodeNumber, item.fileName,
            durationMs, segments.validOfflineSegments(durationMs), DownloadsClock.nowEpochMs(), observedOnSameRelease = true)
        if (item.offlineSkip?.segments == data.segments && item.offlineSkip.durationMs == durationMs) return
        mutateItem(item.id) { it.copy(offlineSkip = data) }
        _uiState.value.items.firstOrNull { it.id == item.id }?.saveOfflineSkipCompanion()
        persist()
    }

    private fun updateOfflineMetadata(
        meta: MetaDetails?, parentMetaId: String, parentMetaType: String, title: String,
        logo: String?, poster: String?, background: String?, videoId: String, episodeTitle: String?,
        episodeThumbnail: String?, episodeOverview: String?, seasonNumber: Int?, episodeNumber: Int?,
    ) {
        if (meta != null) {
            OfflineMetadataRepository.merge(meta)
        } else {
            OfflineMetadataRepository.recordBasic(
                showId = parentMetaId, type = parentMetaType, title = title, logo = logo,
                poster = poster, background = background,
                episode = if (seasonNumber != null && episodeNumber != null) StoredDownloadedVideoMeta(
                    id = videoId, title = episodeTitle.orEmpty(), thumbnail = episodeThumbnail,
                    season = seasonNumber, episode = episodeNumber, overview = episodeOverview,
                ) else null,
            )
        }
    }

    private fun replaceExistingDownload(logicalKey: String): DownloadItem? {
        _uiState.value.items.firstOrNull { it.id.startsWith("portable-") && it.parentMetaId==parentMetaId &&
            it.seasonNumber==seasonNumber && it.episodeNumber==episodeNumber && it.isPlayable }?.let {
            return result(DownloadEnqueueResult.AlreadyDownloaded,it)
        }
        val existing = _uiState.value.items.firstOrNull { it.logicalContentKey == logicalKey } ?: return null
        dropHandle(existing.id)?.cancel()
        // Active/completed downloads are protected at enqueue. A deliberately changed,
        // inactive source cannot reuse another URL's partial bytes or transfer record.
        DownloadsPlatformDownloader.removeFile(playableLocalFileUri(existing) ?: existing.localFileUri)
        DownloadsPlatformDownloader.removePartialFile(existing.fileName)
        return existing
    }

    /** Starts queued downloads until the concurrency limits or network policy stop it. */
    fun advanceDownloadQueue() {
        ensureLoaded()
        if (DownloadsPlatformDownloader.ownsQueue) {
            DownloadsPlatformDownloader.synchronizeQueue(_uiState.value.items, _uiState.value.items)
            return
        }
        val policy = DownloadQueuePolicy.current()
        val items = _uiState.value.items.toMutableList()
        val selected = policy.itemsToStart(items)
        val selectedIds = selected.mapTo(hashSetOf()) { it.id }
        val started = selected.map { it.copy(status = DownloadStatus.Downloading, updatedAtEpochMs = DownloadsClock.nowEpochMs(), errorMessage = null) }
        val replacements = started.associateBy { it.id }
        items.indices.forEach { index -> if (items[index].id in selectedIds) items[index] = replacements.getValue(items[index].id) }
        if (started.isNotEmpty()) {
            publish(items)
            persist()
            started.forEach(::startDownload)
        }
    }

    fun pauseDownload(downloadId: String) {
        pauseDownloads(listOf(downloadId))
    }

    fun pauseActiveDownloads() {
        pauseActiveDownloadsMatching { true }
    }

    /** Pauses the download if it is running or queued; otherwise resumes or retries it. */
    fun togglePause(downloadId: String) {
        ensureLoaded()
        val item = _uiState.value.items.firstOrNull { it.id == downloadId } ?: return
        if (item.isActive) pauseDownload(downloadId) else resumeDownload(downloadId)
    }

    /** Pauses every active episode of [showId], or resumes them all when none is active. */
    fun toggleShowPause(showId: String) {
        val isAnyActive = _uiState.value.items.any { it.parentMetaId == showId && it.isActive }
        if (isAnyActive) pauseActiveDownloadsMatching { it.parentMetaId == showId } else resumeOrRetrySeriesDownloads(showId)
    }

    /** Pauses every matching active item in one update before advancing the queue. */
    private fun pauseActiveDownloadsMatching(predicate: (DownloadItem) -> Boolean) {
        ensureLoaded()
        val current = _uiState.value.items
        val targets = current.filter { it.isActive && predicate(it) }
        if (targets.isEmpty()) return
        val ids = targets.mapTo(mutableSetOf()) { it.id }
        setStatus(ids, DownloadStatus.Paused)
        advanceDownloadQueue()
    }

    private fun setStatus(ids: Set<String>, status: DownloadStatus) {
        if (ids.isEmpty()) return
        val current = _uiState.value.items
        ids.forEach { dropHandle(it)?.cancel() }
        val now = DownloadsClock.nowEpochMs()
        publish(current.map { item ->
            if (item.id in ids) item.copy(status = status, updatedAtEpochMs = now, errorMessage = null) else item
        })
        persist()
    }

    /** Resumes paused episodes of [seriesId] and retries its failed ones. */
    private fun resumeOrRetrySeriesDownloads(seriesId: String) {
        ensureLoaded()
        _uiState.value.items
            .filter { it.parentMetaId == seriesId && it.isResumable }
            .map { it.id }
            .let(::resumeDownloads)
    }

    /** Resumes every paused download and retries every failed one. */
    fun resumeOrRetryAllDownloads() {
        ensureLoaded()
        _uiState.value.items
            .filter { it.isResumable }
            .map { it.id }
            .let(::resumeDownloads)
    }

    fun resumePausedDownloads() {
        ensureLoaded()
        _uiState.value.items
            .filter { it.status == DownloadStatus.Paused }
            .map { it.id }
            .forEach(::resumeDownload)
    }

    fun resumeDownload(downloadId: String) {
        resumeDownloads(listOf(downloadId))
    }

    /** Requeues paused and failed downloads; the queue starts items in persisted creation order. */
    fun resumeDownloads(ids: Collection<String>) {
        ensureLoaded()
        val current = _uiState.value.items
        val itemsById = current.associateBy { it.id }
        val toResume = ids.distinct().mapNotNull { itemsById[it] }.filter { it.isResumable }
        if (toResume.isEmpty()) return

        // Fork: mobile-data gate — refuse with the Wi-Fi toast instead of
        // requeueing on mobile data when the user only allowed Wi-Fi.
        if (!isDownloadNetworkAllowed()) {
            NuvioToastController.show(DownloadEnqueueResult.RequiresWifi.toastMessage())
            return
        }

        val now = DownloadsClock.nowEpochMs()
        val resetById = toResume.associate { item ->
            val reset = item.copy(
                status = DownloadStatus.Queued,
                errorMessage = null,
                localFileUri = null,
                updatedAtEpochMs = now,
            )
            item.id to reset
        }

        publish(current.map { resetById[it.id] ?: it })
        persist()
        advanceDownloadQueue()
    }

    fun pauseDownloads(downloadIds: Collection<String>) {
        pauseActiveDownloadsMatching { it.id in downloadIds }
    }

    internal fun reattachBackgroundDownload(downloadId: String) {
        if (!hasLoaded) return
        val item = _uiState.value.items.firstOrNull { it.id == downloadId } ?: return
        dropHandle(downloadId)?.cancel()
        val restored = DownloadsPlatformDownloader.restoreItem(item)
        replaceItem(restored)
        persist()
        if (restored.status == DownloadStatus.Downloading) startDownload(restored)
    }

    fun cancelDownload(downloadId: String) {
        cancelDownloads(listOf(downloadId))
    }

    fun cancelDownloads(downloadIds: Collection<String>) {
        ensureLoaded()
        val ids = downloadIds.toSet()
        val current = _uiState.value.items
        val targets = current.filter { it.id in ids }
        if (targets.isEmpty()) return
        targets.forEach { item ->
            dropHandle(item.id)?.cancel()
            val uri = DownloadsPlatformDownloader.resolveLocalFileUri(item.localFileUri, item.fileName) ?: item.localFileUri
            if (!item.id.startsWith("portable-")) DownloadsPlatformDownloader.removeFile(uri)
            DownloadsPlatformDownloader.removePartialFile(item.fileName)
        }
        val remainingItems = current.filterNot { it.id in ids }
        targets.map { it.parentMetaId }.distinct().forEach { parentId ->
            if (remainingItems.none { it.parentMetaId == parentId }) OfflineMetadataRepository.remove(parentId)
        }
        val wasDownloading = targets.any { it.status == DownloadStatus.Downloading }
        publish(remainingItems)
        persist()
        if (wasDownloading) {
            advanceDownloadQueue()
        }
    }

    private fun loadFromDisk() {
        OfflineMetadataRepository.reload()
        _hasUnseenCompleted.value = false
        hasLoaded = true
        val payload = DownloadsStorage.loadPayload().orEmpty().trim()
        if (payload.isEmpty() && !DownloadsPlatformDownloader.ownsQueue) {
            OfflineMetadataRepository.ensureLoaded()
            _uiState.value = DownloadsUiState()
            OfflineMetadataRepository.setDownloads(emptyList())
            notifyLiveStatusPlatform()
            return
        }

        val decoded = DownloadsCodec.decodePayload(payload.ifEmpty { "{\"items\":[]}" })
        OfflineMetadataRepository.migrateLegacy(decoded.showMetadata)

        var shouldPersistNormalized = false
        val normalized = DownloadsPlatformDownloader.mergeQueue(decoded.items)
            .map { item ->
                val statusNormalized = DownloadsPlatformDownloader.restoreItem(item)

                val localUriNormalized = normalizeCompletedLocalFileUri(statusNormalized).restoreOfflineSkipCompanion()
                if (localUriNormalized != item) {
                    shouldPersistNormalized = true
                }
                localUriNormalized
            }

        val restorePolicy = DownloadQueuePolicy.current()
        val keptDownloading = mutableListOf<DownloadItem>()

        val queuedNormalized = normalized.map { item ->
            if (item.status == DownloadStatus.Downloading && !DownloadsPlatformDownloader.ownsQueue) {
                if (restorePolicy.canStart(item.showKey, keptDownloading)) {
                    keptDownloading += item
                    item
                } else {
                    shouldPersistNormalized = true
                    DownloadsPlatformDownloader.pauseRestoredItem(item)
                    item.copy(status = DownloadStatus.Queued)
                }
            } else {
                item
            }
        }

        _uiState.value = DownloadsUiState(queuedNormalized)
        OfflineMetadataRepository.setDownloads(queuedNormalized)
        notifyLiveStatusPlatform()
        if (shouldPersistNormalized) {
            persist()
        }
        queuedNormalized
            .filter { !DownloadsPlatformDownloader.ownsQueue && it.status == DownloadStatus.Downloading && it.id !in activeHandles }
            .forEach(::startDownload)
        advanceDownloadQueue()
    }

    private fun startDownload(item: DownloadItem) {
        val request = DownloadPlatformRequest(item)
        val attempt = attemptRegistry.begin(item.id)

        val handle = try { DownloadsPlatformDownloader.start(
            request = request,
            onProgress = { downloadedBytes, totalBytes ->
                scope.launch {
                    if (!attemptRegistry.isCurrent(item.id, attempt)) return@launch
                    mutateItem(item.id) { current ->
                        if (current.status != DownloadStatus.Downloading) {
                            current
                        } else {
                            current.copy(
                                downloadedBytes = downloadedBytes.coerceAtLeast(0L),
                                totalBytes = totalBytes?.takeIf { it > 0L } ?: current.totalBytes,
                                updatedAtEpochMs = DownloadsClock.nowEpochMs(),
                                errorMessage = null,
                            )
                        }
                    }
                }
            },
            onSuccess = { localFileUri, totalBytes ->
                scope.launch {
                    if (!attemptRegistry.isCurrent(item.id, attempt)) return@launch
                    dropHandle(item.id)
                    mutateItem(item.id) { current ->
                        if (current.status != DownloadStatus.Downloading) return@mutateItem current
                        current.copy(
                            status = DownloadStatus.Completed,
                            localFileUri = localFileUri,
                            downloadedBytes = if (totalBytes != null && totalBytes > 0L) {
                                totalBytes
                            } else {
                                current.downloadedBytes
                            },
                            totalBytes = totalBytes?.takeIf { it > 0L } ?: current.totalBytes,
                            errorMessage = null,
                            updatedAtEpochMs = DownloadsClock.nowEpochMs(),
                        )
                    }
                    runCatching { offlineVideoDuration(localFileUri) }.getOrNull()?.let { saveOfflineSkipDuration(item.id, it) }
                    refreshOfflineSkipMetadata(item.id, force = true)
                    advanceDownloadQueue()
                }
            },
            onFailure = { message ->
                scope.launch {
                    if (!attemptRegistry.isCurrent(item.id, attempt)) return@launch
                    val failureMessage = message.ifBlank { getString(Res.string.download_failed) }
                    dropHandle(item.id)
                    mutateItem(item.id) { current ->
                        if (current.status != DownloadStatus.Downloading) {
                            current
                        } else {
                            current.copy(
                                status = DownloadStatus.Failed,
                                errorMessage = failureMessage,
                                updatedAtEpochMs = DownloadsClock.nowEpochMs(),
                            )
                        }
                    }
                    advanceDownloadQueue()
                }
            },
            onPaused = {
                scope.launch {
                    if (!attemptRegistry.isCurrent(item.id, attempt)) return@launch
                    dropHandle(item.id)
                    mutateItem(item.id) { current ->
                        if (current.status != DownloadStatus.Downloading) return@mutateItem current
                        current.copy(status = DownloadStatus.Paused, errorMessage = null)
                    }
                    advanceDownloadQueue()
                }
            },
            onQueued = {
                scope.launch {
                    if (!attemptRegistry.isCurrent(item.id, attempt)) return@launch
                    dropHandle(item.id)
                    mutateItem(item.id) { current ->
                        if (current.status == DownloadStatus.Downloading) current.copy(status = DownloadStatus.Queued, errorMessage = null) else current
                    }
                }
            },
            onActivity = { message ->
                scope.launch {
                    if (!attemptRegistry.isCurrent(item.id, attempt)) return@launch
                    val current = _uiState.value.items.firstOrNull { it.id == item.id } ?: return@launch
                    if (current.status != DownloadStatus.Downloading || current.transferMessage == message) return@launch
                    mutateItem(item.id) { it.copy(transferMessage = message) }
                }
            },
        )

        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            dropHandle(item.id)
            mutateItem(item.id) { current ->
                current.copy(status = DownloadStatus.Failed, errorMessage = error.message ?: "Could not start download")
            }
            scope.launch { advanceDownloadQueue() }
            return
        }
        if (attemptRegistry.isCurrent(item.id, attempt)) activeHandles[item.id] = handle
        else handle.cancel()
    }

    private fun mutateItem(downloadId: String, transform: (DownloadItem) -> DownloadItem) {
        var changed = false
        val updated = _uiState.value.items.map { item ->
            if (item.id == downloadId) {
                changed = true
                transform(item)
            } else {
                item
            }
        }

        if (changed) {
            publish(updated)
            val item = updated.firstOrNull { it.id == downloadId }
            if (item == null || item.status != DownloadStatus.Downloading || shouldPersistProgress(item)) persist()
        }
    }

    /** Forgets a transfer's handle and its progress-save timestamp. */
    private fun dropHandle(downloadId: String): DownloadsTaskHandle? {
        attemptRegistry.invalidate(downloadId)
        lastProgressPersistAt.remove(downloadId)
        return activeHandles.remove(downloadId)
    }

    private fun shouldPersistProgress(item: DownloadItem): Boolean {
        val now = DownloadsClock.nowEpochMs()
        val previous = lastProgressPersistAt[item.id] ?: 0L
        if (now - previous < PROGRESS_PERSIST_INTERVAL_MS) return false
        lastProgressPersistAt[item.id] = now
        return true
    }

    private fun replaceItem(item: DownloadItem) {
        val updated = _uiState.value.items.map { existing ->
            if (existing.id == item.id) item else existing
        }
        publish(updated)
    }

    internal fun importRecovered(rows:List<DownloadItem>) {
        val replacements=rows.associateBy {it.id}
        val current=_uiState.value.items.map {if(it.id.startsWith("portable-")) replacements[it.id] ?: it else it}
        val added=rows.filter { row-> current.none { it.id==row.id || it.localFileUri==row.localFileUri } }
        if(added.isNotEmpty() || current!=_uiState.value.items) {
            publish(current+added,synchronize=false)
            persist()
        }
    }

    private fun publish(items: List<DownloadItem>, synchronize: Boolean = true) {
        if (synchronize) DownloadsPlatformDownloader.synchronizeQueue(items, _uiState.value.items)
        val previousStatuses = _uiState.value.items.associate { it.id to it.status }
        if (previousStatuses.size != items.size || items.any { previousStatuses[it.id] != it.status }) {
            val counts = items.groupingBy { it.status.name }.eachCount().mapValues { it.value.toLong() }
            com.nuvio.app.core.diagnostics.Observability.event("downloads", "queue-state", metrics = counts)
        }
        if (items.any { it.status == DownloadStatus.Completed && previousStatuses[it.id].let { status -> status != null && status != DownloadStatus.Completed } }) {
            _hasUnseenCompleted.value = true
        }
        _uiState.value = DownloadsUiState(
            items = items,
        )
        OfflineMetadataRepository.setDownloads(items)
        notifyLiveStatusPlatform()
    }

    /** Database projection only: this does not enqueue, restart or cancel platform work. */
    internal fun onPersistentTransfers(items: List<DownloadItem>) {
        if (!hasLoaded) return
        val indexed = items.associateBy { it.id }
        val updated = _uiState.value.items.map { old -> indexed[old.id]?.takeIf { it.fileName == old.fileName } ?: old }
        if (updated != _uiState.value.items) {
            val statesChanged = updated.zip(_uiState.value.items).any { (next, old) -> next.status != old.status || next.localFileUri != old.localFileUri }
            publish(updated, synchronize = false)
            if (statesChanged) persist()
        }
    }

    private fun notifyLiveStatusPlatform() {
        runCatching {
            DownloadsLiveStatusPlatform.onItemsChanged(_uiState.value.items)
        }
    }

    private fun persist() {
        DownloadsStorage.savePayload(DownloadsCodec.encodePayload(_uiState.value.items))
    }

    private fun nextDownloadId(nowEpochMs: Long): String {
        nextDownloadOrdinal += 1L
        return buildString {
            append(nowEpochMs.toString(36))
            append('_')
            append(nextDownloadOrdinal.toString(36))
        }
    }

    private fun normalizeCompletedLocalFileUri(item: DownloadItem): DownloadItem {
        if (item.status != DownloadStatus.Completed) return item
        val resolvedUri = DownloadsPlatformDownloader.resolveLocalFileUri(
            localFileUri = item.localFileUri,
            destinationFileName = item.fileName,
        ) ?: return item
        return if (resolvedUri != item.localFileUri) {
            item.copy(localFileUri = resolvedUri)
        } else {
            item
        }
    }
}

internal fun DownloadItem.hasPlayableLocalFile(): Boolean =
    status == DownloadStatus.Completed &&
        DownloadsPlatformDownloader.resolveLocalFileUri(
            localFileUri = localFileUri,
            destinationFileName = fileName,
        ) != null

@Serializable
internal data class StoredDownloadsPayload(
    val items: List<DownloadItem> = emptyList(),
    val showMetadata: Map<String, StoredOfflineMeta> = emptyMap(),
)

@Serializable
private data class StoredDownloadItemsPayload(val items: List<DownloadItem> = emptyList())

internal object DownloadsCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun decodePayload(payload: String): StoredDownloadsPayload = runCatching {
        val root = json.parseToJsonElement(payload) as? kotlinx.serialization.json.JsonObject
            ?: return StoredDownloadsPayload()
        val items = (root["items"] as? kotlinx.serialization.json.JsonArray).orEmpty()
            .mapNotNull { element -> runCatching { json.decodeFromJsonElement<DownloadItem>(element) }.getOrNull() }
        val metadata = runCatching {
            root["showMetadata"]?.let { json.decodeFromJsonElement<Map<String, StoredOfflineMeta>>(it) }.orEmpty()
        }.getOrDefault(emptyMap())
        StoredDownloadsPayload(items = items, showMetadata = metadata)
    }.getOrDefault(StoredDownloadsPayload())

    fun encodePayload(items: Collection<DownloadItem>): String =
        json.encodeToString(StoredDownloadItemsPayload(items = items.toList()))
}

private const val PROGRESS_PERSIST_INTERVAL_MS = 5_000L

internal fun sanitizeRequestHeaders(headers: Map<String, String>?): Map<String, String> =
    headers
        .orEmpty()
        .mapNotNull { (key, value) ->
            val normalizedKey = key.trim()
            val normalizedValue = value.trim()
            if (
                normalizedKey.isBlank() ||
                normalizedValue.isBlank() ||
                normalizedKey.equals("Accept-Encoding", ignoreCase = true) ||
                normalizedKey.equals("Range", ignoreCase = true)
            ) {
                null
            } else {
                normalizedKey to normalizedValue
            }
        }
        .toMap()

private fun sanitizeResponseHeaders(headers: Map<String, String>?): Map<String, String> =
    headers
        .orEmpty()
        .mapNotNull { (key, value) ->
            val normalizedKey = key.trim()
            val normalizedValue = value.trim()
            if (normalizedKey.isBlank() || normalizedValue.isBlank()) {
                null
            } else {
                normalizedKey to normalizedValue
            }
        }
        .toMap()

internal fun buildLogicalKey(
    parentMetaId: String,
    seasonNumber: Int?,
    episodeNumber: Int?,
    audioVariant: String? = null,
): String {
    val base = if (seasonNumber != null && episodeNumber != null) {
        "${parentMetaId.trim()}|$seasonNumber|$episodeNumber"
    } else {
        "${parentMetaId.trim()}|movie"
    }
    return audioVariant?.takeIf { it.isNotBlank() }?.let { "$base|$it" } ?: base
}

private fun buildFileName(
    title: String,
    seasonNumber: Int?,
    episodeNumber: Int?,
    episodeTitle: String?,
    fallbackTitle: String,
    sourceUrl: String,
    downloadId: String,
): String {
    val baseTitle = if (seasonNumber != null && episodeNumber != null) {
        buildString {
            append(title)
            append(" S")
            append(seasonNumber.toString().padStart(2, '0'))
            append('E')
            append(episodeNumber.toString().padStart(2, '0'))
            if (!episodeTitle.isNullOrBlank()) {
                append(' ')
                append(episodeTitle)
            }
        }
    } else {
        title.ifBlank { fallbackTitle }
    }

    val extension = sourceUrl.fileExtensionFromUrl()
    return buildString {
        append(baseTitle.sanitizeFileName().ifBlank { "download" }.take(92))
        append('_')
        append(downloadId)
        append('.')
        append(extension)
    }
}

private fun String.sanitizeFileName(): String =
    trim().replace(Regex("[^A-Za-z0-9._ -]"), "_")

private fun String.fileExtensionFromUrl(): String {
    val withoutQuery = substringBefore('?').substringBefore('#')
    val suffix = withoutQuery.substringAfterLast('/').substringAfterLast('.', "").lowercase().trim()
    // A script endpoint is not a container. Adaptive exports are always muxed into MP4.
    return when (suffix) {
        "mkv", "webm", "mov", "ts", "mts", "m2ts", "avi", "m4v", "3gp", "3g2", "flv",
        "mpeg", "mpg", "ogv", "vob", "wmv", "asf", "divx", "f4v", "mxf", "m2v", "hevc" -> suffix
        else -> "mp4"
    }
}

internal fun String.isSupportedDownloadUrl(): Boolean {
    val normalized = trim().lowercase()
    if (normalized.startsWith("magnet:")) return false
    // Static DASH has a real representation-download + mux path on Android.
    if (normalized.endsWith(".torrent") || normalized.contains(".torrent?")) return false
    return normalized.startsWith("http://") || normalized.startsWith("https://")
}
