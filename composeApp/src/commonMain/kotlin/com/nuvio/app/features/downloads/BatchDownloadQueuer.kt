package com.nuvio.app.features.downloads

import com.nuvio.app.core.diagnostics.DownloadEvidence
import com.nuvio.app.core.diagnostics.Observability

import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.features.debrid.DebridProviders
import com.nuvio.app.features.debrid.DebridSettingsRepository
import com.nuvio.app.features.debrid.DirectDebridPlayableResult
import com.nuvio.app.features.debrid.DirectDebridPlaybackResolver
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.streams.isResolverDependent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import nuvio.composeapp.generated.resources.downloads_preparing_batch
import nuvio.composeapp.generated.resources.downloads_batch_ready
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.batch_download_failed_multiple
import nuvio.composeapp.generated.resources.batch_download_failed_single
import org.jetbrains.compose.resources.getString

/** One planned episode (or a movie) with the source chosen for it. */
internal data class BatchQueueItem(
    val season: Int,
    val episode: MetaVideo,
    val stream: StreamItem,
)

/**
 * Turns the sources chosen in the batch download dialog into downloads: resolves debrid links
 * to direct ones, then enqueues each item, in the background.
 */
internal object BatchDownloadQueuer {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** Parent of every running queue job; replaced when queued work must stop. */
    private var queueJob = SupervisorJob()

    fun queue(meta: MetaDetails, items: List<BatchQueueItem>, filters: BatchDownloadFilters = BatchDownloadFilters(), sourceFilter: BatchSourceFilter = BatchSourceFilter.All) {
        if (items.isEmpty()) return
        val batchId = DownloadEvidence.batch()
        Observability.event("batch-downloads", "batch-created", metrics = mapOf("episodeCount" to items.size.toLong()), correlation = batchId)
        val startingProfileId = ProfileRepository.activeProfileId
        scope.launch(queueJob + Dispatchers.Default) {
            var failedCount = 0
            var readyCount = 0
            withContext(Dispatchers.Main) {
                NuvioToastController.show(getString(Res.string.downloads_preparing_batch, items.size))
            }
            var lastFailure: String? = null
            var attempted = 0
            try {
            for ((index, item) in items.withIndex()) {
                if (ProfileRepository.activeProfileId != startingProfileId) break
                val target = meta.batchTargetFor(item.episode, item.season)
                attempted++
                val episodeOp = Observability.newOperationId()
                val startedAt = DownloadsClock.nowEpochMs()
                fun episodeResult(code: String, failed: Boolean) {
                    Observability.event("batch-downloads", "episode-resolution", if (failed) "WARN" else "INFO",
                        mapOf("index" to index.toLong(), "season" to (target.season ?: -1).toLong(),
                            "episode" to (target.episode ?: -1).toLong(), "durationMs" to (DownloadsClock.nowEpochMs() - startedAt).coerceAtLeast(0)),
                        code, episodeOp, batchId)
                }
                Observability.event("batch-downloads", "episode-start", metrics = mapOf("index" to index.toLong(),
                    "season" to (target.season ?: -1).toLong(), "episode" to (target.episode ?: -1).toLong()),
                    correlation = episodeOp, parent = batchId)
                val resolution = try {
                    // A resolver that never returns must not block all remaining28/48 episodes.
                    withTimeoutOrNull(90_000L) { resolveDownloadableStream(item.stream, target) }
                        ?: StreamCandidateResolution.Failed("Source resolution timed out; remaining episodes will continue")
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    failedCount++
                    lastFailure = error.message ?: "Source resolution failed"
                    episodeResult("resolver-exception", true)
                    continue
                }
                val streamToEnqueue = when (val resolved = resolution) {
                    is StreamCandidateResolution.Success -> resolved.stream.also { episodeResult("resolved", false) }
                    StreamCandidateResolution.MissingApiKey -> {
                        lastFailure = "A debrid API key is required for this source"
                        episodeResult("missing-api-key", true)
                        // Only debrid sources need the key; other episodes may use direct links.
                        InAppLogger.warn("Downloads/Batch", "Missing debrid API key, skipping S${target.season}E${target.episode}")
                        failedCount++
                        continue
                    }
                    is StreamCandidateResolution.Failed -> {
                        lastFailure = resolved.reason
                        episodeResult(if (resolved.reason.contains("timed out")) "timeout" else "unavailable", true)
                        InAppLogger.warn("Downloads/Batch", "Skipping S${target.season}E${target.episode}: ${resolved.reason}")
                        failedCount++
                        continue
                    }
                }

                val didEnqueue = withContext(Dispatchers.Main) {
                    if (ProfileRepository.activeProfileId != startingProfileId) return@withContext false
                    // Manual overrides take priority over incompatible preferences on this episode.
                    val preferences = if (filters.recoveryFields.isEmpty()) filters else {
                        val attrs = item.stream.attributes()
                        filters.copy(recoveryFields = filters.recoveryFields.filter { (k,v) ->
                            k in filters.flexibleFields || v.split(0x1f.toChar()).any { it in attrs[k].orEmpty() }
                        })
                    }
                    val result = enqueue(meta, item.episode, target, streamToEnqueue, batchId, preferences, sourceFilter)
                    Observability.event("batch-downloads", "episode-enqueue-result", if (result.isSuccess) "INFO" else "WARN",
                        mapOf("index" to index.toLong()), result.name, episodeOp, batchId)
                    if (!result.isSuccess) {
                        failedCount++
                        lastFailure = result.toastMessage()
                    } else {
                        readyCount++
                    }
                    true
                }
                if (!didEnqueue) break
            }
            } finally {
                Observability.event("batch-downloads", "batch-enqueue-settled", if (failedCount > 0 || attempted < items.size) "WARN" else "INFO",
                    mapOf("selected" to items.size.toLong(), "attempted" to attempted.toLong(), "accepted" to readyCount.toLong(),
                        "failed" to failedCount.toLong(), "unattempted" to (items.size - attempted).toLong()), correlation = batchId)
            }
            if (failedCount == 0 && readyCount > 0 && ProfileRepository.activeProfileId == startingProfileId) {
                withContext(Dispatchers.Main) {
                    NuvioToastController.show(getString(Res.string.downloads_batch_ready, readyCount))
                }
            }
            if (failedCount > 0 && ProfileRepository.activeProfileId == startingProfileId) {
                val message = if (failedCount == 1) {
                    Res.string.batch_download_failed_single
                } else {
                    Res.string.batch_download_failed_multiple
                }
                withContext(Dispatchers.Main) {
                    NuvioToastController.show(
                        if (meta.type.equals("movie", true)) "Could not queue ${meta.name}: ${lastFailure ?: "source unavailable"}"
                        else "${getString(message, failedCount)} ${lastFailure.orEmpty()}",
                    )
                }
            }
        }
    }

