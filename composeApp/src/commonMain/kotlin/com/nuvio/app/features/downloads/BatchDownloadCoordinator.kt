package com.nuvio.app.features.downloads

import com.nuvio.app.features.streams.SmartStreamSettingsRepository
import com.nuvio.app.features.debrid.DebridStreamFacts
import com.nuvio.app.features.debrid.DebridStreamMetadata
import com.nuvio.app.features.debrid.DebridStreamPreferences
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.details.findEmbeddedStreams
import com.nuvio.app.features.details.normalizeSeasonNumber
import com.nuvio.app.features.details.seasonSortKey
import com.nuvio.app.features.streams.StreamBadgePresentation
import com.nuvio.app.features.streams.StreamBadgeSettingsRepository
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.streams.StreamSourceLoader
import com.nuvio.app.features.streams.StreamSourcePrefillSelector
import com.nuvio.app.features.streams.runCatchingUnlessCancelled
import com.nuvio.app.features.watched.releasedEpisodesForSeason
import com.nuvio.app.features.watchprogress.CurrentDateProvider
import com.nuvio.app.features.watchprogress.buildPlaybackVideoId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

@kotlinx.serialization.Serializable
enum class BatchSourceFilter {
    All,
    Nuvio,
    CloudStream,
}

fun StreamItem.isCloudStreamBatchSource(): Boolean =
    addonId.startsWith("cloudstream:", ignoreCase = true)

fun StreamItem.matchesBatchSourceFilter(filter: BatchSourceFilter): Boolean = when (filter) {
    BatchSourceFilter.All -> true
    BatchSourceFilter.Nuvio -> !isCloudStreamBatchSource()
    BatchSourceFilter.CloudStream -> isCloudStreamBatchSource()
}

fun StreamItem.matchesBatchSearchQuery(query: String): Boolean {
    val terms = query.trim().lowercase().split(' ').filter { it.isNotEmpty() }
    if (terms.isEmpty()) return true
    val raw = buildString {
        name?.let { append(it).append(' ') }
        title?.let { append(it).append(' ') }
        description?.let { append(it).append(' ') }
        sourceName?.let { append(it).append(' ') }
        append(streamLabel).append(' ')
        append(addonName).append(' ')
        if (isCloudStreamBatchSource()) append("cloudstream cs3 ")
        behaviorHints.filename?.let { append(it).append(' ') }
        badges.forEach { b -> append(b.name).append(' ') }
    }.lowercase()
    val haystack = buildString {
        append(raw)
        if (raw.contains("2160p") || raw.contains("uhd") || raw.contains("4k")) append(" 4k 2160p uhd")
        if (raw.contains("hevc") || raw.contains("x265") || raw.contains("h265")) append(" hevc x265 h265")
    }
    return terms.all { haystack.contains(it) }
}

internal fun StreamItem.matchesBatchProvider(id: String?, name: String): Boolean =
    if (!id.isNullOrBlank()) addonId == id else addonName.equals(name, ignoreCase = true)

enum class EpisodePlanStatus {
    AlreadyDownloaded,
    AlreadyInProgress,
    Loading,
    Ready,
    NoSourceFound,
}

data class PlannedEpisodeItem(
    val episode: MetaVideo,
    val status: EpisodePlanStatus,
    val streamCandidate: StreamItem? = null,
    val allAvailableStreams: List<StreamItem> = emptyList(),
    val resolutionLabel: String? = null,
    val sizeBytes: Long? = null,
    val isScanningMore: Boolean = false,
    val isWaitingForScan: Boolean = false,
    val userOverridden: Boolean = false,
    val preferredSource: BatchSourcePreference? = null,
    val preferredProviderId: String? = null,
    val preferredProviderName: String? = null,
)

sealed interface BatchDialogStep {
    data object EpisodeSelection : BatchDialogStep
    data class SourceSelection(val seasonIndex: Int) : BatchDialogStep
}

data class PlannedSeasonEpisodes(
    val season: Int,
    val episodes: List<PlannedEpisodeItem> = emptyList(),
    val isPlanning: Boolean = false,
) {
    val readyToDownloadCount: Int
        get() = episodes.count { it.status == EpisodePlanStatus.Ready && it.streamCandidate != null }
}

data class BatchSourceProgress(
    val total: Int, val ready: Int, val waiting: Int, val scanning: Int, val missing: Int, val skipped: Int,
) {
    val pending: Int get() = waiting + scanning
    val canQueue: Boolean get() = pending == 0 && ready > 0
}

