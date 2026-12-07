package com.nuvio.app.features.downloads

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
            releaseIdentity != item.fileName || actualDurationMs <= 0 || durationMs <= 0 || kotlin.math.abs(actualDurationMs - durationMs) > 1500) return emptyList()
        return segments.validOfflineSegments(actualDurationMs).filter { segment ->
            segment.provider == "chapters" ||
                segment.expectedDurationMs?.let { kotlin.math.abs(it - actualDurationMs) <= 1500 } == true
        }
    }
}

internal fun List<SkipInterval>.validOfflineSegments(durationMs: Long): List<SkipInterval> = filter {
    it.startTime.isFinite() && it.endTime.isFinite() && it.startTime >= 0 && it.endTime > it.startTime &&
        durationMs > 0 && it.endTime * 1000 <= durationMs && it.provider.isNotBlank()
}.distinctBy { listOf(it.type, it.startTime, it.endTime) }

internal suspend fun fetchOfflineSkipMetadata(item: DownloadItem): OfflineSkipMetadata {
    val segments = withTimeoutOrNull(18_000L) {
        if (!item.isEpisode) SkipIntroRepository.getMovieSkipIntervals(item.parentMetaId, item.videoId, false)
        else when {
            item.videoId.startsWith("mal:") -> SkipIntroRepository.getSkipIntervalsForMal(item.videoId.removePrefix("mal:").substringBefore(':'), item.episodeNumber!!, false)
            item.videoId.startsWith("kitsu:") -> SkipIntroRepository.getSkipIntervalsForKitsu(item.videoId.removePrefix("kitsu:").substringBefore(':'), item.episodeNumber!!, false)
            else -> SkipIntroRepository.getSkipIntervals(item.parentMetaId.takeIf { it.startsWith("tt") }, item.seasonNumber!!, item.episodeNumber!!, false)
        }
    }.orEmpty().filter { it.startTime.isFinite() && it.endTime.isFinite() && it.startTime >= 0 && it.endTime > it.startTime }
    return OfflineSkipMetadata(item.videoId, item.parentMetaId, item.seasonNumber, item.episodeNumber, item.fileName,
        durationMs = item.offlineSkip?.durationMs ?: 0, segments = segments, checkedAtMs = DownloadsClock.nowEpochMs())
}

internal expect suspend fun offlineVideoDuration(localUri: String): Long
