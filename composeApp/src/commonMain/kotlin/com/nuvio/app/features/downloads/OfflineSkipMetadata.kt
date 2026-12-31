package com.nuvio.app.features.downloads

import com.nuvio.app.core.diagnostics.DownloadEvidence

import com.nuvio.app.features.player.skip.SkipInterval
import com.nuvio.app.features.player.skip.SkipIntroRepository
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable

@Serializable
data class OfflineSkipMetadata(
    val videoId: String,
    val parentId: String,
    val season: Int?,
    val episode: Int?,
    val releaseIdentity: String,
    val durationMs: Long = 0,
    val segments: List<SkipInterval> = emptyList(),
    val checkedAtMs: Long = 0,
    val observedOnSameRelease: Boolean = false,
) {
    fun forPlayback(item: DownloadItem, actualDurationMs: Long): List<SkipInterval> {
        if (videoId != item.videoId || parentId != item.parentMetaId || season != item.seasonNumber || episode != item.episodeNumber ||
            releaseIdentity != item.fileName || actualDurationMs <= 0 || durationMs <= 0 || kotlin.math.abs(actualDurationMs - durationMs) > 1500) {
            DownloadEvidence.event(item, "offline-marker-rejected", mapOf("actualDurationMs" to actualDurationMs, "savedDurationMs" to durationMs,
                "candidateCount" to segments.size.toLong()), "WARN", "identity-or-duration-mismatch", "skip-markers")
            return emptyList()
        }
        val accepted = segments.validOfflineSegments(actualDurationMs).filter { segment ->
            segment.provider == "chapters" || observedOnSameRelease ||
                (segment.provider == "introdb" && segment.expectedDurationMs == null &&
                    item.verifiedMedia?.durationMs?.let { kotlin.math.abs(it - actualDurationMs) <= 1500 } == true) ||
                segment.expectedDurationMs?.let { kotlin.math.abs(it - actualDurationMs) <= 1500 } == true
        }
        DownloadEvidence.event(item, "offline-markers-restored", mapOf("available" to segments.size.toLong(), "accepted" to accepted.size.toLong()), subsystem = "skip-markers")
        return accepted
    }
}

internal fun List<SkipInterval>.validOfflineSegments(durationMs: Long): List<SkipInterval> = filter {
    it.startTime.isFinite() && it.endTime.isFinite() && it.startTime >= 0 && it.endTime > it.startTime &&
        durationMs > 0 && it.endTime * 1000 <= durationMs && it.provider.isNotBlank()
}.distinctBy { listOf(it.type, it.startTime, it.endTime) }

internal suspend fun fetchOfflineSkipMetadata(item: DownloadItem): OfflineSkipMetadata {
    val fetched = withTimeoutOrNull(18_000L) {
        if (!item.isEpisode) SkipIntroRepository.getMovieSkipIntervals(item.parentMetaId, item.videoId, false)
        else when {
            item.videoId.startsWith("mal:") -> SkipIntroRepository.getSkipIntervalsForMal(item.videoId.removePrefix("mal:").substringBefore(':'), item.episodeNumber!!, false)
            item.videoId.startsWith("kitsu:") -> SkipIntroRepository.getSkipIntervalsForKitsu(item.videoId.removePrefix("kitsu:").substringBefore(':'), item.episodeNumber!!, false)
            else -> SkipIntroRepository.getSkipIntervals(item.parentMetaId.takeIf { it.startsWith("tt") }
                ?: item.subtitleIdentity?.imdbId?.takeIf { it.startsWith("tt") }, item.seasonNumber!!, item.episodeNumber!!, false)
        }
    }
    val segments = fetched.orEmpty().filter { it.startTime.isFinite() && it.endTime.isFinite() && it.startTime >= 0 && it.endTime > it.startTime }
    DownloadEvidence.event(item, "marker-discovery", mapOf("available" to (fetched?.size ?: 0).toLong(), "valid" to segments.size.toLong(),
        "timeout" to if (fetched == null) 1L else 0L), if (fetched == null) "WARN" else "INFO", subsystem = "skip-markers")
    segments.take(32).forEach { interval ->
        DownloadEvidence.event(item, "marker-candidate", mapOf("startMs" to (interval.startTime * 1000).toLong(),
            "endMs" to (interval.endTime * 1000).toLong()), code = when (interval.type) {
                "intro", "outro", "recap", "credits", "ending", "opening", "movie-credits", "post-credits" -> interval.type
                "op", "mixed-op" -> "opening"
                "ed", "mixed-ed" -> "ending"
                else -> "other"
            }, subsystem = "skip-markers")
    }
    if (segments.isEmpty()) item.offlineSkip?.takeIf { it.videoId == item.videoId &&
        it.releaseIdentity == item.fileName && it.segments.isNotEmpty() }?.let { return it }
    return OfflineSkipMetadata(item.videoId, item.parentMetaId, item.seasonNumber, item.episodeNumber, item.fileName,
        durationMs = item.offlineSkip?.durationMs ?: 0, segments = segments, checkedAtMs = DownloadsClock.nowEpochMs())
}

internal expect suspend fun offlineVideoDuration(localUri: String): Long

/** Companion data travels with local subtitle exports and survives scheduler restoration. */
internal fun DownloadItem.restoreOfflineSkipCompanion(): DownloadItem {
    val uri = localFileUri ?: return this
    val saved = runCatching {
        DownloadSubtitleStorage(uri).read("skip.json")?.let {
            kotlinx.serialization.json.Json { ignoreUnknownKeys = true }.decodeFromString<OfflineSkipMetadata>(it)
        }
    }.getOrNull() ?: return this
    if (saved.videoId != videoId || saved.parentId != parentMetaId || saved.releaseIdentity != fileName ||
        saved.season != seasonNumber || saved.episode != episodeNumber) return this
    return if (offlineSkip == null || saved.checkedAtMs >= offlineSkip.checkedAtMs) copy(offlineSkip = saved) else this
}

internal fun DownloadItem.saveOfflineSkipCompanion() {
    val uri = localFileUri ?: return
    val data = offlineSkip ?: return
    val result = runCatching { DownloadSubtitleStorage(uri).write("skip.json", kotlinx.serialization.json.Json.encodeToString(OfflineSkipMetadata.serializer(), data)) }
    DownloadEvidence.event(this, "marker-companion-write", mapOf("segments" to data.segments.size.toLong(), "durationMs" to data.durationMs),
        if (result.isSuccess) "INFO" else "WARN", if (result.isSuccess) "stored" else "write-failed", "skip-markers")
}