data class BatchDownloadPlan(
    val meta: MetaDetails,
    val availableSeasons: List<Int> = emptyList(),
    val episodesBySeason: Map<Int, List<MetaVideo>> = emptyMap(),
    val selectedEpisodeKeys: Set<String> = emptySet(),
    val step: BatchDialogStep = BatchDialogStep.EpisodeSelection,
    /** Seasons with a selected episode, whose sources are picked one season per step. */
    val seasonsToSource: List<Int> = availableSeasons,
    /** The season whose episodes the picker currently lists. */
    val visibleSeason: Int = availableSeasons.firstOrNull() ?: 0,
    val seasonPlans: Map<Int, PlannedSeasonEpisodes> = emptyMap(),
    val isSingleTitle: Boolean = false,
    val sourceFilter: BatchSourceFilter = BatchSourceFilter.All,
    val searchQuery: String = "",
    val sharedSource: BatchSourcePreference? = null,
    val downloadFilters: BatchDownloadFilters = BatchDownloadFilters(),
) {
    val totalSelectedCount: Int
        get() = selectedEpisodeKeys.size

    /** Count every selected episode, including seasons whose scans have not started yet. */
    val sourceProgress: BatchSourceProgress
        get() {
            val accepts = batchStreamPredicate()
            var total = 0; var ready = 0; var waiting = 0; var scanning = 0; var missing = 0; var skipped = 0
            for (season in seasonsToSource) {
                val items = seasonPlans[season]?.episodes.orEmpty().associateBy { it.episode }
                for (episode in episodesBySeason[season].orEmpty()) {
                    if (!isSingleTitle && episode.batchKey(season) !in selectedEpisodeKeys) continue
                    total++
                    val item = items[episode]
                    when {
                        item == null -> waiting++
                        item.isWaitingForScan -> waiting++
                        item.isScanningMore || item.status == EpisodePlanStatus.Loading -> scanning++
                        item.status == EpisodePlanStatus.AlreadyDownloaded || item.status == EpisodePlanStatus.AlreadyInProgress -> skipped++
                        item.status == EpisodePlanStatus.Ready && item.streamCandidate?.let(accepts) == true -> ready++
                        else -> missing++
                    }
                }
            }
            return BatchSourceProgress(total, ready, waiting, scanning, missing, skipped)
        }

    fun isSeasonSelected(season: Int): Boolean =
        episodesBySeason[season].orEmpty().any { it.batchKey(season) in selectedEpisodeKeys }

}

/** Result of [BatchDownloadCoordinator.queuePlan]. */
enum class BatchQueueResult {
    Queued,
    NothingToQueue,
    StillScanning,
    MissingSources,
}

internal fun BatchDownloadPlan.queueBlockReason(allowPartial: Boolean): BatchQueueResult? {
    val progress = sourceProgress
    return when {
        progress.pending > 0 -> BatchQueueResult.StillScanning
        progress.missing > 0 && !allowPartial -> BatchQueueResult.MissingSources
        else -> null
    }
}

fun batchEpisodeKey(season: Int, episode: Int?): String = "${season}_${episode ?: 0}"

fun MetaVideo.batchKey(season: Int): String = batchEpisodeKey(season, episode)

/** Returns the existing non-failed download for this logical episode. */
private fun List<DownloadItem>.downloadFor(logicalKey: String): DownloadItem? =
    firstOrNull { item ->
        // Matches the base key plus any audio-variant suffix (SUB/DUB/DUAL).
        (item.logicalContentKey == logicalKey || item.logicalContentKey.startsWith("$logicalKey|")) &&
            item.status != DownloadStatus.Failed
    }

internal fun findEpisodeDownload(downloads: List<DownloadItem>, metaId: String, episode: MetaVideo, season: Int): DownloadItem? =
    downloads.downloadFor(buildLogicalKey(
        parentMetaId = metaId,
        seasonNumber = episode.episode?.let { episode.season ?: season },
        episodeNumber = episode.episode,
    ))

fun isBatchEpisodeDownloaded(
    currentDownloads: List<DownloadItem>,
    metaId: String,
    episode: MetaVideo,
    season: Int,
): Boolean = findEpisodeDownload(currentDownloads, metaId, episode, season)
    .let { it?.status == DownloadStatus.Completed }

internal fun isBatchEpisodeUnavailable(currentDownloads: List<DownloadItem>, metaId: String, episode: MetaVideo, season: Int): Boolean =
    findEpisodeDownload(currentDownloads, metaId, episode, season) != null

private fun isBatchEpisodeInProgress(
    currentDownloads: List<DownloadItem>,
    metaId: String,
    episode: MetaVideo,
    season: Int,
): Boolean = findEpisodeDownload(currentDownloads, metaId, episode, season)
    .let { it != null && it.status != DownloadStatus.Completed }

/** Short quality label for a stream, e.g. "1080p" or "WEB-DL"; null when nothing is known. */
internal fun DebridStreamFacts.qualityBadge(): String? =
    resolution.label.takeUnless { it == "Unknown" }
        ?: quality.name.replace("_", "-").takeUnless { it == "UNKNOWN" }

/** The ids needed to load and download one planned episode (or a movie). */
internal data class BatchEpisodeTarget(
    val season: Int?,
    val episode: Int?,
    val streamVideoId: String,
) {
    val isSingleTitle: Boolean get() = episode == null
}

internal fun MetaDetails.batchTargetFor(video: MetaVideo, planSeason: Int): BatchEpisodeTarget {
    val isMovie = type.equals("movie", ignoreCase = true)
    val movieVideoId = video.id.takeIf { it.isNotBlank() &&
        !(it.startsWith(id) && Regex(":\\d+:\\d+").matches(it.removePrefix(id)))
    } ?: id
    val episode = video.episode.takeUnless { isMovie }
        ?: return BatchEpisodeTarget(
            season = null,
            episode = null,
            streamVideoId = if (isMovie) movieVideoId else video.id.takeIf { it.isNotBlank() } ?: id,
        )
    val season = video.season ?: planSeason
    val streamVideoId = video.id.takeIf { it.isNotBlank() } ?: buildPlaybackVideoId(
        parentMetaId = id,
        seasonNumber = season,
        episodeNumber = episode,
    )
    return BatchEpisodeTarget(season = season, episode = episode, streamVideoId = streamVideoId)
}

/**
 * Plans and queues downloads from the batch download dialog: several episodes of a series,
 * or a single title such as a movie.
 */
object BatchDownloadCoordinator {
    /** How many episodes may look up sources at once, across all seasons of the open plan. */
    private const val SOURCE_LOAD_PARALLELISM = 2
    // CloudStream search/detail/extraction has an 85s provider budget. Do not cut it
    // off at 25s here; partial results are displayed immediately while scanning.
    private const val SOURCE_LOAD_TIMEOUT_MS = 90_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _activePlan = MutableStateFlow<BatchDownloadPlan?>(null)
    val activePlan: StateFlow<BatchDownloadPlan?> = _activePlan.asStateFlow()

