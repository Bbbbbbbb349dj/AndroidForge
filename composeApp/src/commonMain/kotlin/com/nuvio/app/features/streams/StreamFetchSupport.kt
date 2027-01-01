package com.nuvio.app.features.streams

import co.touchlab.kermit.Logger
import com.nuvio.app.features.addons.AddonManifest
import com.nuvio.app.features.addons.ManagedAddon
import com.nuvio.app.features.cloudstream.CLOUDSTREAM_ROUTE_TIMEOUT_MS
import com.nuvio.app.features.cloudstream.CloudStreamLiveLinkHub
import com.nuvio.app.features.cloudstream.CloudStreamLoadItem
import com.nuvio.app.features.cloudstream.CloudStreamEpisode
import com.nuvio.app.features.cloudstream.CloudStreamPluginItem
import com.nuvio.app.features.cloudstream.CloudStreamProviderUnavailable
import com.nuvio.app.features.cloudstream.providerRejection
import com.nuvio.app.features.cloudstream.CloudStreamRepository
import com.nuvio.app.features.cloudstream.CloudStreamSearchItem
import com.nuvio.app.features.cloudstream.CloudStreamSearchRouteIndex
import com.nuvio.app.features.cloudstream.CloudStreamTvType
import com.nuvio.app.features.cloudstream.CloudStreamPlaybackSource
import com.nuvio.app.features.cloudstream.sha256Hex
import com.nuvio.app.features.cloudstream.sortCloudStreamEpisodes
import com.nuvio.app.features.cloudstream.CloudStreamStreamItemMapper
import com.nuvio.app.features.details.MetaDetailsRepository
import com.nuvio.app.features.plugins.PluginRepositoryItem
import com.nuvio.app.features.plugins.PluginRuntimeResult
import com.nuvio.app.features.plugins.PluginScraper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlin.math.abs
import kotlin.time.Clock
import kotlin.time.TimeSource
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.streams_plugin_repository_fallback
import org.jetbrains.compose.resources.getString

private val cloudStreamFetchLog = Logger.withTag("CloudStreamFetch")
private val cloudStreamProviderScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
private val cloudStreamProviderAdmission = Semaphore(4)
// Repository.load already provides a bounded expiring cache. Never keep a second
// indefinite copy of search responses or provider-specific episode tokens.
private suspend fun searchNativeProvider(providerId: String, query: String): List<CloudStreamSearchItem> =
    CloudStreamRepository.search(query, providerId).firstOrNull()?.getOrThrow().orEmpty()
        .distinctBy { it.data }

internal data class InstalledStreamAddonTarget(
    val addonName: String,
    val addonId: String,
    val manifest: AddonManifest,
    /** The installed addon's URL, which places built-in Usenet among the addons. */
    val manifestUrl: String = "",
)

internal fun ManagedAddon.streamAddonInstanceId(manifestId: String): String =
    "addon:$manifestId:$manifestUrl"

internal data class PluginProviderGroup(
    val addonId: String,
    val addonName: String,
    val scrapers: List<PluginScraper>,
)

internal data class CloudStreamProviderGroup(
    val addonId: String,
    val addonName: String,
    val providerId: String,
)

internal data class CloudStreamSearchRequest(
    val title: String,
    val aliases: List<String> = emptyList(),
    val type: String,
    val year: Int?,
    val season: Int?,
    val episode: Int?,
    val episodeTitle: String? = null,
    val externalId: String? = null,
    val genres: List<String> = emptyList(),
) {
    val titleCandidates: List<String> =
        (listOf(title) + aliases)
            .mapNotNull { candidate -> candidate.trim().takeIf(String::isNotBlank) }
            .distinctBy { candidate -> candidate.normalizedCloudStreamSearchTitle() }

    val cacheKey: String =
        "${type.trim().lowercase()}::${titleCandidates.joinToString("|") { it.lowercase() }}::" +
            "${year ?: ""}::${season ?: ""}::${episode ?: ""}::${episodeTitle.orEmpty().trim().lowercase()}::" +
            "${externalId.orEmpty().lowercase()}::${genres.joinToString(",") { it.trim().lowercase() }}"
}

internal sealed interface StreamLoadCompletion {
    data class Addon(val group: AddonStreamGroup) : StreamLoadCompletion
    data class PluginScraper(
        val addonId: String,
        val streams: List<StreamItem>,
        val error: String?,
    ) : StreamLoadCompletion
}

internal fun cloudStreamAddonId(providerId: String): String =
    "cloudstream:${sha256Hex(providerId.encodeToByteArray()).take(16)}"

internal fun cloudStreamProviderGroupsForRequest(
    type: String,
    request: CloudStreamSearchRequest?,
): List<CloudStreamProviderGroup> {
    CloudStreamRepository.initialize()
    val registry = CloudStreamRepository.uiState.value
    val plugins = registry.plugins
    val disabledRepositories = registry.repositories.filterNot { it.enabled }.map { it.manifest.sourceUrl }.toSet()
    val groups = plugins
        .filter { it.isRunnable && it.metadata.repositoryManifestUrl !in disabledRepositories }
        // Package metadata is advisory. A single DEX may register several APIs.
        .filter { plugin -> normalizeCloudStreamNuvioType(type) in setOf("movie", "series") ||
            plugin.supportsCloudStreamRequest(type, request) }
        .sortedWith(
            compareBy<CloudStreamPluginItem> { plugin ->
                plugin.cloudStreamTypePriority(type)
            }.thenBy { plugin ->
                plugin.metadata.language?.lowercase() != "tr"
            }.thenBy { plugin ->
                plugin.metadata.name.lowercase()
            },
        )
        .map { plugin ->
            CloudStreamProviderGroup(
                addonId = cloudStreamAddonId(plugin.metadata.id.value),
                addonName = plugin.metadata.name.ifBlank { plugin.metadata.internalName },
                providerId = plugin.metadata.id.value,
            )
        }
        .distinctBy { it.providerId }
    com.nuvio.app.core.diagnostics.Observability.event("cloudstream", "source-picker-provider-groups", "DEBUG",
        mapOf("installed" to plugins.count { it.isInstalled }.toLong(), "runnable" to plugins.count { it.isRunnable }.toLong(), "visibleGroups" to groups.size.toLong()))
    return groups
}

