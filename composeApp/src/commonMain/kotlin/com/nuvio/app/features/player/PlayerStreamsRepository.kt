package com.nuvio.app.features.player

import com.nuvio.app.features.streams.StreamItem
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import co.touchlab.kermit.Logger
import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.core.build.AppFeaturePolicy
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.addons.buildAddonResourceUrl
import com.nuvio.app.features.addons.enabledAddons
import com.nuvio.app.features.addons.fetchAddonResponseText
import com.nuvio.app.features.debrid.DebridSettingsRepository
import com.nuvio.app.features.debrid.DebridStreamPresentation
import com.nuvio.app.features.debrid.DirectDebridStreamPreparer
import com.nuvio.app.features.debrid.LocalDebridAvailabilityService
import com.nuvio.app.features.details.MetaDetailsRepository
import com.nuvio.app.features.plugins.PluginRepository
import com.nuvio.app.features.plugins.PluginsUiState
import com.nuvio.app.features.plugins.pluginContentId
import com.nuvio.app.features.servers.ServerStreams
import com.nuvio.app.features.streams.AddonStreamGroup
import com.nuvio.app.features.streams.InstalledStreamAddonTarget
import com.nuvio.app.features.streams.StreamAutoPlaySelector
import com.nuvio.app.features.streams.StreamBadgePresentation
import com.nuvio.app.features.streams.StreamBadgeSettingsRepository
import com.nuvio.app.features.streams.StreamLoadCompletion
import com.nuvio.app.features.streams.StreamParser
import com.nuvio.app.features.streams.StreamsUiState
import com.nuvio.app.features.streams.runCatchingUnlessCancelled
import com.nuvio.app.features.streams.sortedForGroupedDisplay
import com.nuvio.app.features.streams.streamAddonInstanceId
import com.nuvio.app.features.streams.supportsStream
import com.nuvio.app.features.streams.toEmptyStateReason
import com.nuvio.app.features.streams.toPluginProviderGroups
import com.nuvio.app.features.streams.toStreamItem
import com.nuvio.app.features.cloudstream.CloudStreamLiveLinkHub
import com.nuvio.app.features.cloudstream.CloudStreamRepository
import com.nuvio.app.features.cloudstream.parseCloudStreamRouteId
import com.nuvio.app.features.streams.buildCloudStreamSearchRequest
import com.nuvio.app.features.streams.cloudStreamProviderGroupsForRequest
import com.nuvio.app.features.streams.loadCloudStreamRouteProgressive
import com.nuvio.app.features.streams.resolveCloudStreamProviderStreams
import com.nuvio.app.features.streams.cloudStreamSourcesToStreamItems
import com.nuvio.app.features.streams.StreamsRepository
import com.nuvio.app.features.usenet.BuiltInUsenetOrder
import com.nuvio.app.features.usenet.UsenetPlayback
import com.nuvio.app.features.usenet.UsenetRepository
import com.nuvio.app.features.usenet.UsenetStreamSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.getString

/**
 * Dedicated stream fetcher for use inside the player (sources & episodes panels).
 * Uses its own state so it doesn't interfere with the main [StreamsRepository].
 */
object PlayerStreamsRepository {
    private const val PLAYER_STREAM_PROVIDER_TIMEOUT_MS = 120_000L
    private val log = Logger.withTag("PlayerStreamsRepo")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val cloudStreamSemaphore = Semaphore(8)

    // source panel
    private val _sourceState = MutableStateFlow(StreamsUiState())
    val sourceState: StateFlow<StreamsUiState> = _sourceState.asStateFlow()
    private var sourceJob: Job? = null
    private var sourceRequestKey: String? = null

    // episode streams panel
    private val _episodeStreamsState = MutableStateFlow(StreamsUiState())
    val episodeStreamsState: StateFlow<StreamsUiState> = _episodeStreamsState.asStateFlow()
    private var episodeStreamsJob: Job? = null
    private var episodeStreamsRequestKey: String? = null

    init {
        // A release that just failed for good, or played, is relabelled and moved in both panels.
        scope.launch {
            UsenetPlayback.outcomeChanges.drop(1).collect {
                for (state in listOf(_sourceState, _episodeStreamsState)) {
                    state.update { current ->
                        val groups = UsenetPlayback.arrangeOutcomes(current.groups)
                        if (groups === current.groups) current else current.copy(groups = groups)
                    }
                }
            }
        }
    }