    /**
     * Shared by every season's source lookups: each lookup queries every installed addon and
     * debrid service, so a large season must not fan out into hundreds of parallel requests.
     */
    private val sourceLoadPermits = Semaphore(SOURCE_LOAD_PARALLELISM)

    /** Parent of the open plan's source loading; cancelled when the plan closes. */
    private var planJob: Job? = null
    private val seasonScanJobs = mutableMapOf<Int, Job>()
    private val episodeScanJobs = BatchScanJobs<Pair<Int, MetaVideo>>()
    private val episodeRescanJobs = BatchScanJobs<Pair<Int, MetaVideo>>()


    fun openPlan(
        meta: MetaDetails,
        season: Int = 1,
    ) {
        closePlan()
        planJob = SupervisorJob(scope.coroutineContext[Job])

        val isMovie = meta.type.equals("movie", ignoreCase = true)
        val hasEpisodes = meta.videos.any { it.season != null || it.episode != null }
        val isSingleTitle = isMovie || !hasEpisodes

        if (isSingleTitle) {
            val singleVideo = meta.videos.firstOrNull { it.id == meta.id }
                ?: meta.videos.firstOrNull()
                ?: MetaVideo(
                    id = meta.id,
                    title = meta.name,
                    thumbnail = meta.background ?: meta.poster,
                    season = null,
                    episode = null,
                )
            val titleVideo = if (isMovie) singleVideo.copy(id = meta.batchTargetFor(singleVideo, season).streamVideoId, season = null, episode = null) else singleVideo
            val targetSeason = titleVideo.season ?: season
            _activePlan.value = BatchDownloadPlan(
                downloadFilters = BatchDownloadFilters(languageCode = SmartStreamSettingsRepository.state.value.sourceLanguage.takeIf { it.isNotBlank() }),
                meta = meta,
                availableSeasons = listOf(targetSeason),
                episodesBySeason = mapOf(targetSeason to listOf(titleVideo)),
                selectedEpisodeKeys = setOf(batchEpisodeKey(targetSeason, titleVideo.episode)),
                step = BatchDialogStep.SourceSelection(seasonIndex = 0),
                seasonsToSource = listOf(targetSeason),
                visibleSeason = targetSeason,
                isSingleTitle = true,
            )
            return
        }

        val allSeasonNumbers = meta.videos
            .mapNotNull { it.season }
            .distinct()
            .sortedBy(::seasonSortKey)
            .ifEmpty { listOf(season) }

        val todayIsoDate = CurrentDateProvider.todayIsoDate()
        val episodesBySeason = allSeasonNumbers.associateWith { s ->
            meta.releasedEpisodesForSeason(s, todayIsoDate)
                .filter { it.episode != null }
                .distinctBy { Pair(normalizeSeasonNumber(it.season), it.episode) }
                .sortedBy { it.episode }
        }

        _activePlan.value = BatchDownloadPlan(
            downloadFilters = BatchDownloadFilters(languageCode = SmartStreamSettingsRepository.state.value.sourceLanguage.takeIf { it.isNotBlank() }),
            meta = meta,
            availableSeasons = allSeasonNumbers,
            episodesBySeason = episodesBySeason,
            seasonsToSource = allSeasonNumbers,
            visibleSeason = if (season in allSeasonNumbers) season else allSeasonNumbers.first(),
        )
    }

    fun showSeason(season: Int) {
        _activePlan.update { it?.copy(visibleSeason = season) }
    }

    fun toggleEpisodeSelection(season: Int, episodeNumber: Int) {
        val key = batchEpisodeKey(season, episodeNumber)
        _activePlan.update { current ->
            current?.copy(
                selectedEpisodeKeys = if (key in current.selectedEpisodeKeys) {
                    current.selectedEpisodeKeys - key
                } else {
                    current.selectedEpisodeKeys + key
                },
            )
        }
    }

    fun selectAllForSeason(season: Int) {
        updateSeasonSelection(season) { _, isUnavailable -> !isUnavailable }
    }

    fun selectUnwatchedForSeason(
        season: Int,
        isEpisodeWatched: (MetaVideo) -> Boolean,
    ) {
        updateSeasonSelection(season) { episode, isUnavailable ->
            !isUnavailable && !isEpisodeWatched(episode)
        }
    }

    fun selectNextUnwatchedForSeason(
        season: Int,
        limit: Int,
        isEpisodeWatched: (MetaVideo) -> Boolean,
    ) {
        if (limit <= 0) return
        DownloadsRepository.ensureLoaded()
        val currentDownloads = DownloadsRepository.uiState.value.items
        _activePlan.update { current ->
            if (current == null) return@update null
            val keys = current.selectedEpisodeKeys.toMutableSet()
            val seasonEpisodes = current.episodesBySeason[season].orEmpty()
            // Clear current season keys first, then pick next N unwatched & available
            for (ep in seasonEpisodes) {
                val epNo = ep.episode ?: continue
                keys -= batchEpisodeKey(season, epNo)
            }
            var picked = 0
            for (ep in seasonEpisodes) {
                if (picked >= limit) break
                val epNo = ep.episode ?: continue
                val unavailable = isBatchEpisodeUnavailable(currentDownloads, current.meta.id, ep, season)
                if (!unavailable && !isEpisodeWatched(ep)) {
                    keys += batchEpisodeKey(season, epNo)
                    picked += 1
                }
            }
            current.copy(selectedEpisodeKeys = keys)
        }
    }