internal fun cloudStreamHeaderIdentity(stream: StreamItem): Map<String, String> =
    stream.behaviorHints.proxyHeaders?.request.orEmpty().mapKeys { it.key.lowercase() }

private fun deduplicateCloudStreamItems(items: List<StreamItem>): List<StreamItem> =
    items.distinctBy { stream ->
        listOf(
            stream.addonId,
            stream.sourceName.orEmpty(),
            stream.streamLabel,
            stream.playableDirectUrl.orEmpty(),
            cloudStreamHeaderIdentity(stream),
        )
    }

internal fun fastCloudStreamSourcesToStreamItems(
    providerId: String,
    providerName: String,
    sources: List<CloudStreamPlaybackSource>,
): List<StreamItem> {
    if (sources.isEmpty()) return emptyList()
    val mapper = CloudStreamStreamItemMapper(providerId, providerName)
    // The player already resolves the chosen HLS master on demand. Probing every
    // candidate here writes temporary playlists, fans out HTTP, and replays every
    // progressive source snapshot. Preserve the master (and its audio/subtitles).
    return deduplicateCloudStreamItems(sources.map(mapper::map))
}

internal suspend fun loadCloudStreamRouteProgressive(
    providerId: String,
    providerName: String,
    linkData: String,
    timeoutMs: Long = CLOUDSTREAM_PROVIDER_STREAM_TIMEOUT_MS,
    forceRefresh: Boolean = false,
    onProgress: ((List<StreamItem>) -> Unit)? = null,
): Result<List<StreamItem>> = withContext(Dispatchers.Default) {
    CloudStreamRepository.initialize()
    CloudStreamRepository.uiState.value.providerRejection(providerId)?.let {
        return@withContext Result.failure(CloudStreamProviderUnavailable(it))
    }
    if (forceRefresh) {
        CloudStreamLiveLinkHub.invalidate(providerId, linkData)
    } else {
        CloudStreamLiveLinkHub.snapshot(providerId, linkData)?.let { snap ->
            if (snap.sources.isNotEmpty() && snap.isComplete) {
                val cachedItems = fastCloudStreamSourcesToStreamItems(providerId, providerName, snap.sources)
                if (cachedItems.isNotEmpty()) {
                    onProgress?.invoke(cachedItems)
                    return@withContext Result.success(cachedItems)
                }
            }
        }
    }

    // One child collector per route. No detached jobs or callbacks may survive
    // its cancellation. StateFlow conflates revisions while the collector delays.
    val liveJob = onProgress?.let { progress ->
        launch {
            var previousSources: List<CloudStreamPlaybackSource>? = null
            CloudStreamLiveLinkHub.observe(providerId, linkData).collect { snap ->
                if (snap.sources.isNotEmpty() && previousSources != snap.sources) {
                    previousSources = snap.sources
                    progress(fastCloudStreamSourcesToStreamItems(providerId, providerName, snap.sources))
                }
                kotlinx.coroutines.delay(250L)
            }
        }
    }
    val loadedSourcesResult = try {
        val direct = withTimeoutOrNull(timeoutMs) {
            CloudStreamRepository.loadLinks(providerId, linkData)
        }
        if (direct != null && (direct.isSuccess || direct.exceptionOrNull() is CloudStreamProviderUnavailable)) direct else {
            val partial = CloudStreamLiveLinkHub.snapshot(providerId, linkData)?.sources.orEmpty()
            if (partial.isNotEmpty()) Result.success(partial)
            else direct ?: Result.failure(IllegalStateException("$providerName timed out"))
        }
    } finally {
        liveJob?.cancelAndJoin()
    }
    // The caller publishes the final result; avoid another identical progress update.
    loadedSourcesResult.map { fastCloudStreamSourcesToStreamItems(providerId, providerName, it) }
}

