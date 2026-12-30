package com.nuvio.app.features.cloudstream

import android.content.Intent
import com.lagradost.cloudstream3.CommonActivity
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.actions.VideoClickAction
import com.lagradost.cloudstream3.actions.OpenInAppAction
import com.lagradost.cloudstream3.actions.VideoClickActionHolder
import com.lagradost.cloudstream3.ui.player.SubtitleData
import com.lagradost.cloudstream3.ui.player.SubtitleOrigin
import com.lagradost.cloudstream3.ui.result.LinkLoadingResult
import com.lagradost.cloudstream3.ui.result.ResultEpisode
import com.lagradost.cloudstream3.ui.result.VideoWatchState
import com.nuvio.app.core.diagnostics.Observability
import com.nuvio.app.features.player.ExternalPlayerActivityContract
import com.nuvio.app.features.player.PlayerPlaybackSnapshot
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.watchprogress.WatchProgressRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** Carries the explicitly selected playback identity through a native action, not
 * a global "last opened" preference which could refer to another title/profile. */
internal class NativeActionInvocation(
    private val context: NativeCloudStreamActionContext,
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<NativeActionInvocation> {
        // onResult is synchronous on the Activity result thread. Do not allow a
        // delayed callback to write progress after this scope has closed.
        private val resultScope = ThreadLocal<NativeActionInvocation>()
        fun reportProgress(position: Long, duration: Long) {
            resultScope.get()?.recordProgress(position, duration, false)
        }
    }

    private var reported = false
    private fun recordProgress(position: Long, duration: Long, ended: Boolean) {
        if (reported || position <= 0 || duration <= 0 || position > duration ||
            ProfileRepository.activeProfileId != context.session.profileId) return
        WatchProgressRepository.flushPlaybackProgress(
            context.session, PlayerPlaybackSnapshot(
                isLoading = false, isOpening = false, durationMs = duration, positionMs = position,
                isEnded = ended,
            ),
        )
        reported = true
    }

    fun onActivityResult(action: VideoClickAction, code: Int, data: Intent?) {
        if (ProfileRepository.activeProfileId != context.session.profileId ||
            VideoClickActionHolder.getByUniqueId(action.uniqueId()) !== action) return
        try {
            if (action is OpenInAppAction) {
                CommonActivity.activity?.takeUnless { it.isDestroyed || it.isFinishing }?.let { activity ->
                    resultScope.set(this)
                    try { action.onResultSafe(activity, data) }
                    finally { resultScope.remove() }
                }
            }
            if (reported) return
            val result = ExternalPlayerActivityContract().parseResult(code, data) ?: return
            val duration = result.durationMs?.takeIf { it > 0 }
                ?: context.durationMs.takeIf { it > 0 } ?: return
            val position = result.positionMs.takeIf { it > 0 && it <= duration } ?: return
            recordProgress(position, duration, !result.endedByUser && position == duration)
        } catch (failure: Throwable) {
            if (failure is VirtualMachineError || failure is ThreadDeath) throw failure
            Observability.event("cloudstream", "native-action-result-failed", "WARN", code = failure.javaClass.simpleName)
        }
    }
}

internal actual object CloudStreamNativeActions {
    private fun episode(context: NativeCloudStreamActionContext, entry: CloudStreamExtractedLinkStore.Entry): ResultEpisode {
        val session = context.session
        return ResultEpisode(
            headerName = session.title, name = session.episodeTitle, poster = session.episodeThumbnail ?: session.poster,
            episode = session.episodeNumber ?: 0, seasonIndex = session.seasonNumber, season = session.seasonNumber,
            data = entry.route, apiName = entry.apiName, id = session.videoId.hashCode(), index = 0,
            position = context.positionMs, duration = context.durationMs, score = null, description = null, isFiller = null,
            tvType = when (session.contentType) {
                "movie" -> TvType.Movie
                "series" -> TvType.TvSeries
                "anime" -> TvType.Anime
                "live" -> TvType.Live
                else -> TvType.Others
            },
            parentId = session.parentMetaId.hashCode(), videoWatchState = VideoWatchState.None,
        )
    }

    actual suspend fun available(stream: StreamItem, context: NativeCloudStreamActionContext): List<NativeCloudStreamAction> =
        withContext(Dispatchers.Default) {
            if (context.session.profileId != ProfileRepository.activeProfileId) return@withContext emptyList()
            val entry = CloudStreamExtractedLinkStore.get(stream) ?: return@withContext emptyList()
            val activity = CommonActivity.activity?.takeUnless { it.isDestroyed || it.isFinishing } ?: return@withContext emptyList()
            val video = episode(context, entry)
            VideoClickActionHolder.snapshot().mapNotNull { action ->
                // Native callbacks may be supplied by a separate action plugin.
                try {
                    if (entry.link.type !in action.sourceTypes || !action.shouldShowSafe(activity, video)) return@mapNotNull null
                    val name = action.name.asStringNull(activity)?.trim()?.takeIf(String::isNotEmpty) ?: return@mapNotNull null
                    NativeCloudStreamAction(action.uniqueId(), name)
                } catch (failure: Throwable) {
                    if (failure is VirtualMachineError || failure is ThreadDeath || failure is CancellationException) throw failure
                    Observability.event("cloudstream", "native-action-discovery-failed", "WARN", code = failure.javaClass.simpleName)
                    null
                }
            }.distinctBy { it.id }.take(32)
        }

    actual suspend fun execute(actionId: String, stream: StreamItem, context: NativeCloudStreamActionContext): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                check(context.session.profileId == ProfileRepository.activeProfileId) { "Profile has changed" }
                val entry = CloudStreamExtractedLinkStore.get(stream) ?: error("Source expired; reload sources")
                val action = VideoClickActionHolder.getByUniqueId(actionId) ?: error("Extension action is no longer loaded")
                val activity = CommonActivity.activity?.takeUnless { it.isDestroyed || it.isFinishing }
                    ?: error("No foreground Activity")
                val video = episode(context, entry)
                check(entry.link.type in action.sourceTypes && action.shouldShowSafe(activity, video)) {
                    "Extension action is not available for this source"
                }
                val subtitles = stream.externalSubtitles.take(128).map { subtitle ->
                    val ext = subtitle.url.substringBefore('?').substringAfterLast('.', "").lowercase()
                    SubtitleData(subtitle.name ?: subtitle.language, "", subtitle.url, SubtitleOrigin.URL,
                        when (ext) {
                            "vtt" -> "text/vtt"
                            "ass", "ssa" -> "text/x-ssa"
                            "ttml", "dfxp" -> "application/ttml+xml"
                            else -> "application/x-subrip"
                        }, subtitle.headers.orEmpty(), subtitle.language)
                }
                val invocation = NativeActionInvocation(context)
                withContext(invocation) {
                    val ownerJob = kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]
                    check(ownerJob == null || NativeExtensionOwnership.track(action.javaClass.classLoader, ownerJob)) { "Extension action owner is no longer active" }
                    // This UI is intentionally source-specific. An action receives
                    // the exact selected mirror and its associated subtitles.
                    action.runAction(activity, video, LinkLoadingResult(listOf(entry.link), subtitles, hashMapOf()),
                        if (action.oneSource) 0 else null)
                }
                Result.success(Unit)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                if (failure is VirtualMachineError || failure is ThreadDeath) throw failure
                Observability.event("cloudstream", "native-action-execution-failed", "WARN", code = failure.javaClass.simpleName)
                Result.failure(IllegalStateException("CloudStream action failed (${failure.javaClass.simpleName})"))
            }
        }
}