    /** Explicit retry also recovers a scan stopped before slower providers answered. */
    fun rescanSeason(season: Int) {
        val previousScans = listOfNotNull(seasonScanJobs.remove(season))
        val session = planJob ?: return
        previousScans.forEach { it.cancel() }
        episodeRescanJobs.keys.filter { it.first == season }.forEach { episodeRescanJobs.remove(it)?.cancel() }
        episodeScanJobs.keys.filter { it.first == season }.forEach { episodeScanJobs.remove(it)?.cancel() }
        scope.launch(session) {
            // Let cancelled workers settle before marking this season as loading again.
            previousScans.joinAll()
            if (planJob !== session) return@launch
            val plan = _activePlan.value ?: return@launch
            updateSeasonPlan(plan.meta.id, season) { seasonPlan ->
                seasonPlan?.copy(isPlanning = false, episodes = seasonPlan.episodes.map { item ->
                    if (item.status == EpisodePlanStatus.AlreadyDownloaded ||
                        item.status == EpisodePlanStatus.AlreadyInProgress) item
                    else if (item.userOverridden) item
                    else item.copy(status = EpisodePlanStatus.Loading, isScanningMore = false, isWaitingForScan = true)
                })
            }
            loadSourcesForSeason(season)
        }
    }

    /** Cancel and reload precisely one episode; never invalidate the rest of the season. */
    fun rescanEpisode(season: Int, episode: MetaVideo) {
        val plan = _activePlan.value ?: return
        val session = planJob ?: return
        val item = plan.seasonPlans[season]?.episodes?.firstOrNull { it.episode == episode } ?: return
        if (item.status in setOf(EpisodePlanStatus.AlreadyDownloaded, EpisodePlanStatus.AlreadyInProgress)) return
        val key = season to episode
        val previousRequest = episodeRescanJobs.remove(key)
        val previous = episodeScanJobs.remove(key)
        previousRequest?.cancel()
        previous?.cancel()
        val request = scope.launch(session, start = CoroutineStart.LAZY) {
            previousRequest?.join()
            previous?.join()
            if (planJob !== session || episodeRescanJobs[key] !== currentCoroutineContext()[Job]) return@launch
            updateEpisode(plan.meta.id, season, episode) {
                it.copy(status = EpisodePlanStatus.Loading, streamCandidate = null, allAvailableStreams = emptyList(),
                    resolutionLabel = null, sizeBytes = null, isScanningMore = false, isWaitingForScan = true,
                    userOverridden = false)
            }
            launchSourceLoading(plan, currentCoroutineContext()[Job]!!, season, listOf(episode), trackSeason = false, forceRefresh = true)
        }
        episodeRescanJobs[key] = request
        request.start()
    }

    fun stopActiveScan() {
        seasonScanJobs.values.forEach { it.cancel() }
        seasonScanJobs.clear()
        episodeRescanJobs.values.forEach { it.cancel() }
        episodeRescanJobs.clear()
        episodeScanJobs.values.forEach { it.cancel() }
        episodeScanJobs.clear()
        _activePlan.update { current ->
            if (current == null) return@update null
            val settledPlans = current.seasonPlans.mapValues { (_, sp) ->
                sp.copy(
                    isPlanning = false,
                    episodes = sp.episodes.map { ep ->
                        when {
                            ep.status == EpisodePlanStatus.Loading && ep.streamCandidate != null ->
                                ep.copy(status = EpisodePlanStatus.Ready, isScanningMore = false, isWaitingForScan = false)
                            ep.status == EpisodePlanStatus.Loading ->
                                ep.copy(status = EpisodePlanStatus.NoSourceFound, isScanningMore = false, isWaitingForScan = false)
                            else -> ep.copy(isScanningMore = false, isWaitingForScan = false)
                        }
                    },
                )
            }
            current.copy(seasonPlans = settledPlans)
        }
    }

    fun applyAddonProviderToSeason(season: Int, preferredAddonName: String, preferredAddonId: String? = null, referenceEpisode: MetaVideo? = null) {
        if (preferredAddonName.isBlank()) return
        val preferredResolution = DownloadsSettingsRepository.preferredResolution.value
        val plan = _activePlan.value ?: return
        updateSeasonPlan(plan.meta.id, season) { seasonPlan ->
            seasonPlan?.copy(
                episodes = seasonPlan.episodes.map { original ->
                    if (original.status == EpisodePlanStatus.AlreadyDownloaded || original.status == EpisodePlanStatus.AlreadyInProgress) return@map original
                    val item = original.copy(preferredProviderId = preferredAddonId, preferredProviderName = preferredAddonName)
                    // Keep the exact source the user chose for the reference episode.
                    if (referenceEpisode != null && item.episode == referenceEpisode) return@map original
                    val matchingProviderStreams = item.allAvailableStreams.filter {
                        it.matchesBatchProvider(preferredAddonId, preferredAddonName)
                    }
                    if (matchingProviderStreams.isEmpty()) {
                        item.copy(streamCandidate = null, resolutionLabel = null, sizeBytes = null,
                            userOverridden = false,
                            status = if (item.isScanningMore || item.status == EpisodePlanStatus.Loading) EpisodePlanStatus.Loading else EpisodePlanStatus.NoSourceFound)
                    } else {
                        val picked = StreamSourcePrefillSelector.selectForBatch(
                            matchingProviderStreams,
                            preferredResolution,
                        )
                        if (picked != null) {
                            item.withSelectedStream(picked.stream, picked.facts, picked.sizeBytes)
                                .copy(userOverridden = true)
                        } else {
                            item
                        }
                    }
                },
            )
        }
    }