internal suspend fun resolveCloudStreamProviderStreams(
    providerGroup: CloudStreamProviderGroup,
    request: CloudStreamSearchRequest?,
    forceRefresh: Boolean = false,
    onProgress: ((List<StreamItem>) -> Unit)? = null,
): AddonStreamGroup {
    val searchRequest = request?.takeIf { it.title.isNotBlank() }
        ?: return providerGroup.toCloudStreamGroup(
            streams = emptyList(),
            error = "CloudStream search title is unavailable",
        )

    // Third-party plugins can execute blocking code that ignores coroutine cancellation.
    // Run them in a detached supervisor so a timed-out plugin cannot retain the caller's
    // semaphore permit and prevent every provider behind it from being scanned.
    val partialResults=kotlinx.coroutines.flow.MutableStateFlow<List<StreamItem>>(emptyList())
    val providerTask = cloudStreamProviderScope.async {
        cloudStreamProviderAdmission.withPermit {
        runCatchingUnlessCancelled {
            var lastError: Throwable? = null
            suspend fun resolveMatch(
                match: CloudStreamSearchItem,
                allowProviderRankedFallback: Boolean,
            ): List<StreamItem>? {
                val loaded = runCatchingUnlessCancelled {
                    CloudStreamRepository.load(providerGroup.providerId, match.data).getOrThrow()
                }.onFailure { error ->
                    if (error is CloudStreamProviderUnavailable && error.reason !in setOf("provider-route-unregistered", "provider-route-disabled")) throw error
                    lastError = error
                }
                    .getOrNull()
                    ?: return null
                if (!loaded.matchesCloudStreamRequest(
                        request = searchRequest,
                        searchItem = match,
                        allowProviderRankedFallback = allowProviderRankedFallback,
                    )
                ) {
                    com.nuvio.app.core.diagnostics.Observability.event("cloudstream", "route-identity-rejected", "INFO",
                        mapOf("pluginFingerprint" to providerGroup.providerId.hashCode().toLong()))
                    return null
                }

                val linkData = loaded.linkDataForCloudStreamRequest(searchRequest)
                if (linkData == null) {
                    lastError = IllegalStateException("CloudStream episode not found")
                    com.nuvio.app.core.diagnostics.Observability.event("cloudstream", "route-episode-missing", "INFO",
                        mapOf("pluginFingerprint" to providerGroup.providerId.hashCode().toLong(),
                            "episodes" to loaded.episodes.size.toLong()))
                    return null
                }

                val progressiveStreams = runCatchingUnlessCancelled {
                    loadCloudStreamRouteProgressive(
                        providerId = providerGroup.providerId,
                        providerName = providerGroup.addonName,
                        linkData = linkData,
                        forceRefresh = forceRefresh,
                        onProgress = { items ->
                            if(items.isNotEmpty()) partialResults.value=items.take(250)
                            onProgress?.invoke(items)
                        },
                    ).getOrThrow()
                }.onFailure { error ->
                    if (error is CloudStreamProviderUnavailable && error.reason !in setOf("provider-route-unregistered", "provider-route-disabled")) throw error
                    lastError = error
                }
                    .getOrNull()
                    ?: return null
                return progressiveStreams.takeIf { streams -> streams.isNotEmpty() }
                    ?: run {
                        lastError = IllegalStateException("No links found")
                        null
                    }
            }

            val indexedRoutes = CloudStreamSearchRouteIndex.find(
                providerId = providerGroup.providerId,
                titles = searchRequest.titleCandidates,
                type = searchRequest.type,
                year = searchRequest.year,
            )
            val attemptedRoutes = mutableSetOf<String>()
            for (route in indexedRoutes) {
                if (!attemptedRoutes.add(route.data)) continue
                resolveMatch(route, allowProviderRankedFallback = false)?.let {
                    return@runCatchingUnlessCancelled it
                }
            }

            suspend fun resolveExternalId(): List<StreamItem>? {
                val externalId = searchRequest.externalId ?: return null
                val loaded = runCatchingUnlessCancelled {
                    CloudStreamRepository.loadByExternalId(providerGroup.providerId, externalId).getOrThrow()
                }.onFailure { error ->
                    if (error is CloudStreamProviderUnavailable && error.reason !in setOf("provider-route-unregistered", "provider-route-disabled")) throw error
                    lastError = error
                }
                    .getOrNull()
                if (loaded != null && (loaded.year == null || searchRequest.year == null ||
                        abs(loaded.year - searchRequest.year) <= 1) &&
                    (loaded.type.matchesCloudStreamType(normalizeCloudStreamNuvioType(searchRequest.type)) ||
                        (normalizeCloudStreamNuvioType(searchRequest.type) == "series" && loaded.episodes.isNotEmpty())) &&
                    !(normalizeCloudStreamNuvioType(searchRequest.type) == "movie" && loaded.episodes.isNotEmpty()) &&
                    (searchRequest.titleCandidates.none { title ->
                        val number = title.normalizedCloudStreamSearchTitle().trailingCloudStreamReleaseYear()
                        number != null && number != searchRequest.year
                    } || loaded.matchesCloudStreamRequest(searchRequest,
                        CloudStreamSearchItem(providerGroup.providerId, loaded.data, loaded.name, loaded.type, year = loaded.year)))) {
                    val linkData = loaded.linkDataForCloudStreamRequest(searchRequest)
                    if (linkData != null) {
                        val directStreams = runCatchingUnlessCancelled {
                            loadCloudStreamRouteProgressive(
                                providerId = providerGroup.providerId,
                                providerName = providerGroup.addonName,
                                linkData = linkData,
                                forceRefresh = forceRefresh,
                                onProgress = onProgress,
                            ).getOrThrow()
                        }.onFailure { error ->
                            if (error is CloudStreamProviderUnavailable && error.reason !in setOf("provider-route-unregistered", "provider-route-disabled")) throw error
                            lastError = error
                        }.getOrNull()
                        if (!directStreams.isNullOrEmpty()) {
                            return directStreams
                        }
                    }
                }
                return null
            }
            var triedExternalId = false
            var hadStrictSearchMatch = indexedRoutes.isNotEmpty()
            for ((queryIndex, query) in searchRequest.searchQueries().withIndex()) {
                if (queryIndex == 1) {
                    triedExternalId = true
                    resolveExternalId()?.let { return@runCatchingUnlessCancelled it }
                }
                val searchResults = runCatchingUnlessCancelled {
                    searchNativeProvider(providerGroup.providerId, query)
                }.onFailure { error ->
                    if (error is CloudStreamProviderUnavailable && error.reason !in setOf("provider-route-unregistered", "provider-route-disabled")) throw error
                    lastError = error
                }
                    .getOrDefault(emptyList())

                val strictMatches = searchResults.bestCloudStreamMatches(searchRequest)
                if (strictMatches.isNotEmpty()) hadStrictSearchMatch = true
                val fallbackMatches = if (strictMatches.isEmpty()) {
                    searchResults.providerRankedCloudStreamFallbacks(searchRequest).take(3)
                } else emptyList()
                for (match in strictMatches + fallbackMatches) {
                    if (!attemptedRoutes.add(match.data)) continue
                    resolveMatch(match, match in fallbackMatches)?.let {
                        return@runCatchingUnlessCancelled it
                    }
                }
            }

            if (!triedExternalId) resolveExternalId()?.let { return@runCatchingUnlessCancelled it }
            // Some provider catalogues contain numbered titles that their search
            // endpoint omits. Attempt one coalesced native catalogue page only
            // when every strict discovery route failed; never play an unverified card.
            if (!hadStrictSearchMatch && searchRequest.titleCandidates.any {
                    it.normalizedCloudStreamSearchTitle().trailingCloudStreamReleaseYear() != null
                }) {
                val catalogue = withTimeoutOrNull(20_000L) {
                    CloudStreamRepository.getMainPage(providerGroup.providerId, 1).getOrNull()
                }.orEmpty()
                val candidates = catalogue.flatMap { it.second }.bestCloudStreamMatches(searchRequest)
                for (match in candidates) {
                    if (!attemptedRoutes.add(match.data)) continue
                    resolveMatch(match, allowProviderRankedFallback = false)?.let {
                        return@runCatchingUnlessCancelled it
                    }
                }
            }
            throw lastError ?: IllegalStateException("No verified CloudStream search result found")
        }
        }
    }
    val resolved = try {
        withTimeoutOrNull(CLOUDSTREAM_PROVIDER_STREAM_TIMEOUT_MS) {
            providerTask.await()
        } ?: Result.failure(IllegalStateException("CloudStream provider timed out"))
    } finally {
        if (!providerTask.isCompleted) providerTask.cancel()
    }

    val partial=partialResults.value
    if(partial.isNotEmpty() && resolved.getOrNull().isNullOrEmpty() &&
        resolved.exceptionOrNull() !is CloudStreamProviderUnavailable) {
        com.nuvio.app.core.diagnostics.Observability.event("cloudstream","verified-route-partial",
            metrics=mapOf("links" to partial.size.toLong()))
        return providerGroup.toCloudStreamGroup(streams=partial,error=null)
    }
    return resolved.fold(
        onSuccess = { streams ->
            com.nuvio.app.core.diagnostics.Observability.event("cloudstream", "source-picker-resolved", "DEBUG", mapOf("links" to streams.size.toLong(), "pluginFingerprint" to providerGroup.providerId.hashCode().toLong()))
            cloudStreamFetchLog.i { "Resolved ${streams.size} stream(s) provider=${providerGroup.addonName}" }
            providerGroup.toCloudStreamGroup(
                streams = streams,
                error = if (streams.isEmpty()) "No links found" else null,
            )
        },
        onFailure = { error ->
            com.nuvio.app.core.diagnostics.Observability.event("cloudstream", "source-picker-failed", "WARN", mapOf("pluginFingerprint" to providerGroup.providerId.hashCode().toLong()), error::class.simpleName)
            cloudStreamFetchLog.w(error) { "Provider produced no streams provider=${providerGroup.addonName}" }
            providerGroup.toCloudStreamGroup(
                streams = emptyList(),
                error = error.message ?: "CloudStream link resolution failed",
            )
        },
    )
}

