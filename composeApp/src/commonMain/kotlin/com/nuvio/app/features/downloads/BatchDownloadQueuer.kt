package com.nuvio.app.features.downloads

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
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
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

    private val journalJson = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
    private val _pending = kotlinx.coroutines.flow.MutableStateFlow<List<FusionBatchIntent>>(emptyList())
    val pending: kotlinx.coroutines.flow.StateFlow<List<FusionBatchIntent>> = _pending
    private var loadedProfile: Int? = null
    private var drainJob: kotlinx.coroutines.Job? = null

    fun restorePending() {
        val profile = ProfileRepository.activeProfileId
        if (loadedProfile == profile) return
        clearLocalState()
        loadedProfile = profile
        val stored = DownloadsStorage.loadBatchJournal(profile)
        _pending.value = if (stored.isNullOrBlank()) emptyList() else try {
            journalJson.decodeFromString(kotlinx.serialization.builtins.ListSerializer(FusionBatchIntent.serializer()), stored)
        } catch (error: Exception) {
            InAppLogger.warn("Downloads/Batch", "Pending batch journal could not be read")
            return
        }
        drain()
    }

    private fun persist(next: List<FusionBatchIntent>): Boolean {
        val profile = loadedProfile ?: return false
        if (profile != ProfileRepository.activeProfileId) return false
        val payload = journalJson.encodeToString(kotlinx.serialization.builtins.ListSerializer(FusionBatchIntent.serializer()), next)
        if (!DownloadsStorage.saveBatchJournal(profile, payload)) {
            NuvioToastController.show("Could not save the download queue. Free storage and retry.")
            return false
        }
        _pending.value = next
        return true
    }

    fun queue(meta: MetaDetails, items: List<BatchQueueItem>) {
        if (items.isEmpty()) return
        restorePending()
        val intents = items.map { FusionBatchIntent.create(meta, it) }
        if (persist((_pending.value + intents).distinctBy { it.key })) drain()
    }

    fun retryPending() { restorePending(); drain() }
    fun discardPending() {
        drainJob?.cancel()
        drainJob = null
        persist(emptyList())
    }

    private fun drain() {
        val profile = loadedProfile ?: return
        if (drainJob?.isActive == true) return
        drainJob = scope.launch(queueJob) {
            val attempted = mutableSetOf<String>()
            // A maximum of three resolution attempts per entry per run; failed
            // entries stay visible and can be retried, never disappear silently.
            while (ProfileRepository.activeProfileId == profile) {
                val next = _pending.value.firstOrNull { it.key !in attempted } ?: break
                attempted.add(next.key)
                val result = withContext(Dispatchers.Default) {
                    try { resolveWithRetry(next.stream(), next.target()) }
                    catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                    catch (_: Exception) { StreamCandidateResolution.Failed("Source resolution failed") }
                }
                if (ProfileRepository.activeProfileId != profile) break
                val error = when (result) {
                    is StreamCandidateResolution.Success -> {
                        val queued = enqueue(next.meta(), next.video(), next.target(), result.stream)
                        if (queued.isSuccess) null else queued.toastMessage()
                    }
                    StreamCandidateResolution.MissingApiKey -> "Resolver API key required"
                    is StreamCandidateResolution.Failed -> result.reason
                }
                if (!persist(_pending.value.mapNotNull {
                        if (it.key != next.key) it else error?.let { reason -> it.copy(error = reason) }
                    })) break
            }
            if (_pending.value.isNotEmpty() && ProfileRepository.activeProfileId == profile)
                NuvioToastController.show("Some sources could not be queued. Retry them in Downloads.")
        }
    }

    fun clearLocalState() {
        drainJob?.cancel()
        drainJob = null
        queueJob.cancel()
        queueJob = SupervisorJob()
        loadedProfile = null
        _pending.value = emptyList()
    }

    private fun enqueue(meta: MetaDetails, episode: MetaVideo, target: BatchEpisodeTarget, stream: StreamItem): DownloadEnqueueResult {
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

    private suspend fun resolveWithRetry(candidate: StreamItem, target: BatchEpisodeTarget): StreamCandidateResolution {
        var result: StreamCandidateResolution = StreamCandidateResolution.Failed("Source resolution timed out")
        repeat(3) { attempt ->
            result = try {
                withTimeoutOrNull(30_000L) { resolveDownloadableStream(candidate, target) }
                    ?: StreamCandidateResolution.Failed("Source resolution timed out")
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                StreamCandidateResolution.Failed(error.message ?: "Source resolution failed")
            }
            if (result !is StreamCandidateResolution.Failed) return result
            if (attempt < 2) delay(750L * (attempt + 1))
        }
        return result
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