    /** Reuse the source preference for every selected episode, never the episode URL. */
    fun applySourceToAllEpisodes(stream: StreamItem, referenceSeason: Int, referenceEpisode: MetaVideo) {
        val preference = BatchSourcePreference.from(stream)
        _activePlan.update { plan ->
            plan?.copy(sharedSource = preference, seasonPlans = plan.seasonPlans.mapValues { (season, seasonPlan) ->
                seasonPlan.copy(episodes = seasonPlan.episodes.map { item ->
                    if (item.status in setOf(EpisodePlanStatus.AlreadyDownloaded, EpisodePlanStatus.AlreadyInProgress) ||
                        (season == referenceSeason && item.episode == referenceEpisode)) item
                    else item.copy(preferredSource = preference, preferredProviderId = null, preferredProviderName = null,
                        userOverridden = false).selectMatchingSource(preference).let { matched ->
                            if (matched.streamCandidate != null) matched.copy(userOverridden = true, isScanningMore = false, isWaitingForScan = false)
                            else matched.copy(status = EpisodePlanStatus.Loading, isWaitingForScan = !matched.isScanningMore)
                        }
                })
            })
        }
        val updated = _activePlan.value ?: return
        updated.seasonPlans.forEach { (season, seasonPlan) ->
            seasonPlan.episodes.filter { it.userOverridden && it.streamCandidate != null }.forEach {
                episodeRescanJobs.remove(season to it.episode)?.cancel()
                episodeScanJobs.remove(season to it.episode)?.cancel()
            }
        }
        // Includes seasons not yet opened; each target resolves its own episode link.
        updated.seasonsToSource.forEach(::loadSourcesForSeason)
    }

    private fun PlannedEpisodeItem.selectMatchingSource(preference: BatchSourcePreference): PlannedEpisodeItem {
        val accepts = _activePlan.value?.batchStreamPredicate() ?: { _: StreamItem -> true }
        val matching = allAvailableStreams.filter { preference.matches(it) && accepts(it) }
        val exact = matching.filter(preference::prefers)
        val selection = StreamSourcePrefillSelector.selectForBatch(exact.ifEmpty { matching },
            DownloadsSettingsRepository.preferredResolution.value)
        return if (selection != null) withSelectedStream(selection.stream, selection.facts, selection.sizeBytes)
        else copy(streamCandidate = null, resolutionLabel = null, sizeBytes = null,
            status = if (isScanningMore || status == EpisodePlanStatus.Loading) EpisodePlanStatus.Loading else EpisodePlanStatus.NoSourceFound)
    }

    fun deselectAllForSeason(season: Int) {
        updateSeasonSelection(season) { _, _ -> false }
    }

    /** Sets each episode of [season] selected or not according to [shouldSelect]. */
    private fun updateSeasonSelection(
        season: Int,
        shouldSelect: (episode: MetaVideo, isUnavailable: Boolean) -> Boolean,
    ) {
        DownloadsRepository.ensureLoaded()
        val currentDownloads = DownloadsRepository.uiState.value.items
        _activePlan.update { current ->
            if (current == null) return@update null
            val keys = current.selectedEpisodeKeys.toMutableSet()
            for (episode in current.episodesBySeason[season].orEmpty()) {
                val key = batchEpisodeKey(season, episode.episode ?: continue)
                val unavailable = isBatchEpisodeUnavailable(currentDownloads, current.meta.id, episode, season)
                if (shouldSelect(episode, unavailable)) keys += key else keys -= key
            }
            current.copy(selectedEpisodeKeys = keys)
        }
    }

    internal fun selectKeys(keys: Set<String>) {
        _activePlan.update { it?.copy(selectedEpisodeKeys = keys) }
    }

    internal fun applyMappings(rows: Map<Int, PlannedSeasonEpisodes>, filters: BatchDownloadFilters) {
        _activePlan.update { it?.copy(seasonPlans = rows, downloadFilters = filters,
            sourceFilter = BatchSourceFilter.All, searchQuery = "") }
    }

    fun continueToSourceSelection() {
        val plan = _activePlan.value ?: return
        val seasonsToSource = plan.availableSeasons.filter(plan::isSeasonSelected)
        if (seasonsToSource.isEmpty()) return

        _activePlan.update {
            it?.copy(
                seasonsToSource = seasonsToSource,
                step = BatchDialogStep.SourceSelection(seasonIndex = 0),
            )
        }
        // Preferences are selected before discovery is admitted.
    }

    fun startSourceSearch() {
        val plan = _activePlan.value ?: return
        plan.seasonsToSource.filter { it !in plan.seasonPlans }.forEach(::loadSourcesForSeason)
    }

    private fun loadSourcesForSeason(season: Int) {
        val plan = _activePlan.value ?: return
        val parentJob = planJob ?: return
        val existingPlan = plan.seasonPlans[season]
        if (existingPlan?.isPlanning == true) return

        DownloadsRepository.ensureLoaded()
        val currentDownloads = DownloadsRepository.uiState.value.items
        val previousItems = existingPlan?.episodes.orEmpty().associateBy { it.episode }
        val initialItems = buildInitialPlannedItems(plan, season, currentDownloads, previousItems)
        if (initialItems.isEmpty()) return
        val episodesToLoad = initialItems.filter { it.status == EpisodePlanStatus.Loading }.map { it.episode }
        updateSeasonPlan(plan.meta.id, season) {
            PlannedSeasonEpisodes(season = season, episodes = initialItems, isPlanning = episodesToLoad.isNotEmpty())
        }
        if (episodesToLoad.isEmpty()) return

        launchSourceLoading(plan, parentJob, season, episodesToLoad)
    }