internal suspend fun cloudStreamSourcesToStreamItems(
    providerId: String,
    providerName: String,
    sources: List<CloudStreamPlaybackSource>,
): List<StreamItem> = withContext(Dispatchers.Default) {
    fastCloudStreamSourcesToStreamItems(providerId, providerName, sources)
}

internal fun List<PluginScraper>.toPluginProviderGroups(
    repositories: List<PluginRepositoryItem>,
    groupByRepository: Boolean,
): List<PluginProviderGroup> {
    if (!groupByRepository) {
        return map { scraper ->
            PluginProviderGroup(
                addonId = "plugin:${scraper.id}",
                addonName = scraper.name,
                scrapers = listOf(scraper),
            )
        }
    }

    val repoNameByUrl = repositories.associate { it.manifestUrl to it.name }
    return groupBy { it.repositoryUrl }
        .map { (repositoryUrl, scrapers) ->
            PluginProviderGroup(
                addonId = "plugin-repo:${repositoryUrl.lowercase()}",
                addonName = repoNameByUrl[repositoryUrl].orEmpty().ifBlank { repositoryUrl.fallbackRepositoryLabel() },
                scrapers = scrapers.sortedBy { it.name.lowercase() },
            )
        }
        .sortedBy { it.addonName.lowercase() }
}

internal fun List<AddonStreamGroup>.toEmptyStateReason(anyLoading: Boolean): StreamsEmptyStateReason? {
    if (anyLoading || any { it.streams.isNotEmpty() }) {
        return null
    }

    return if (isNotEmpty() && all { !it.error.isNullOrBlank() }) {
        StreamsEmptyStateReason.StreamFetchFailed
    } else {
        StreamsEmptyStateReason.NoStreamsFound
    }
}

internal fun buildCloudStreamSearchRequest(
    type: String,
    videoId: String,
    parentMetaId: String?,
    parentMetaType: String?,
    season: Int?,
    episode: Int?,
    searchTitle: String?,
): CloudStreamSearchRequest? {
    val metaLookupType = parentMetaType?.takeIf { it.isNotBlank() } ?: type
    val metaLookupId = parentMetaId?.takeIf { it.isNotBlank() }
        ?: if (season != null && episode != null) videoId.removeSuffix(":$season:$episode") else videoId
    val meta = MetaDetailsRepository.peek(metaLookupType, metaLookupId)
        ?: MetaDetailsRepository.peek("series", metaLookupId)
        ?: MetaDetailsRepository.peek("movie", metaLookupId)
    val title = meta?.name?.trim()?.takeIf { it.isNotBlank() }
        ?: searchTitle?.trim()?.takeIf { it.isNotBlank() }
        ?: return null
    val aliases = listOfNotNull(meta?.name, searchTitle)
        .cleanCloudStreamRequestAliases(primaryTitle = title)
    val year = meta?.releaseInfo.cloudStreamReleaseYear()
        ?: title.explicitCloudStreamTitleYear()
    val episodeTitle = meta
        ?.videos
        ?.firstOrNull { video ->
            (season == null || video.season == season) &&
                (episode == null || video.episode == episode)
        }
        ?.title
        ?.trim()
        ?.takeIf { it.isNotBlank() }
    val externalId = sequenceOf(meta?.imdbId, videoId, videoId.substringBefore(':'), parentMetaId, metaLookupId)
        .filterNotNull()
        .map(String::trim)
        .firstOrNull { id -> id.matches(Regex("^tt\\d{5,12}$", RegexOption.IGNORE_CASE)) }

    return CloudStreamSearchRequest(
        title = title,
        aliases = aliases,
        type = type,
        year = year,
        season = season,
        episode = episode,
        episodeTitle = episodeTitle,
        externalId = externalId,
        genres = meta?.genres.orEmpty(),
    )
}