    /** Stops queue work that hasn't finished, e.g. when the profile changes. */
    fun clearLocalState() {
        queueJob.cancel()
        queueJob = SupervisorJob()
    }

    private fun enqueue(meta: MetaDetails, episode: MetaVideo, target: BatchEpisodeTarget, stream: StreamItem, batchId: String, filters: BatchDownloadFilters, sourceFilter: BatchSourceFilter): DownloadEnqueueResult {
        val episodeDetails = episode.takeUnless { target.isSingleTitle }
        val result = DownloadsRepository.enqueueFromStream(
            contentType = meta.type,
            videoId = target.streamVideoId,
            parentMetaId = meta.id,
            parentMetaType = meta.type,
            title = meta.name,
            logo = meta.logo,
            poster = meta.poster,
            background = meta.background,
            seasonNumber = target.season,
            episodeNumber = target.episode,
            episodeTitle = episodeDetails?.title,
            episodeThumbnail = episodeDetails?.thumbnail,
            stream = stream,
            showMeta = meta,
            diagnosticBatchId = batchId,
            recoveryFilters = filters,
            recoverySourceFilter = sourceFilter,
        )
        val succeeded = result.isSuccess
        if (!succeeded) InAppLogger.warn("Downloads/Batch", "Enqueue returned ${result.name} for S${target.season}E${target.episode}")
        return result
    }

    private sealed interface StreamCandidateResolution {
        data class Success(val stream: StreamItem) : StreamCandidateResolution
        data object MissingApiKey : StreamCandidateResolution
        data class Failed(val reason: String) : StreamCandidateResolution
    }

    /** Turns a planned source into a direct, downloadable link, resolving debrid links if needed. */
    private suspend fun resolveDownloadableStream(
        candidate: StreamItem,
        target: BatchEpisodeTarget,
    ): StreamCandidateResolution {
        if (candidate.isDownloadableDirectLink()) return StreamCandidateResolution.Success(candidate)
        if (!candidate.isResolverDependent()) return StreamCandidateResolution.Failed("Could not resolve downloadable stream")

        if (DirectDebridPlaybackResolver.shouldResolveToPlayableStream(candidate)) {
            return when (val resolved = DirectDebridPlaybackResolver.resolveToPlayableStream(candidate, target.season, target.episode)) {
                is DirectDebridPlayableResult.MissingApiKey -> StreamCandidateResolution.MissingApiKey
                is DirectDebridPlayableResult.Success -> if (resolved.stream.isDownloadableDirectLink()) {
                    StreamCandidateResolution.Success(resolved.stream)
                } else {
                    StreamCandidateResolution.Failed("Resolved link not downloadable")
                }
                is DirectDebridPlayableResult.Error -> StreamCandidateResolution.Failed("Failed to resolve stream link")
                is DirectDebridPlayableResult.NotCached -> StreamCandidateResolution.Failed("Stream is no longer cached")
                is DirectDebridPlayableResult.Stale -> StreamCandidateResolution.Failed("Stream link is stale")
            }
        }

        val debridSettings = DebridSettingsRepository.snapshot()
        val providerId = DebridProviders.byId(candidate.clientResolve?.service)?.id
            ?: debridSettings.activeResolverProviderId
        val hasMissingKey = debridSettings.apiKeyFor(providerId).isBlank() ||
            !debridSettings.hasResolverProvider ||
            !debridSettings.canResolvePlayableLinks
        return if (hasMissingKey) {
            StreamCandidateResolution.MissingApiKey
        } else {
            StreamCandidateResolution.Failed("Stream resolver not available")
        }
    }

    private fun StreamItem.isDownloadableDirectLink(): Boolean =
        isDownloadableDirectUrl(playableDirectUrl)
}