    private fun buildInitialPlannedItems(
        plan: BatchDownloadPlan,
        season: Int,
        currentDownloads: List<DownloadItem>,
        previousItems: Map<MetaVideo, PlannedEpisodeItem>,
    ): List<PlannedEpisodeItem> = plan.episodesBySeason[season].orEmpty().filter { episode ->
        plan.isSingleTitle || episode.batchKey(season) in plan.selectedEpisodeKeys
    }.map { episode ->
            val isDownloaded = isBatchEpisodeDownloaded(currentDownloads, plan.meta.id, episode, season)
            val inProgress = isBatchEpisodeInProgress(currentDownloads, plan.meta.id, episode, season)
            val previous = previousItems[episode]
            when {
                isDownloaded -> PlannedEpisodeItem(episode, EpisodePlanStatus.AlreadyDownloaded)
                inProgress -> PlannedEpisodeItem(episode, EpisodePlanStatus.AlreadyInProgress)
                previous != null -> previous
                else -> PlannedEpisodeItem(episode, EpisodePlanStatus.Loading, preferredSource = plan.sharedSource, isWaitingForScan = true)
            }
        }

    private fun applyStreamListToEpisode(
        metaId: String,
        season: Int,
        episode: MetaVideo,
        streams: List<StreamItem>,
        preferredResolution: DownloadPreferredResolution,
        isFinal: Boolean,
    ) {
        val presented = StreamBadgePresentation.applyToStreams(
            streams,
            StreamBadgeSettingsRepository.snapshot(),
        )
        val currentPlan = _activePlan.value
        val activeFilter = currentPlan?.sourceFilter ?: BatchSourceFilter.All
        val activeQuery = currentPlan?.searchQuery.orEmpty()
        val advancedFilter = batchDownloadFilterPredicate(currentPlan?.downloadFilters ?: BatchDownloadFilters())
        val matchingStreams = presented.filter {
            it.matchesBatchSourceFilter(activeFilter) && it.matchesBatchSearchQuery(activeQuery) &&
                advancedFilter(it)
        }
        val filteredStreams = rankBatchCandidates(matchingStreams, currentPlan?.downloadFilters ?: BatchDownloadFilters()).take(64)
        val presentedStreams = (filteredStreams + presented.take(64)).distinct().take(96)
        val selection = selectPreferredBatchStream(filteredStreams, preferredResolution, currentPlan?.downloadFilters ?: BatchDownloadFilters())

        updateEpisode(metaId, season, episode) { item ->
            val preferred = item.preferredProviderName?.let { provider ->
                StreamSourcePrefillSelector.selectForBatch(filteredStreams.filter {
                    it.matchesBatchProvider(item.preferredProviderId, provider)
                }, preferredResolution)
            }
            when {
                item.status == EpisodePlanStatus.AlreadyDownloaded ||
                    item.status == EpisodePlanStatus.AlreadyInProgress -> item
                item.preferredSource != null && !item.userOverridden -> item.copy(
                    allAvailableStreams = presentedStreams, isScanningMore = !isFinal,
                    status = if (isFinal) EpisodePlanStatus.NoSourceFound else EpisodePlanStatus.Loading,
                ).selectMatchingSource(item.preferredSource).let { matched ->
                    if (matched.streamCandidate != null) matched.copy(userOverridden = true, isScanningMore = false, isWaitingForScan = false)
                    else matched
                }
                preferred != null -> item.withSelectedStream(preferred.stream, preferred.facts, preferred.sizeBytes)
                    .copy(allAvailableStreams = presentedStreams, isScanningMore = !isFinal, userOverridden = true)
                item.preferredProviderName != null -> item.copy(
                    streamCandidate = null, resolutionLabel = null, sizeBytes = null,
                    allAvailableStreams = presentedStreams, isScanningMore = !isFinal,
                    status = if (isFinal) EpisodePlanStatus.NoSourceFound else EpisodePlanStatus.Loading,
                )
                item.userOverridden && item.streamCandidate != null && currentPlan?.acceptsBatchStream(item.streamCandidate) != false -> {
                    item.copy(
                        allAvailableStreams = presentedStreams,
                        isScanningMore = false,
                        isWaitingForScan = false,
                        status = EpisodePlanStatus.Ready,
                    )
                }
                selection != null -> {
                    item.withSelectedStream(selection.stream, selection.facts, selection.sizeBytes)
                        .copy(
                            allAvailableStreams = presentedStreams,
                            isScanningMore = !isFinal,
                        )
                }
                !isFinal -> {
                    item.copy(
                        allAvailableStreams = presentedStreams,
                        isScanningMore = true,
                    )
                }
                else -> {
                    item.copy(
                        streamCandidate = null,
                        resolutionLabel = null,
                        sizeBytes = null,
                        allAvailableStreams = presentedStreams,
                        isScanningMore = false,
                        status = EpisodePlanStatus.NoSourceFound,
                    )
                }
            }
        }
    }