private fun List<String>.cleanCloudStreamRequestAliases(primaryTitle: String): List<String> {
    val primary = primaryTitle.trim()
    return mapNotNull { title ->
        title.trim().takeIf(String::isNotBlank)
    }
        .filterNot { title -> primary.isNotBlank() && title.equals(primary, ignoreCase = true) }
        .distinctBy { title -> title.lowercase() }
}

internal suspend fun <T> runCatchingUnlessCancelled(block: suspend () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (error: CancellationException) {
        throw error
    } catch (error: Throwable) {
        if (error is Error && error::class.simpleName in setOf("OutOfMemoryError", "ThreadDeath")) throw error
        Result.failure(error)
    }

// CloudStream providers own stage-specific timeout hints. The host timeout only
// prevents a permanently stuck provider; it must leave enough room for the
// callback-based loadLinks contract, whose upstream default is measured in minutes.
private const val CLOUDSTREAM_PROVIDER_STREAM_TIMEOUT_MS = CLOUDSTREAM_ROUTE_TIMEOUT_MS
private const val CLOUDSTREAM_SEARCH_CANDIDATE_LIMIT = 6

internal fun PluginRuntimeResult.toStreamItem(
    scraper: PluginScraper,
    addonName: String = scraper.name,
    addonId: String = "plugin:${scraper.id}",
    includeScraperNameInSubtitle: Boolean = false,
): StreamItem {
    val subtitleParts = listOfNotNull(
        scraper.name.takeIf { includeScraperNameInSubtitle && it.isNotBlank() },
        quality?.takeIf { it.isNotBlank() },
        size?.takeIf { it.isNotBlank() },
        language?.takeIf { it.isNotBlank() },
    )
    val requestHeaders = headers
        .orEmpty()
        .mapNotNull { (key, value) ->
            val headerName = key.trim()
            val headerValue = value.trim()
            if (headerName.isBlank() || headerValue.isBlank() || headerName.equals("Range", ignoreCase = true)) {
                null
            } else {
                headerName to headerValue
            }
        }
        .toMap()

    return StreamItem(
        name = name ?: title,
        title = title,
        description = subtitleParts.joinToString(" • ").ifBlank { null },
        url = url,
        infoHash = infoHash,
        sourceName = provider?.takeIf { it.isNotBlank() } ?: scraper.name,
        addonName = addonName,
        addonId = addonId,
        streamType = normalizeStreamType(type),
        behaviorHints = if (requestHeaders.isEmpty()) {
            StreamBehaviorHints()
        } else {
            StreamBehaviorHints(
                notWebReady = true,
                proxyHeaders = StreamProxyHeaders(request = requestHeaders),
            )
        },
        externalSubtitles = subtitles?.map {
            StreamSubtitle(
                url = it.url,
                language = it.language,
                name = it.name,
                headers = it.headers
            )
        } ?: emptyList()
    )
}

internal fun List<StreamItem>.sortedForGroupedDisplay(): List<StreamItem> =
    sortedWith(
        compareBy<StreamItem>(
            { it.sourceName.orEmpty().lowercase() },
            { it.streamLabel.lowercase() },
            { it.streamSubtitle.orEmpty().lowercase() },
        ),
    )

private fun String.fallbackRepositoryLabel(): String {
    val withoutQuery = substringBefore("?")
    val withoutManifest = withoutQuery.removeSuffix("/manifest.json")
    val host = withoutManifest.substringAfter("://", withoutManifest).substringBefore('/')
    return host.ifBlank {
        withoutManifest.substringAfterLast('/').ifBlank {
            runBlocking { getString(Res.string.streams_plugin_repository_fallback) }
        }
    }
}

private fun CloudStreamPluginItem.supportsCloudStreamRequest(
    type: String,
    request: CloudStreamSearchRequest?,
): Boolean {
    val requestedType = normalizeCloudStreamNuvioType(type)
    val supportedTypes = metadata.tvTypes.toSet()
    if (supportedTypes.isEmpty() || CloudStreamTvType.Other in supportedTypes) return true

    // Genres are optional metadata, not provider capabilities. Requiring an "anime"
    // genre used to exclude anime-only providers; AsianDrama providers were excluded
    // for every series. Match the declared content family and validate the actual
    // title/season/episode after search instead.
    return supportedTypes.any { cloudType ->
        normalizeCloudStreamNuvioType(cloudType.nuvioType) == requestedType
    }
}

private fun CloudStreamPluginItem.cloudStreamTypePriority(type: String): Int {
    val requestedType = normalizeCloudStreamNuvioType(type)
    val types = metadata.tvTypes.toSet()
    return when (requestedType) {
        "movie" -> when {
            CloudStreamTvType.Movie in types -> 0
            CloudStreamTvType.AnimeMovie in types -> 1
            CloudStreamTvType.Documentary in types -> 2
            types.isEmpty() || CloudStreamTvType.Other in types -> 3
            else -> 4
        }
        "series" -> when {
            CloudStreamTvType.TvSeries in types -> 0
            CloudStreamTvType.AsianDrama in types -> 1
            CloudStreamTvType.Anime in types || CloudStreamTvType.Cartoon in types || CloudStreamTvType.Ova in types -> 2
            types.isEmpty() || CloudStreamTvType.Other in types -> 3
            else -> 4
        }
        else -> if (types.isEmpty() || types.any { it.nuvioType == requestedType }) 0 else 1
    }
}

private fun CloudStreamProviderGroup.toCloudStreamGroup(
    streams: List<StreamItem>,
    error: String? = null,
): AddonStreamGroup = AddonStreamGroup(
    addonName = addonName,
    addonId = addonId,
    streams = streams.sortedForGroupedDisplay(),
    isLoading = false,
    error = error,
)

internal fun List<CloudStreamSearchItem>.bestCloudStreamMatch(
    searchTitle: String,
    type: String,
): CloudStreamSearchItem? {
    return bestCloudStreamMatches(
        CloudStreamSearchRequest(
            title = searchTitle,
            type = type,
            year = searchTitle.explicitCloudStreamTitleYear(),
            season = null,
            episode = null,
        ),
    ).firstOrNull()
}

internal fun List<CloudStreamSearchItem>.bestCloudStreamMatches(
    request: CloudStreamSearchRequest,
): List<CloudStreamSearchItem> {
    val requestedType = normalizeCloudStreamNuvioType(request.type)
    // Never pre-discard Movie-tagged search cards before title scoring: multi-API
    // packages like StreamPlay tag TMDB TV series search cards as TvType.Movie while
    // sibling StreamPlayAnime cards use TvType.Anime, which previously caused all
    // StreamPlay TV series matches to be filtered out.
    val requestedTitles = request.titleCandidates
        .map { title -> title.normalizedCloudStreamSearchTitle() }
        .filter { title -> title.isNotBlank() }
        .distinct()
    return mapIndexedNotNull { originalIndex, item ->
        requestedTitles
            .mapIndexedNotNull { index, requestedTitle ->
                item.matchScore(requestedTitle, request.year)?.let { score ->
                    val typeBonus = if (item.type.matchesCloudStreamType(requestedType)) 4 else 0
                    score + (if (index == 0) 5 else 0) + typeBonus
                }
            }
            .maxOrNull()
            ?.let { score -> Triple(item, score, originalIndex) }
    }
        .sortedWith(
            compareByDescending<Triple<CloudStreamSearchItem, Int, Int>> { it.second }
                .thenBy { it.third }
                .thenBy { it.first.name.length },
        )
        .map { it.first }
        .distinctBy { item -> item.data }
        .take(CLOUDSTREAM_SEARCH_CANDIDATE_LIMIT)
}

private fun List<CloudStreamSearchItem>.providerRankedCloudStreamFallbacks(
    request: CloudStreamSearchRequest,
): List<CloudStreamSearchItem> {
    if (request.titleCandidates.any { title ->
            val number = title.normalizedCloudStreamSearchTitle().trailingCloudStreamReleaseYear()
            number != null && number != request.year
        }) return emptyList()
    return filter { item ->
        val candidateYear = item.year ?: item.name.explicitCloudStreamTitleYear()
        request.year == null || candidateYear == null || abs(candidateYear - request.year) <= 1
    }
        .distinctBy { item -> item.data }
        .take(CLOUDSTREAM_SEARCH_CANDIDATE_LIMIT)
}

private fun CloudStreamSearchItem.matchScore(requestedTitle: String, requestedYear: Int?): Int? {
    val candidateTitle = name.normalizedCloudStreamSearchTitle()
    val titleScore = candidateTitle.cloudStreamTitleMatchScore(requestedTitle, requestedYear, year ?: name.explicitCloudStreamTitleYear())
        ?: return null
    // A number which is part of an otherwise matching title (e.g. 2099) is NOT
    // a release year. Infer an appended year only when removing it matches the
    // complete requested title, and never strip numbers from both titles.
    val candidateYear = year ?: name.explicitCloudStreamTitleYear()
        ?: candidateTitle.inferredAppendedReleaseYear(requestedTitle, requestedYear)
    if (requestedYear != null && candidateYear != null && abs(requestedYear - candidateYear) > 1) return null
    val yearBonus = when {
        requestedYear != null && candidateYear == requestedYear -> 25
        requestedYear != null && candidateYear != null && abs(requestedYear - candidateYear) == 1 -> 12
        candidateYear != null -> 1
        else -> 0
    }
    return titleScore + yearBonus
}

private fun String.sameFullCloudStreamTitle(other: String): Boolean {
    val left = withoutLeadingCloudStreamArticle()
    val right = other.withoutLeadingCloudStreamArticle()
    return left.isNotBlank() && right.isNotBlank() &&
        (left == right || left.replace(" ", "") == right.replace(" ", ""))
}

private fun String.inferredAppendedReleaseYear(requestedTitle: String, requestedYear: Int?): Int? {
    if (sameFullCloudStreamTitle(requestedTitle)) return null
    val suffix = trailingCloudStreamReleaseYear() ?: return null
    // When no metadata year is supplied, an unmarked terminal number is
    // ambiguous. Keep the legacy bare-title search for past releases, not
    // distant future setting numbers. The explicit-year path works for any year.
    if (requestedYear != null && abs(suffix - requestedYear) > 1) return null
    // Approximate UTC calendar year is enough for this two-year plausibility window.
    val latestPlausibleReleaseYear = 1970 + (Clock.System.now().toEpochMilliseconds() / 31_557_600_000L).toInt() + 2
    if (requestedYear == null && suffix > latestPlausibleReleaseYear) return null
    return suffix.takeIf { withoutTrailingCloudStreamReleaseYear().sameFullCloudStreamTitle(requestedTitle) }
}

private fun String.cloudStreamTitleMatchScore(
    requestedTitle: String,
    requestedYear: Int?,
    candidateYear: Int?,
): Int? {
    if (isBlank() || requestedTitle.isBlank()) return null
    if (this == requestedTitle) return 100
    if (sameFullCloudStreamTitle(requestedTitle)) return 95
    val suffix = inferredAppendedReleaseYear(requestedTitle, requestedYear)
    if (suffix != null && (candidateYear == null || candidateYear == suffix)) return 90
    val requestedSuffix = requestedTitle.trailingCloudStreamReleaseYear()
    if (requestedYear != null && requestedSuffix == requestedYear &&
        sameFullCloudStreamTitle(requestedTitle.withoutTrailingCloudStreamReleaseYear())) return 90
    return null
}

internal fun CloudStreamLoadItem.linkDataForCloudStreamRequest(
    request: CloudStreamSearchRequest,
): String? {
    val requestedType = normalizeCloudStreamNuvioType(request.type)
    val sortedEpisodes = sortCloudStreamEpisodes(episodes)
    if (requestedType != "series") return data
    if (sortedEpisodes.isEmpty()) {
        // The provider returned no episode identity, so a series detail route
        // cannot safely stand in for an explicitly requested episode.
        return data.takeIf { request.season == null && request.episode == null }
    }

    if (request.season == null && request.episode == null) {
        return sortedEpisodes.firstOrNull()?.data
    }

    val titledEpisode = sortedEpisodes.bestEpisodeTitleMatch(request)
    if (request.season != null && request.episode != null) {
        val exactEpisodes = sortedEpisodes.filter { item ->
            item.season == request.season && item.episode == request.episode
        }
        return exactEpisodes.bestEpisodeTitleMatch(request)?.data
            ?: exactEpisodes.firstOrNull()?.data
            ?: titledEpisode?.takeIf { item -> item.episode == request.episode && item.season == null }?.data
            ?: sortedEpisodes.safeUnknownSeasonEpisodeMatch(request)?.data
    }

    if (request.episode != null) {
        val episodeMatches = sortedEpisodes.filter { item -> item.episode == request.episode }
        return episodeMatches.bestEpisodeTitleMatch(request)?.data
            ?: episodeMatches.firstOrNull()?.data
            ?: titledEpisode?.data
    }

    if (request.season != null) {
        val seasonMatches = sortedEpisodes.filter { item -> item.season == request.season }
        return seasonMatches.bestEpisodeTitleMatch(request)?.data
            ?: seasonMatches.firstOrNull()?.data
    }

    return null
}

private fun List<CloudStreamEpisode>.bestEpisodeTitleMatch(
    request: CloudStreamSearchRequest,
): CloudStreamEpisode? {
    val requestedTitle = request.episodeTitle
        ?.normalizedCloudStreamSearchTitle()
        ?.takeIf { it.isNotBlank() }
        ?.takeUnless { it.isGenericCloudStreamEpisodeTitle() }
        ?: return null

    return firstOrNull { item ->
        val candidateTitle = item.name.normalizedCloudStreamSearchTitle()
        candidateTitle.matchesRequestedCloudStreamEpisodeTitle(requestedTitle)
    }
}

private fun List<CloudStreamEpisode>.safeUnknownSeasonEpisodeMatch(
    request: CloudStreamSearchRequest,
): CloudStreamEpisode? {
    val episodeNumber = request.episode ?: return null
    val unknownSeasonMatches = filter { item ->
        item.season == null && item.episode == episodeNumber
    }
    if (unknownSeasonMatches.isEmpty()) return null

    unknownSeasonMatches.bestEpisodeTitleMatch(request)?.let { return it }

    val explicitSeasons = mapNotNull { item -> item.season?.takeIf { it > 0 } }.toSet()
    if (explicitSeasons.size > 1) return null

    val requestedSeason = request.season
    return unknownSeasonMatches.singleOrNull()
        ?.takeIf { requestedSeason == null || requestedSeason == 1 || requestedSeason in explicitSeasons }
}

internal fun CloudStreamLoadItem.matchesCloudStreamRequest(
    request: CloudStreamSearchRequest,
    searchItem: CloudStreamSearchItem,
    allowProviderRankedFallback: Boolean = false,
): Boolean {
    val requestedType = normalizeCloudStreamNuvioType(request.type)
    val episodic = episodes.isNotEmpty()
    if (episodic && requestedType == "movie") return false
    if (!type.matchesCloudStreamType(requestedType) && !(episodic && requestedType == "series")) return false

    val requestedTitles = request.titleCandidates
        .map { title -> title.normalizedCloudStreamSearchTitle() }
        .filter { title -> title.isNotBlank() }
        .distinct()
    val loadedTitle = name.normalizedCloudStreamSearchTitle()
    val card = searchItem.name.normalizedCloudStreamSearchTitle()
    val requestedYear = request.year
    val searchYear = searchItem.year ?: searchItem.name.explicitCloudStreamTitleYear()
        ?: requestedTitles.firstNotNullOfOrNull { card.inferredAppendedReleaseYear(it, requestedYear) }
    val loadedYear = year ?: name.explicitCloudStreamTitleYear()
        ?: requestedTitles.firstNotNullOfOrNull { loadedTitle.inferredAppendedReleaseYear(it, requestedYear) }
    if (requestedYear != null) {
        if (requestedType == "movie" && searchYear == null && loadedYear == null) return false
        if (searchYear != null && abs(searchYear - requestedYear) > 1) return false
        if (loadedYear != null && abs(loadedYear - requestedYear) > 1) return false
    }

    // A semantic terminal number may not disappear or change in the loaded
    // identity, even if the search card itself was correctly named.
    val hasSemanticNumber = requestedTitles.any { wanted ->
        val number = wanted.trailingCloudStreamReleaseYear()
        number != null && number != requestedYear
    }
    if (requestedTitles.any { wanted ->
            val number = wanted.trailingCloudStreamReleaseYear()
            val base = wanted.withoutTrailingCloudStreamReleaseYear()
            number != null && number != requestedYear && listOf(card, loadedTitle).any { actual ->
                val actualNumber = actual.trailingCloudStreamReleaseYear()
                actual.sameFullCloudStreamTitle(base) ||
                    (actualNumber != null && actualNumber != number &&
                        actual.withoutTrailingCloudStreamReleaseYear().sameFullCloudStreamTitle(base))
            }
        }) return false
    if (requestedTitles.any { loadedTitle.cloudStreamTitleMatchScore(it, requestedYear, loadedYear) != null ||
            card.cloudStreamTitleMatchScore(it, requestedYear, searchYear) != null }) return true
    return allowProviderRankedFallback && !hasSemanticNumber && requestedYear != null && loadedYear == requestedYear &&
        loadedTitle == card && card.isNotBlank()
}

private fun CloudStreamTvType.matchesCloudStreamType(type: String): Boolean =
    normalizeCloudStreamNuvioType(nuvioType) == type

private fun normalizeCloudStreamNuvioType(type: String): String = when (type.trim().lowercase()) {
    "tv", "show", "anime", "tvseries", "ova", "cartoon", "asiandrama" -> "series"
    "animemovie", "documentary" -> "movie"
    "livetv", "channel" -> "live"
    else -> type.trim().lowercase().ifBlank { "other" }
}

internal fun String?.cloudStreamReleaseYear(): Int? =
    this
        ?.let { cloudStreamReleaseYearRegex.find(it) }
        ?.value
        ?.toIntOrNull()
        ?.takeIf { it in 1900..2099 }

private fun String.explicitCloudStreamTitleYear(): Int? =
    Regex("""(?:\((19\d{2}|20\d{2})\)|\[(19\d{2}|20\d{2})\])\s*$""")
        .find(this)?.groupValues?.drop(1)?.firstOrNull(String::isNotBlank)?.toIntOrNull()

private fun CloudStreamSearchRequest.searchQueries(): List<String> {
    return titleCandidates.flatMap { candidate ->
        val title = candidate.trim()
        val yearQuery = year?.takeUnless { title.endsWith(it.toString()) }?.let { "$title $it" }
        val bare = year?.let { title.removeSuffix("($it)").removeSuffix("[$it]").trim() }
        val clean = title.normalizedCloudStreamSearchTitle()
        // Most CloudStream providers implement literal site searches. The unmodified
        // title must be attempted first; adding a year often turns a valid result into
        // an empty page on WordPress-style providers such as Bollyflix.
        val numberedTitleQuery = clean.trailingCloudStreamReleaseYear()?.let {
            clean.withoutTrailingCloudStreamReleaseYear().takeIf { prefix -> prefix.length >= 5 }
        }
        listOfNotNull(title, bare, clean, yearQuery, numberedTitleQuery)
    }
        .map { it.trim() }
        .filter { it.isNotBlank() }
        .distinctBy { it.lowercase() }
}

private fun String.normalizedCloudStreamSearchTitle(): String =
    lowercase()
        .map { char -> if (char.isLetterOrDigit()) char else ' ' }
        .joinToString("")
        .trim()
        .split(Regex("\\s+"))
        .filter { it.isNotBlank() }
        .joinToString(" ")

private fun String.cloudStreamCanonicalTitle(): String =
    withoutTrailingCloudStreamReleaseYear()
        .withoutLeadingCloudStreamArticle()

private fun String.matchesRequestedCloudStreamEpisodeTitle(requestedTitle: String): Boolean {
    val candidate = cloudStreamCanonicalTitle()
    val requested = requestedTitle.cloudStreamCanonicalTitle()
    if (candidate.isBlank() || requested.isBlank()) return false
    return candidate == requested ||
        candidate.startsWith("$requested ") ||
        candidate.endsWith(" $requested")
}

private fun String.isGenericCloudStreamEpisodeTitle(): Boolean =
    matches(cloudStreamGenericEpisodeTitleRegex)

private fun String.withoutTrailingCloudStreamReleaseYear(): String {
    val tokens = split(' ').filter { it.isNotBlank() }
    if (tokens.size <= 1) return this
    val last = tokens.last()
    val year = last.toIntOrNull()
    return if (year != null && year in 1900..2099) {
        tokens.dropLast(1).joinToString(" ")
    } else {
        this
    }
}

private fun String.withoutLeadingCloudStreamArticle(): String {
    val tokens = split(' ').filter { it.isNotBlank() }
    if (tokens.size <= 1) return this
    return if (tokens.first() in cloudStreamLeadingArticles) {
        tokens.drop(1).joinToString(" ")
    } else {
        this
    }
}

private fun String.trailingCloudStreamReleaseYear(): Int? {
    val tokens = split(' ').filter { it.isNotBlank() }
    if (tokens.size <= 1) return null
    return tokens.last().toIntOrNull()?.takeIf { it in 1900..2099 }
}

private val cloudStreamLeadingArticles = setOf("a", "an", "the")
private val cloudStreamReleaseYearRegex = Regex("""\b(?:19|20)\d{2}\b""")
private val cloudStreamGenericEpisodeTitleRegex = Regex("""(?i)(?:s\d{1,2}\s*e\d{1,3}|(?:episode|ep|bolum|bölüm)\s*\d{1,4})""")