    /** [parentMetaId] is the title's own id, which built-in Usenet maps an anime catalog's episode by. */
    fun loadSources(
        type: String,
        videoId: String,
        parentMetaId: String? = null,
        parentMetaType: String? = null,
        season: Int? = null,
        episode: Int? = null,
        searchTitle: String? = null,
        forceRefresh: Boolean = false,
    ) {
        fetchStreams(
            type = type,
            videoId = videoId,
            parentMetaId = parentMetaId,
            parentMetaType = parentMetaType,
            season = season,
            episode = episode,
            searchTitle = searchTitle,
            forceRefresh = forceRefresh,
            stateFlow = _sourceState,
            requestKeyHolder = { sourceRequestKey },
            setRequestKey = { sourceRequestKey = it },
            jobHolder = { sourceJob },
            setJob = { sourceJob = it },
        )
    }

    fun loadEpisodeStreams(
        type: String,
        videoId: String,
        parentMetaId: String? = null,
        parentMetaType: String? = null,
        season: Int? = null,
        episode: Int? = null,
        searchTitle: String? = null,
        forceRefresh: Boolean = false,
    ) {
        fetchStreams(
            type = type,
            videoId = videoId,
            parentMetaId = parentMetaId,
            parentMetaType = parentMetaType,
            season = season,
            episode = episode,
            searchTitle = searchTitle,
            forceRefresh = forceRefresh,
            stateFlow = _episodeStreamsState,
            requestKeyHolder = { episodeStreamsRequestKey },
            setRequestKey = { episodeStreamsRequestKey = it },
            jobHolder = { episodeStreamsJob },
            setJob = { episodeStreamsJob = it },
        )
    }

    suspend fun awaitEpisodeStreams(
        type: String,
        videoId: String,
        season: Int?,
        episode: Int?,
        parentMetaId: String?,
        timeoutMs: Long,
    ): List<StreamItem> {
        val requestKey = withContext(Dispatchers.Main.immediate) {
            loadEpisodeStreams(
                type = type,
                videoId = videoId,
                season = season,
                episode = episode,
                parentMetaId = parentMetaId,
            )
            episodeStreamsRequestKey
        }
        withTimeoutOrNull(timeoutMs) {
            _episodeStreamsState.first { state ->
                episodeStreamsRequestKey != requestKey ||
                    state.emptyStateReason != null ||
                    (state.groups.isNotEmpty() && !state.isAnyLoading)
            }
        }
        if (episodeStreamsRequestKey != requestKey) return emptyList()
        return _episodeStreamsState.value.groups.flatMap { it.streams }
    }

    fun stopSourcesLoading() {
        PluginRepository.setLocalPluginSearchPaused(true)
        cancelSourceJob()
        if (episodeStreamsJob?.isActive != true) {
            CloudStreamLiveLinkHub.notifyPlaybackStarted()
        }
    }

    fun pauseSearchForPlayback() {
        PluginRepository.setLocalPluginSearchPaused(true)
        cancelSourceJob()
        cancelEpisodeStreamsJob()
        CloudStreamLiveLinkHub.notifyPlaybackStarted()
    }

    private fun cancelSourceJob() {
        val job = sourceJob ?: return
        sourceJob = null
        // Closing a fully loaded panel should reuse its results on the next open.
        // An interrupted search is invalidated and can be restarted normally.
        if (job.isCompleted && !_sourceState.value.isAnyLoading) return
        job.cancel()
        sourceRequestKey = null
        _sourceState.update { current ->
            current.copy(
                isAnyLoading = false,
                groups = current.groups.map { group ->
                    if (group.isLoading) group.copy(isLoading = false) else group
                },
            )
        }
    }

    private fun cancelEpisodeStreamsJob() {
        val job = episodeStreamsJob ?: return
        job.cancel()
        episodeStreamsJob = null
        // Keep requestKey and loaded results intact so that a preloaded next
        // episode cache hit is not discarded when the current episode starts
        // playback (pauseSearchForPlayback). Only clear if still loading.
        val current = _episodeStreamsState.value
        if (current.isAnyLoading) {
            episodeStreamsRequestKey = null
            _episodeStreamsState.update {
                it.copy(
                    isAnyLoading = false,
                    groups = it.groups.map { group ->
                        if (group.isLoading) group.copy(isLoading = false) else group
                    },
                )
            }
        }
    }

    fun selectSourceFilter(addonId: String?) {
        _sourceState.update { it.copy(selectedFilter = addonId) }
    }

    fun selectEpisodeStreamsFilter(addonId: String?) {
        _episodeStreamsState.update { it.copy(selectedFilter = addonId) }
    }