    private fun launchSourceLoading(
        plan: BatchDownloadPlan,
        parentJob: Job,
        season: Int,
        episodesToLoad: List<MetaVideo>,
        trackSeason: Boolean = true,
        forceRefresh: Boolean = false,
    ) {
        val sourceSession = planJob
        val scan = scope.launch(parentJob, start = CoroutineStart.LAZY) {
            val scanSession = currentCoroutineContext()[Job]!!
            val preferredResolution = DownloadsSettingsRepository.preferredResolution.value
            try {
            for (chunk in episodesToLoad.chunked(SOURCE_LOAD_PARALLELISM)) {
            val workers = chunk.filter { episode ->
                _activePlan.value?.seasonPlans?.get(season)?.episodes?.firstOrNull { it.episode == episode }?.status == EpisodePlanStatus.Loading &&
                    (!trackSeason || episodeRescanJobs[season to episode]?.isActive != true)
            }.map { episode ->
                val worker = launch(Dispatchers.Default, start = CoroutineStart.LAZY) {
                    val workerSession = currentCoroutineContext()[Job]!!
                    fun ownsScan() = planJob === sourceSession && scanSession.isActive && workerSession.isActive &&
                        episodeScanJobs[season to episode] === workerSession
                    try {
                        sourceLoadPermits.withPermit {
                            if (!ownsScan()) return@withPermit
                            updateEpisode(plan.meta.id, season, episode) {
                                it.copy(isWaitingForScan = false, isScanningMore = true)
                            }
                            val target = plan.meta.batchTargetFor(episode, season)
                            val finalStreams = runCatchingUnlessCancelled {
                                scanBatchEpisodeSources(
                                    timeoutMs = SOURCE_LOAD_TIMEOUT_MS,
                                    isUsable = {
                                        _activePlan.value?.seasonPlans?.get(season)?.episodes
                                            ?.firstOrNull { it.episode == episode }?.streamCandidate != null
                                    },
                                    onProgress = { partialStreams ->
                                        if (ownsScan() && partialStreams.isNotEmpty()) {
                                            applyStreamListToEpisode(plan.meta.id, season, episode, partialStreams, preferredResolution, false)
                                            val item = _activePlan.value?.seasonPlans?.get(season)?.episodes?.firstOrNull { it.episode == episode }
                                            if (item?.preferredSource != null && item.userOverridden && item.streamCandidate != null) {
                                                workerSession.cancel()
                                            }
                                        }
                                    },
                                ) { progress ->
                                    StreamSourceLoader.loadStreams(
                                        type = plan.meta.type, videoId = target.streamVideoId,
                                        season = target.season, episode = target.episode,
                                        embeddedStreams = plan.meta.findEmbeddedStreams(target.streamVideoId),
                                        timeoutMs = SOURCE_LOAD_TIMEOUT_MS, meta = plan.meta,
                                        parentMetaId = plan.meta.id, includeOtherSourcesWithEmbedded = true,
                                        onProgress = progress, forceRefresh = forceRefresh,
                                    )
                                }
                            }.getOrElse {
                                _activePlan.value?.seasonPlans?.get(season)?.episodes
                                    ?.firstOrNull { it.episode == episode }?.allAvailableStreams.orEmpty()
                            }
                            if (ownsScan()) applyStreamListToEpisode(
                                plan.meta.id, season, episode, finalStreams, preferredResolution, true,
                            )
                        }
                    } finally {
                        // Includes cancellation while waiting for a permit. A manual choice wins.
                        if (planJob === sourceSession && scanSession.isActive && episodeScanJobs[season to episode] === workerSession) updateEpisode(plan.meta.id, season, episode) {
                            it.copy(status = if (it.streamCandidate != null) EpisodePlanStatus.Ready else EpisodePlanStatus.NoSourceFound,
                                isScanningMore = false, isWaitingForScan = false)
                        }
                    }
                }
                episodeScanJobs[season to episode] = worker
                worker.start()
                episode to worker
            }
            try {
                workers.map { it.second }.joinAll()
            } finally {
                workers.forEach { (episode, worker) ->
                    if (episodeScanJobs[season to episode] === worker) episodeScanJobs.remove(season to episode)
                }
            }
            }
            } finally {
                if (seasonScanJobs[season] === scanSession) seasonScanJobs.remove(season)
                if (trackSeason && planJob === sourceSession && scanSession.isActive) {
                    updateSeasonPlan(plan.meta.id, season) { it?.copy(isPlanning = false) }
                }
            }
            if (planJob === sourceSession && scanSession.isActive && trackSeason) loadSourcesForSeason(season)
        }
        if (trackSeason) seasonScanJobs[season] = scan
        scan.start()
    }

    private fun applyFilterAndQuery(filter: BatchSourceFilter, query: String,
        advanced: BatchDownloadFilters = _activePlan.value?.downloadFilters ?: BatchDownloadFilters()) {
        val preferredResolution = DownloadsSettingsRepository.preferredResolution.value
        val advancedFilter = batchDownloadFilterPredicate(advanced)
        _activePlan.update { current ->
            if (current == null || (current.sourceFilter == filter && current.searchQuery == query && current.downloadFilters == advanced)) {
                return@update current
            }
            val updatedPlans = current.seasonPlans.mapValues { (_, seasonPlan) ->
                seasonPlan.copy(
                    episodes = seasonPlan.episodes.map { item ->
                        if (item.status == EpisodePlanStatus.AlreadyDownloaded ||
                            item.status == EpisodePlanStatus.AlreadyInProgress ||
                            (item.userOverridden && item.streamCandidate?.let { it.matchesBatchSourceFilter(filter) && it.matchesBatchSearchQuery(query) && advancedFilter(it) } == true) ||
                            (item.status == EpisodePlanStatus.Loading && item.allAvailableStreams.isEmpty())
                        ) {
                            item
                        } else {
                            val filtered = item.allAvailableStreams.filter {
                                it.matchesBatchSourceFilter(filter) && it.matchesBatchSearchQuery(query) && advancedFilter(it) &&
                                    (item.preferredSource?.matches(it) != false)
                            }
                            val selection = selectPreferredBatchStream(filtered, preferredResolution, advanced)
                            if (selection == null) {
                                item.copy(
                                    streamCandidate = null,
                                    resolutionLabel = null,
                                    sizeBytes = null,
                                    status = EpisodePlanStatus.NoSourceFound,
                                )
                            } else {
                                item.withSelectedStream(selection.stream, selection.facts, selection.sizeBytes)
                            }
                        }
                    },
                )
            }
            current.copy(sourceFilter = filter, searchQuery = query, downloadFilters = advanced, seasonPlans = updatedPlans)
        }
    }

    fun setDownloadFilters(filters: BatchDownloadFilters) {
        val current = _activePlan.value ?: return
        if (current.downloadFilters.languageCode != filters.languageCode) {
            SmartStreamSettingsRepository.update { it.copy(sourceLanguage = filters.languageCode.orEmpty()) }
        }
        applyFilterAndQuery(current.sourceFilter, current.searchQuery, filters)
    }

    fun setSourceFilter(filter: BatchSourceFilter) {
        val currentQuery = _activePlan.value?.searchQuery.orEmpty()
        applyFilterAndQuery(filter, currentQuery)
    }

    fun setSearchQuery(query: String) {
        val currentFilter = _activePlan.value?.sourceFilter ?: BatchSourceFilter.All
        applyFilterAndQuery(currentFilter, query)
    }

    fun overrideEpisodeStream(season: Int, episode: MetaVideo, stream: StreamItem) {
        val plan = _activePlan.value ?: return
        if (!plan.acceptsBatchStream(stream)) return
        val facts = DebridStreamMetadata.facts(stream, DebridStreamPreferences())
        updateEpisode(plan.meta.id, season, episode) {
            it.withSelectedStream(stream, facts, StreamSourcePrefillSelector.sizeBytes(stream))
                .copy(userOverridden = true, preferredSource = null, preferredProviderId = null, preferredProviderName = null,
                    isScanningMore = false, isWaitingForScan = false)
        }
        episodeRescanJobs.remove(season to episode)?.cancel()
        episodeScanJobs.remove(season to episode)?.cancel()
    }

    private fun PlannedEpisodeItem.withSelectedStream(stream: StreamItem, facts: DebridStreamFacts, sizeBytes: Long? = null) = copy(
        streamCandidate = stream,
        resolutionLabel = facts.qualityBadge(),
        sizeBytes = sizeBytes ?: StreamSourcePrefillSelector.sizeBytes(stream),
        status = EpisodePlanStatus.Ready,
    )

    /**
     * Updates one season of the open plan. Ignored when the open plan is for another title,
     * so late results from a closed plan can't land in a new one.
     */
    private fun updateSeasonPlan(
        metaId: String,
        season: Int,
        transform: (PlannedSeasonEpisodes?) -> PlannedSeasonEpisodes?,
    ) {
        _activePlan.update { current ->
            if (current == null || current.meta.id != metaId) return@update current
            val updated = transform(current.seasonPlans[season]) ?: return@update current
            current.copy(seasonPlans = current.seasonPlans + (season to updated))
        }
    }

    private fun updateEpisode(
        metaId: String,
        season: Int,
        episode: MetaVideo,
        transform: (PlannedEpisodeItem) -> PlannedEpisodeItem,
    ) {
        updateSeasonPlan(metaId, season) { seasonPlan ->
            seasonPlan?.copy(
                episodes = seasonPlan.episodes.map { if (it.episode == episode) transform(it) else it },
            )
        }
    }

    fun goToSeasonIndex(index: Int) {
        val plan = _activePlan.value ?: return
        if (index !in plan.seasonsToSource.indices) return
        val season = plan.seasonsToSource[index]
        _activePlan.update { it?.copy(step = BatchDialogStep.SourceSelection(seasonIndex = index)) }
        loadSourcesForSeason(season)
    }

    fun goToEpisodeSelection() {
        _activePlan.update { it?.copy(step = BatchDialogStep.EpisodeSelection) }
    }

    /** Closes the dialog and queues every planned episode that has a source. */
    fun queuePlan(allowPartial: Boolean = false): BatchQueueResult {
        val plan = _activePlan.value ?: return BatchQueueResult.NothingToQueue
        // Never cancel 46 pending episodes just because two rows already have links.
        plan.queueBlockReason(allowPartial)?.let { return it }
        val accepts = plan.batchStreamPredicate()
        val itemsToQueue = plan.seasonsToSource
            .flatMap { season ->
                plan.seasonPlans[season]?.episodes.orEmpty().mapNotNull { item ->
                    val key = item.episode.batchKey(season)
                    if (!plan.isSingleTitle && key !in plan.selectedEpisodeKeys) return@mapNotNull null
                    item.streamCandidate?.takeIf { item.status == EpisodePlanStatus.Ready && accepts(it) }
                        ?.let { stream -> BatchQueueItem(season, item.episode, stream) }
                }
            }
            .sortedWith(compareBy({ it.episode.season ?: 0 }, { it.episode.episode ?: 0 }))

        if (itemsToQueue.isEmpty()) return BatchQueueResult.NothingToQueue
        closePlan()
        BatchDownloadQueuer.queue(plan.meta, itemsToQueue, plan.downloadFilters, plan.sourceFilter)
        return BatchQueueResult.Queued
    }

    fun closePlan() {
        seasonScanJobs.values.forEach { it.cancel() }
        seasonScanJobs.clear()
        episodeRescanJobs.values.forEach { it.cancel() }
        episodeRescanJobs.clear()
        episodeScanJobs.values.forEach { it.cancel() }
        episodeScanJobs.clear()
        planJob?.cancel()
        planJob = null
        _activePlan.value = null
    }

    fun clearLocalState() {
        closePlan()
        BatchDownloadQueuer.clearLocalState()
    }
}

private fun selectPreferredBatchStream(streams: List<StreamItem>, resolution: DownloadPreferredResolution, filters: BatchDownloadFilters): com.nuvio.app.features.streams.StreamSelectionResult? {
    if (filters.priority == "Best match") return StreamSourcePrefillSelector.selectForBatch(streams, resolution)
    return rankBatchCandidates(streams, filters).firstNotNullOfOrNull { StreamSourcePrefillSelector.selectForBatch(listOf(it), resolution) }
}