    fun clearEpisodeStreams() {
        PluginRepository.setLocalPluginSearchPaused(true)
        episodeStreamsJob?.cancel()
        episodeStreamsRequestKey = null
        _episodeStreamsState.value = StreamsUiState()
    }

    fun clearAll() {
        PluginRepository.setLocalPluginSearchPaused(true)
        sourceJob?.cancel()
        sourceRequestKey = null
        _sourceState.value = StreamsUiState()
        clearEpisodeStreams()
    }

    private fun fetchStreams(
        type: String,
        videoId: String,
        parentMetaId: String? = null,
        parentMetaType: String? = null,
        season: Int?,
        episode: Int?,
        searchTitle: String? = null,
        forceRefresh: Boolean,
        stateFlow: MutableStateFlow<StreamsUiState>,
        requestKeyHolder: () -> String?,
        setRequestKey: (String?) -> Unit,
        jobHolder: () -> Job?,
        setJob: (Job) -> Unit,
    ) {
        val pluginUiState = if (AppFeaturePolicy.pluginsEnabled) {
            PluginRepository.initialize()
            PluginRepository.uiState.value
        } else {
            PluginsUiState(pluginsEnabled = false)
        }
        CloudStreamRepository.initialize()
        val initialCloudStreamSearchRequest = buildCloudStreamSearchRequest(
            type = type,
            videoId = videoId,
            parentMetaId = parentMetaId,
            parentMetaType = parentMetaType,
            season = season,
            episode = episode,
            searchTitle = searchTitle,
        )
        val cloudStreamSearchRequest = initialCloudStreamSearchRequest
        val cloudStreamProviderGroups = if (AppFeaturePolicy.pluginsEnabled) {
            cloudStreamProviderGroupsForRequest(type, cloudStreamSearchRequest)
        } else {
            emptyList()
        }
        val requestKey = "$type::$videoId::$season::$episode::pluginsGrouped=${pluginUiState.groupStreamsByRepository}::cloudTarget=${cloudStreamSearchRequest?.cacheKey.orEmpty()}::providers=${cloudStreamProviderGroups.map { it.providerId }}"
        PluginRepository.setLocalPluginSearchPaused(false)
        val current = stateFlow.value
        val cachedKey = requestKeyHolder()
        if (
            !forceRefresh &&
            cachedKey == requestKey &&
            (current.isAnyLoading || current.groups.none { it.addonId.startsWith("cloudstream:") && it.streams.isEmpty() }) &&
            (current.groups.isNotEmpty() || current.emptyStateReason != null || current.isAnyLoading)
        ) {
            return
        }

        setRequestKey(requestKey)
        jobHolder()?.cancel()
        stateFlow.value = StreamsUiState(requestToken = requestKey)

        InAppLogger.info(
            "Streams/PlayerStreamsRepository",
            "Loading player streams type=$type id=$videoId season=${season ?: -1} episode=${episode ?: -1} force=$forceRefresh",
        )

        val streamBadgeRules = StreamBadgeSettingsRepository.snapshot()
        val embeddedStreams = MetaDetailsRepository.findEmbeddedStreams(videoId)
        // Embedded links are immediately usable while other providers resolve.
        val embeddedGroup = if (embeddedStreams.isNotEmpty()) {
            val group = AddonStreamGroup(
                addonName = embeddedStreams.first().addonName,
                addonId = "embedded",
                streams = embeddedStreams,
                isLoading = false,
            )
            StreamBadgePresentation.apply(groups = listOf(group), rules = streamBadgeRules).firstOrNull() ?: group
        } else null
        if (embeddedGroup != null && (cloudStreamProviderGroups.isEmpty() || cloudStreamSearchRequest == null)) {
            val available = listOfNotNull(embeddedGroup)
            stateFlow.value = StreamsUiState(
                requestToken = requestKey,
                groups = available, activeAddonIds = available.map { it.addonId }.toSet(),
                isAnyLoading = false, autoPlayDecided = true,
            )
            return
        }

        val cloudStreamRoute = parseCloudStreamRouteId(videoId)
            ?: parentMetaId?.takeIf { type == "movie" }?.let { parseCloudStreamRouteId(it) }
        if (cloudStreamRoute != null) {
            CloudStreamRepository.initialize()
            val providerItem = CloudStreamRepository.uiState.value.plugins
                .firstOrNull { it.metadata.id.value == cloudStreamRoute.providerId }
            val providerName = providerItem?.metadata?.name ?: "CloudStream"
            val providerAddonId = com.nuvio.app.features.streams.cloudStreamAddonId(cloudStreamRoute.providerId)
            stateFlow.value = StreamsUiState(
                requestToken = requestKey,
                groups = listOf(
                    AddonStreamGroup(
                        addonName = providerName,
                        addonId = providerAddonId,
                        streams = emptyList(),
                        isLoading = true,
                    ),
                ),
                activeAddonIds = setOf(providerAddonId),
                isAnyLoading = true,
            )
            val job = scope.launch {
                CloudStreamLiveLinkHub.onPlayerLoadStarted()
                val result = try {
                    loadCloudStreamRouteProgressive(
                        providerId = cloudStreamRoute.providerId,
                        providerName = providerName,
                        linkData = cloudStreamRoute.data,
                        forceRefresh = forceRefresh,
                        onProgress = { partialStreams ->
                            if (requestKeyHolder() != requestKey || partialStreams.isEmpty()) return@loadCloudStreamRouteProgressive
                            val presentedPartial = StreamBadgePresentation.apply(
                                groups = listOf(
                                    AddonStreamGroup(
                                        addonName = providerName,
                                        addonId = providerAddonId,
                                        streams = partialStreams.sortedForGroupedDisplay(),
                                        isLoading = true,
                                    ),
                                ),
                                rules = streamBadgeRules,
                            )
                            stateFlow.update { current ->
                                val existing = current.groups.firstOrNull { it.addonId == providerAddonId }
                                if (existing != null && !existing.isLoading) return@update current
                                current.copy(
                                    groups = presentedPartial,
                                    activeAddonIds = setOf(providerAddonId),
                                    isAnyLoading = true,
                                    emptyStateReason = null,
                                )
                            }
                        },
                    )
                } finally {
                    CloudStreamLiveLinkHub.onPlayerLoadFinished()
                }
                if (requestKeyHolder() != requestKey) return@launch
                result.fold(
                    onSuccess = { rawStreams ->
                        val streams = rawStreams.sortedForGroupedDisplay()
                        val presentedGroup = StreamBadgePresentation.apply(
                            groups = listOf(
                                AddonStreamGroup(
                                    addonName = providerName,
                                    addonId = providerAddonId,
                                    streams = streams,
                                    isLoading = false,
                                    error = if (streams.isEmpty()) "No links found" else null,
                                ),
                            ),
                            rules = streamBadgeRules,
                        )
                        stateFlow.value = StreamsUiState(
                requestToken = requestKey,
                            groups = presentedGroup,
                            activeAddonIds = setOf(providerAddonId),
                            isAnyLoading = false,
                            emptyStateReason = if (streams.isEmpty()) com.nuvio.app.features.streams.StreamsEmptyStateReason.NoStreamsFound else null,
                        )
                    },
                    onFailure = { error ->
                        log.w(error) { "CloudStream link resolution failed provider=${cloudStreamRoute.providerId}" }
                        stateFlow.value = StreamsUiState(
                requestToken = requestKey,
                            groups = listOf(
                                AddonStreamGroup(
                                    addonName = providerName,
                                    addonId = providerAddonId,
                                    streams = emptyList(),
                                    isLoading = false,
                                    error = error.message ?: "CloudStream link resolution failed",
                                ),
                            ),
                            activeAddonIds = setOf(providerAddonId),
                            isAnyLoading = false,
                            emptyStateReason = com.nuvio.app.features.streams.StreamsEmptyStateReason.StreamFetchFailed,
                        )
                    },
                )
            }
            setJob(job)
            return
        }

        val isNativeServerRequest = ServerStreams.isNativeRequest(videoId)
        val serverSources = ServerStreams.sources(type, videoId, season, episode, forceRefresh)
        val preferredGroupIds = serverSources.filter { it.preferred }.mapTo(mutableSetOf()) { it.addonId }
        val installedAddons = if (isNativeServerRequest) emptyList() else AddonRepository.uiState.value.addons.enabledAddons()
        PlayerSettingsRepository.ensureLoaded()
        val playerSettings = PlayerSettingsRepository.uiState.value
        val debridSettings = DebridSettingsRepository.snapshot()
        val pluginScrapers = if (AppFeaturePolicy.pluginsEnabled && !isNativeServerRequest) {
            PluginRepository.getEnabledScrapersForType(type)
        } else {
            emptyList()
        }
        val pluginProviderGroups = pluginScrapers.toPluginProviderGroups(
            repositories = pluginUiState.repositories,
            groupByRepository = pluginUiState.groupStreamsByRepository,
        )
        // The same targets as the stream screen, so both share one search.
        val usenetSource = if (isNativeServerRequest) null else UsenetStreamSource.create(type, videoId, season, episode, parentMetaId)

        if (installedAddons.isEmpty() && pluginProviderGroups.isEmpty() && serverSources.isEmpty() && cloudStreamProviderGroups.isEmpty() && usenetSource == null) {
            InAppLogger.warn("Streams/PlayerStreamsRepository", "No stream addons, plugin scrapers, or CloudStream providers installed for type=$type id=$videoId")
            stateFlow.value = StreamsUiState(
                requestToken = requestKey,
                isAnyLoading = false,
                emptyStateReason = com.nuvio.app.features.streams.StreamsEmptyStateReason.NoAddonsInstalled,
            )
            return
        }

        val streamAddons = installedAddons
            .mapNotNull { addon ->
                val manifest = addon.manifest ?: return@mapNotNull null
                if (!manifest.supportsStream(type, videoId)) return@mapNotNull null

                InstalledStreamAddonTarget(
                    addonName = addon.displayTitle.ifBlank { manifest.name },
                    addonId = addon.streamAddonInstanceId(manifest.id),
                    manifest = manifest,
                    manifestUrl = addon.manifestUrl,
                )
            }

        InAppLogger.info(
            "Streams/PlayerStreamsRepository",
            "Found addons=${streamAddons.size} pluginGroups=${pluginProviderGroups.size} pluginScrapers=${pluginScrapers.size} " +
                "for type=$type id=$videoId",
        )

        if (streamAddons.isEmpty() && pluginProviderGroups.isEmpty() && serverSources.isEmpty() && cloudStreamProviderGroups.isEmpty() && usenetSource == null) {
            InAppLogger.warn("Streams/PlayerStreamsRepository", "No compatible stream addon, plugin, or CloudStream provider for type=$type id=$videoId")
            stateFlow.value = StreamsUiState(
                requestToken = requestKey,
                isAnyLoading = false,
                emptyStateReason = com.nuvio.app.features.streams.StreamsEmptyStateReason.NoCompatibleAddons,
            )
            return
        }

        val installedAddonOrder = BuiltInUsenetOrder.sourceOrder(
            addonNames = streamAddons.map { it.addonName },
            addonUrls = streamAddons.map { it.manifestUrl },
            usenetName = usenetSource?.addonName,
            addonsAbove = UsenetRepository.sources().addonsAbove,
        )
        val initialGroups = listOfNotNull(embeddedGroup) + StreamAutoPlaySelector.orderAddonStreams(streamAddons.map { addon ->
            AddonStreamGroup(
                addonName = addon.addonName,
                addonId = addon.addonId,
                streams = emptyList(),
                isLoading = true,
            )
        } + pluginProviderGroups.map { providerGroup ->
            AddonStreamGroup(
                addonName = providerGroup.addonName,
                addonId = providerGroup.addonId,
                streams = emptyList(),
                isLoading = true,
            )
        } + cloudStreamProviderGroups.map { providerGroup ->
            AddonStreamGroup(
                addonName = providerGroup.addonName,
                addonId = providerGroup.addonId,
                streams = emptyList(),
                isLoading = true,
            )
        } + serverSources.map { it.loadingGroup() } + listOfNotNull(usenetSource?.loadingGroup()), installedAddonOrder, preferredGroupIds)
        val isInitiallyLoading = initialGroups.any { it.isLoading }
        stateFlow.value = StreamsUiState(
                requestToken = requestKey,
            groups = initialGroups,
            activeAddonIds = initialGroups.map { it.addonId }.toSet(),
            isAnyLoading = isInitiallyLoading,
        )

        val job = scope.launch {
            val installedAddonIds = streamAddons.map { it.addonId }.toSet()
            val installedAddonNames = installedAddonOrder.toSet()
            val pluginRemainingByAddonId = pluginProviderGroups
                .associate { it.addonId to it.scrapers.size }
                .toMutableMap()
            val pluginFirstErrorByAddonId = mutableMapOf<String, String>()
            val totalTasks = streamAddons.size +
                pluginProviderGroups.sumOf { it.scrapers.size } +
                serverSources.size +
                cloudStreamProviderGroups.size + if (usenetSource != null) 1 else 0
            val completions = Channel<StreamLoadCompletion>(capacity = Channel.BUFFERED)
            val debridAvailabilityJobs = mutableListOf<Job>()

            fun publishCompletion(completion: StreamLoadCompletion) {
                if (completions.trySend(completion).isFailure) {
                    log.d { "Ignoring late player stream load completion after channel close" }
                }
            }

            fun presentStreamGroup(group: AddonStreamGroup): AddonStreamGroup {
                val arrangedGroup = UsenetPlayback.arrangeOutcomes(group)
                val badgeGroup = StreamBadgePresentation.apply(
                    groups = listOf(arrangedGroup),
                    rules = streamBadgeRules,
                ).firstOrNull() ?: arrangedGroup
                return DebridStreamPresentation.apply(
                    groups = listOf(badgeGroup),
                    settings = debridSettings,
                ).firstOrNull() ?: badgeGroup
            }

            fun publishPartialCloudStreamGroup(partialGroup: AddonStreamGroup) {
                if (partialGroup.streams.isEmpty()) return
                val presented = presentStreamGroup(partialGroup)
                stateFlow.update { current ->
                    val target = current.groups.firstOrNull { it.addonId == presented.addonId }
                    if (target != null && !target.isLoading) return@update current
                    val updated = StreamAutoPlaySelector.orderAddonStreams(
                        groups = current.groups.map { g ->
                            if (g.addonId == presented.addonId) {
                                presented.copy(isLoading = true, error = null)
                            } else {
                                g
                            }
                        },
                        installedOrder = installedAddonOrder,
                        preferredGroupIds = preferredGroupIds,
                    )
                    val anyLoading = updated.any { it.isLoading }
                    current.copy(
                        groups = updated,
                        isAnyLoading = anyLoading,
                        emptyStateReason = updated.toEmptyStateReason(anyLoading),
                    )
                }
            }

            fun publishStreamGroup(group: AddonStreamGroup) {
                stateFlow.update { current ->
                    val updated = StreamAutoPlaySelector.orderAddonStreams(
                        groups = current.groups.map { currentGroup ->
                            if (currentGroup.addonId == group.addonId) group else currentGroup
                        },
                        installedOrder = installedAddonOrder,
                        preferredGroupIds = preferredGroupIds,
                    )
                    val anyLoading = updated.any { it.isLoading }
                    current.copy(
                        groups = updated,
                        isAnyLoading = anyLoading,
                        emptyStateReason = updated.toEmptyStateReason(anyLoading),
                    )
                }
            }

            fun publishStreamGroupAfterCacheCheck(group: AddonStreamGroup) {
                if (group.addonId !in installedAddonIds || group.streams.isEmpty()) {
                    publishStreamGroup(presentStreamGroup(group))
                    return
                }

                val eligibleGroupIds = setOf(group.addonId)
                val shouldWaitForCacheCheck = LocalDebridAvailabilityService.hasPendingCacheCheck(
                    groups = listOf(group),
                    eligibleGroupIds = eligibleGroupIds,
                )
                if (!shouldWaitForCacheCheck) {
                    publishStreamGroup(presentStreamGroup(group))
                    return
                }

                val checkingGroup = LocalDebridAvailabilityService.markChecking(
                    groups = listOf(group),
                    eligibleGroupIds = eligibleGroupIds,
                ).firstOrNull() ?: group

                val availabilityJob = launch {
                    val availabilityGroup = LocalDebridAvailabilityService.annotateCachedAvailability(
                        groups = listOf(checkingGroup),
                        eligibleGroupIds = eligibleGroupIds,
                    ).firstOrNull() ?: checkingGroup
                    publishStreamGroup(presentStreamGroup(availabilityGroup))
                }
                debridAvailabilityJobs += availabilityJob
            }

            streamAddons.forEach { addon ->
                launch {
                    val url = buildAddonResourceUrl(
                        manifestUrl = addon.manifest.transportUrl,
                        resource = "stream",
                        type = type,
                        id = videoId,
                    )

                    val displayName = addon.addonName
                    InAppLogger.info(
                        "Streams/PlayerAddonFetch",
                        "Fetching streams addon=$displayName addonId=${addon.addonId} url=${InAppLogger.redactUrl(url)}",
                    )
                    val group = runCatchingUnlessCancelled {
                        val payload = fetchAddonResponseText(
                            url = url,
                            forceRefresh = forceRefresh,
                        )
                        StreamParser.parse(
                            payload = payload,
                            addonName = displayName,
                            addonId = addon.addonId,
                            addonLogo = addon.manifest.logoUrl,
                        )
                    }.fold(
                        onSuccess = { streams ->
                            InAppLogger.info("Streams/PlayerAddonFetch", "Loaded streams addon=$displayName count=${streams.size}")
                            AddonStreamGroup(displayName, addon.addonId, streams, isLoading = false)
                        },
                        onFailure = { err ->
                            log.w(err) { "Failed: ${displayName}" }
                            InAppLogger.warn("Streams/PlayerAddonFetch", "Failed addon=$displayName error=${InAppLogger.throwableSummary(err)}")
                            AddonStreamGroup(displayName, addon.addonId, emptyList(), isLoading = false, error = err.message)
                        },
                    )
                    publishCompletion(StreamLoadCompletion.Addon(group))
                }
            }

            usenetSource?.let { source ->
                launch {
                    source.search().collect { group ->
                        if (group.isLoading) publishPartialCloudStreamGroup(group)
                        else publishCompletion(StreamLoadCompletion.Addon(group))
                    }
                }
            }

            serverSources.forEach { source ->
                launch { publishCompletion(StreamLoadCompletion.Addon(source.load())) }
            }

            pluginProviderGroups.forEach { providerGroup ->
                val includeScraperNameInSubtitle = false
                providerGroup.scrapers.forEach { scraper ->
                    launch {
                        InAppLogger.info(
                            "Streams/PlayerPluginFetch",
                            "Executing scraper=${scraper.name} provider=${providerGroup.addonName} type=$type id=$videoId season=${season ?: -1} episode=${episode ?: -1}",
                        )
                        val completion = PluginRepository.executeScraper(
                            scraper = scraper,
                            tmdbId = pluginContentId(
                                videoId = videoId,
                                season = season,
                                episode = episode,
                            ),
                            mediaType = type,
                            season = season,
                            episode = episode,
                        ).fold(
                            onSuccess = { results ->
                                InAppLogger.info("Streams/PlayerPluginFetch", "Scraper loaded scraper=${scraper.name} provider=${providerGroup.addonName} count=${results.size}")
                                StreamLoadCompletion.PluginScraper(
                                    addonId = providerGroup.addonId,
                                    streams = results.map { result ->
                                        result.toStreamItem(
                                            scraper = scraper,
                                            addonName = providerGroup.addonName,
                                            addonId = providerGroup.addonId,
                                            includeScraperNameInSubtitle = includeScraperNameInSubtitle,
                                        )
                                    },
                                    error = null,
                                )
                            },
                            onFailure = { error ->
                                log.w(error) { "Plugin scraper failed: ${scraper.name}" }
                                InAppLogger.warn("Streams/PlayerPluginFetch", "Scraper failed scraper=${scraper.name} provider=${providerGroup.addonName} error=${InAppLogger.throwableSummary(error)}")
                                StreamLoadCompletion.PluginScraper(
                                    addonId = providerGroup.addonId,
                                    streams = emptyList(),
                                    error = error.message ?: getString(Res.string.streams_failed_to_load_scraper, scraper.name),
                                )
                            },
                        )
                        publishCompletion(completion)
                    }
                }
            }
            cloudStreamProviderGroups.forEach { providerGroup ->
                launch {
                    CloudStreamLiveLinkHub.onPlayerLoadStarted()
                    val effectiveRequest = cloudStreamSearchRequest ?: run {
                        val fallbackMetaId = parentMetaId?.takeIf { it.isNotBlank() }
                            ?: videoId.substringBefore(':').takeIf { it.isNotBlank() } ?: videoId
                        val fallbackMetaType = parentMetaType?.takeIf { it.isNotBlank() } ?: type
                        runCatchingUnlessCancelled {
                            MetaDetailsRepository.fetch(fallbackMetaType, fallbackMetaId)
                        }
                        buildCloudStreamSearchRequest(
                            type = type,
                            videoId = videoId,
                            parentMetaId = fallbackMetaId,
                            parentMetaType = fallbackMetaType,
                            season = season,
                            episode = episode,
                            searchTitle = searchTitle,
                        )
                    }
                    val group = try {
                        withTimeoutOrNull(PLAYER_STREAM_PROVIDER_TIMEOUT_MS) {
                            cloudStreamSemaphore.withPermit {
                                resolveCloudStreamProviderStreams(
                                    providerGroup = providerGroup,
                                    request = effectiveRequest,
                                    forceRefresh = forceRefresh,
                                    onProgress = { partialStreams ->
                                        publishPartialCloudStreamGroup(
                                            AddonStreamGroup(
                                                addonName = providerGroup.addonName,
                                                addonId = providerGroup.addonId,
                                                streams = partialStreams.sortedForGroupedDisplay(),
                                                isLoading = true,
                                            ),
                                        )
                                    },
                                )
                            }
                        }
                    } finally {
                        CloudStreamLiveLinkHub.onPlayerLoadFinished()
                    } ?: AddonStreamGroup(
                        addonName = providerGroup.addonName,
                        addonId = providerGroup.addonId,
                        streams = emptyList(),
                        isLoading = false,
                        error = "${providerGroup.addonName} timed out",
                    )
                    publishCompletion(StreamLoadCompletion.Addon(group))
                }
            }

            repeat(totalTasks) {
                when (val completion = completions.receive()) {
                    is StreamLoadCompletion.Addon -> {
                        publishStreamGroupAfterCacheCheck(completion.group)
                    }

                    is StreamLoadCompletion.PluginScraper -> {
                        val remaining = (pluginRemainingByAddonId[completion.addonId] ?: 1) - 1
                        pluginRemainingByAddonId[completion.addonId] = remaining.coerceAtLeast(0)
                        if (!completion.error.isNullOrBlank() && pluginFirstErrorByAddonId[completion.addonId].isNullOrBlank()) {
                            pluginFirstErrorByAddonId[completion.addonId] = completion.error
                        }

                        stateFlow.update { current ->
                            val updated = StreamAutoPlaySelector.orderAddonStreams(
                                groups = current.groups.map { group ->
                                    if (group.addonId != completion.addonId) {
                                        group
                                    } else {
                                        val mergedStreams = if (completion.streams.isEmpty()) {
                                            group.streams
                                        } else {
                                            (group.streams + StreamBadgePresentation.applyToStreams(completion.streams, streamBadgeRules))
                                                .sortedForGroupedDisplay()
                                        }
                                        val stillLoading = remaining > 0
                                        val finalError = if (mergedStreams.isEmpty() && !stillLoading) {
                                            pluginFirstErrorByAddonId[completion.addonId]
                                        } else {
                                            null
                                        }
                                        group.copy(
                                            streams = mergedStreams,
                                            isLoading = stillLoading,
                                            error = finalError,
                                        )
                                    }
                                },
                                installedOrder = installedAddonOrder,
                                preferredGroupIds = preferredGroupIds,
                            )
                            val anyLoading = updated.any { it.isLoading }
                            current.copy(
                                groups = updated,
                                isAnyLoading = anyLoading,
                                emptyStateReason = updated.toEmptyStateReason(anyLoading),
                            )
                        }
                    }
                }
            }

            for (availabilityJob in debridAvailabilityJobs) {
                availabilityJob.join()
            }
            InAppLogger.info(
                "Streams/PlayerStreamsRepository",
                "Finished loading player streams type=$type id=$videoId groups=${stateFlow.value.groups.size} streams=${stateFlow.value.groups.sumOf { it.streams.size }}",
            )
            launch {
                DirectDebridStreamPreparer.prepare(
                    streams = stateFlow.value.groups
                        .filter { it.addonId in installedAddonIds }
                        .flatMap { it.streams },
                    season = season,
                    episode = episode,
                    playerSettings = playerSettings,
                    installedAddonNames = installedAddonNames,
                ) { original, prepared ->
                    stateFlow.update { current ->
                        current.copy(
                            groups = DirectDebridStreamPreparer.replacePreparedStream(
                                groups = current.groups,
                                original = original,
                                prepared = prepared,
                                eligibleGroupIds = installedAddonIds,
                            ),
                        )
                    }
                }
            }
            completions.close()
        }
        setJob(job)
    }
}
private data class PlayerInstalledStreamAddonTarget(
    val addonName: String,
    val addonId: String,
    val manifest: com.nuvio.app.features.addons.AddonManifest,
)

private fun StreamsUiState.streamDiagnostics(): String {
    val streamCount = groups.sumOf { it.streams.size }
    val loadingCount = groups.count { it.isLoading }
    val errorCount = groups.count { !it.error.isNullOrBlank() }
    val sampleGroups = groups.take(4).joinToString(prefix = "[", postfix = "]") { group ->
        buildString {
            append(group.addonName)
            append(':')
            append(group.streams.size)
            if (group.isLoading) append(":loading")
            if (!group.error.isNullOrBlank()) append(":error")
        }
    }
    val suffix = if (groups.size > 4) "+${groups.size - 4}" else ""
    return "groups=${groups.size} streams=$streamCount isAnyLoading=$isAnyLoading " +
        "loadingGroups=$loadingCount errorGroups=$errorCount empty=${emptyStateReason ?: "none"} " +
        "sample=$sampleGroups$suffix"
}

private fun com.nuvio.app.features.addons.ManagedAddon.streamAddonInstanceId(manifestId: String): String =
    "addon:$manifestId:$manifestUrl"
