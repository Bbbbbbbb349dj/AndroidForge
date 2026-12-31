package com.nuvio.app.features.downloads

import com.nuvio.app.features.streams.StreamAutoPlaySource
import com.nuvio.app.features.player.SubtitleAddonRequest
import com.nuvio.app.features.streams.StreamSubtitle
import kotlinx.serialization.Serializable
import kotlinx.coroutines.runBlocking
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.downloads_already_queued
import nuvio.composeapp.generated.resources.downloads_already_downloaded
import nuvio.composeapp.generated.resources.downloads_resumed
import nuvio.composeapp.generated.resources.downloads_enqueue_missing_url
import nuvio.composeapp.generated.resources.downloads_enqueue_replaced
import nuvio.composeapp.generated.resources.downloads_enqueue_requires_wifi
import nuvio.composeapp.generated.resources.downloads_enqueue_queued
import nuvio.composeapp.generated.resources.downloads_enqueue_started
import nuvio.composeapp.generated.resources.downloads_enqueue_unsupported_format
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.StringResource
import nuvio.composeapp.generated.resources.downloads_resolution_720p
import nuvio.composeapp.generated.resources.downloads_resolution_1080p
import nuvio.composeapp.generated.resources.downloads_resolution_2160p

@Serializable
enum class DownloadStatus {
    Queued,
    Downloading,
    Paused,
    Completed,
    Failed,
}

enum class DownloadPreferredResolution(
    val resolution: Int,
    val label: StringResource,
) {
    P720(720, Res.string.downloads_resolution_720p),
    P1080(1080, Res.string.downloads_resolution_1080p),
    P2160(2160, Res.string.downloads_resolution_2160p);

    companion object {
        val DEFAULT = P1080

        fun fromStorage(value: String?): DownloadPreferredResolution =
            entries.firstOrNull { it.name == value?.trim() } ?: DEFAULT
    }
}

/** A user-adjustable cap on how many downloads may run at once. */
enum class DownloadConcurrencyLimit(
    val storageKey: String,
    val defaultValue: Int,
) {
    TotalDownloads("max_download_concurrency", 3),
    EpisodesPerShow("max_series_episode_concurrency", 1),
    ConcurrentShows("max_concurrent_shows", 1);

    fun clamp(value: Int): Int =
        if (value == UNLIMITED) UNLIMITED else value.coerceIn(1, MAX_VALUE)

    companion object {
        const val MAX_VALUE = 16

        /** Sentinel accepted by [clamp] meaning "no cap". */
        const val UNLIMITED = Int.MAX_VALUE
    }
}

@Serializable
data class SmartDownloadsSettings(
    val enabled: Boolean = false,
    val autoDeleteWatched: Boolean = false,
    val autoDownloadNext: Boolean = false,
    val autoDownloadTriggerPercent: Int = DEFAULT_TRIGGER_PERCENT,
    val sourceScope: StreamAutoPlaySource = StreamAutoPlaySource.ALL_SOURCES,
    val selectedAddons: Set<String> = emptySet(),
    val selectedPlugins: Set<String> = emptySet(),
) {
    val searchesAllSources: Boolean
        get() = sourceScope == StreamAutoPlaySource.ALL_SOURCES && selectedAddons.isEmpty() && selectedPlugins.isEmpty()

    val isEnabled: Boolean
        get() = autoDeleteWatched || autoDownloadNext

    companion object {
        const val START_TRIGGER_PERCENT = 5
        const val DEFAULT_TRIGGER_PERCENT = 25
        val TRIGGER_PERCENT_OPTIONS: List<Int> = listOf(5, 10, 25, 50, 75, 90)

        fun normalizeTriggerPercent(percent: Int): Int {
            if (percent in TRIGGER_PERCENT_OPTIONS) return percent
            return TRIGGER_PERCENT_OPTIONS.minByOrNull { kotlin.math.abs(it - percent) } ?: DEFAULT_TRIGGER_PERCENT
        }
    }
}

@Serializable
data class OfflineMediaFacts(
    val width: Int? = null,
    val height: Int? = null,
    val videoMime: String? = null,
    val audioMime: String? = null,
    val audioLanguages: List<String> = emptyList(),
    val durationMs: Long? = null,
    val embeddedSubtitles: Int = 0,
)

@Serializable
data class DownloadItem(
    val id: String,
    val contentType: String,
    val parentMetaId: String,
    val parentMetaType: String,
    val videoId: String,
    val title: String,
    val logo: String? = null,
    val poster: String? = null,
    val background: String? = null,
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null,
    val episodeTitle: String? = null,
    val episodeThumbnail: String? = null,
    val streamTitle: String,
    val streamSubtitle: String? = null,
    val providerName: String,
    val providerAddonId: String? = null,
    val bingeGroup: String? = null,
    @get:kotlin.jvm.JvmName("getOfflineSkip")
    internal val offlineSkip: OfflineSkipMetadata? = null,
    val subtitleIdentity: com.nuvio.app.features.player.InternetMediaIdentity? = null,
    val sourceAudioUrl: String? = null,
    val streamFormat: String? = null,
    val selectedVideoRepresentation: String? = null,
    val selectedVideoHeight: Int? = null,
    val selectedAudioLanguage: String? = null,
    val sourceUrl: String,
    val sourceRefreshPreference: BatchSourcePreference? = null,
    val recoveryFilters: BatchDownloadFilters = BatchDownloadFilters(),
    val recoveryLanguages: Set<String> = emptySet(),
    val recoverySourceFilter: BatchSourceFilter = BatchSourceFilter.All,
    val recoveryAttempted: Boolean = false,
    val recoverySearchInProgress: Boolean = false,
    val replacementSelected: Boolean = false,
    val originalProviderName: String? = null,
    val originalStreamTitle: String? = null,
    val sourceProfileId: Int? = null,
    val sourceAccountId: String? = null,
    val sourceResolvedAtEpochMs: Long = 0L,
    val sourceHeaders: Map<String, String> = emptyMap(),
    val sourceResponseHeaders: Map<String, String> = emptyMap(),
    val subtitleRequests: List<SubtitleAddonRequest> = emptyList(),
    val sourceSubtitles: List<StreamSubtitle> = emptyList(),
    /** "SUB", "DUB" or "DUAL" when known — part of the logical content identity. */
    val audioVariant: String? = null,
    val localFileUri: String? = null,
    val fileName: String,
    val status: DownloadStatus,
    val downloadedBytes: Long = 0L,
    val storedBytes: Long? = null,
    val verifiedMedia: OfflineMediaFacts? = null,
    val totalBytes: Long? = null,
    val estimatedBytes: Long? = null,
    val errorMessage: String? = null,
    val transferMessage: String? = null,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long,
    val downloadBatchId: String? = null,
) {
    /** Preserve the selected source label verbatim, including case, symbols and line breaks. */
    val notificationSourceTitle: String get() = streamTitle.takeIf { it.isNotBlank() } ?: title

    val contentId: String
        get() = parentMetaId.trim().ifBlank { id }

    val isEpisode: Boolean
        get() = seasonNumber != null && episodeNumber != null

    val isActive: Boolean
        get() = status == DownloadStatus.Downloading || status == DownloadStatus.Queued

    /** Paused or failed: resuming continues a paused download and retries a failed one. */
    val isResumable: Boolean
        get() = status == DownloadStatus.Paused || status == DownloadStatus.Failed

    val isPlayable: Boolean
        get() = status == DownloadStatus.Completed && !localFileUri.isNullOrBlank()

    val displaySubtitle: String
        get() = episodeTitle.orEmpty()

    /** Provider / quality / audio-variant descriptor used by download notifications. */
    val sourceInfoLine: String
        get() {
            val parts = mutableListOf<String>()
            if (providerName.isNotBlank()) parts += "Source: $providerName"
            qualityLabel?.let { parts += it }
            audioVariant?.takeIf { it.isNotBlank() }?.let { parts += it }
            return parts.joinToString(" | ")
        }

    private val qualityLabel: String?
        get() {
            val pattern = Regex("\\b(\\d{3,4}p)\\b", RegexOption.IGNORE_CASE)
            return pattern.find(streamTitle)?.value
                ?: streamSubtitle?.let { pattern.find(it)?.value }
                ?: pattern.find(fileName)?.value
        }

    val progressFraction: Float
        get() {
            val total = displayTotal ?: return 0f
            return (downloadedBytes.toDouble() / total.toDouble())
                .toFloat()
                .coerceIn(0f, 1f)
        }

    val logicalContentKey: String
        get() {
            val base = if (isEpisode) {
                "${parentMetaId.trim()}|${seasonNumber ?: -1}|${episodeNumber ?: -1}"
            } else {
                "${parentMetaId.trim()}|movie"
            }
            return audioVariant?.takeIf { it.isNotBlank() }?.let { "$base|$it" } ?: base
        }
}

data class DownloadsUiState(
    val items: List<DownloadItem> = emptyList(),
) {
    val activeItems: List<DownloadItem>
        get() = items.filter { it.status != DownloadStatus.Completed }

    val completedItems: List<DownloadItem>
        get() = items.filter { it.status == DownloadStatus.Completed }
}

enum class DownloadEnqueueResult {
    Started,
    AlreadyQueued,
    AlreadyDownloaded,
    Resumed,
    Replaced,
    Queued,
    MissingUrl,
    UnsupportedFormat,
    // Fork: returned when the user only allows Wi-Fi downloads and the
    // device is on mobile data (see DownloadsRepository enqueue gate).
    RequiresWifi;

    val isSuccess: Boolean
        get() = this in setOf(Started, Replaced, Queued, AlreadyQueued, AlreadyDownloaded, Resumed)

    fun toastMessage(): String = runBlocking {
        when (this@DownloadEnqueueResult) {
            AlreadyQueued -> getString(Res.string.downloads_already_queued)
            AlreadyDownloaded -> getString(Res.string.downloads_already_downloaded)
            Resumed -> getString(Res.string.downloads_resumed)
            Started -> getString(Res.string.downloads_enqueue_started)
            Replaced -> getString(Res.string.downloads_enqueue_replaced)
            Queued -> getString(Res.string.downloads_enqueue_queued)
            MissingUrl -> getString(Res.string.downloads_enqueue_missing_url)
            UnsupportedFormat -> getString(Res.string.downloads_enqueue_unsupported_format)
            RequiresWifi -> getString(Res.string.downloads_enqueue_requires_wifi)
        }
    }
}

/** How many downloads are in each unfinished state. */
internal data class DownloadStatusCounts(
    val downloading: Int = 0,
    val queued: Int = 0,
    val paused: Int = 0,
    val failed: Int = 0,
) {
    val hasActive: Boolean get() = downloading > 0 || queued > 0
}

internal fun List<DownloadItem>.statusCounts(): DownloadStatusCounts {
    val byStatus = groupingBy { it.status }.eachCount()
    return DownloadStatusCounts(
        downloading = byStatus[DownloadStatus.Downloading] ?: 0,
        queued = byStatus[DownloadStatus.Queued] ?: 0,
        paused = byStatus[DownloadStatus.Paused] ?: 0,
        failed = byStatus[DownloadStatus.Failed] ?: 0,
    )
}

internal fun List<DownloadItem>.sortedForSeriesDownloads(): List<DownloadItem> =
    sortedWith(downloadSeriesEpisodeComparator)

internal val downloadSeriesEpisodeComparator: Comparator<DownloadItem> =
    compareBy<DownloadItem> { it.seasonNumber ?: Int.MAX_VALUE }
        .thenBy { it.episodeNumber ?: Int.MAX_VALUE }
        .thenBy { it.episodeTitle?.trim().orEmpty().lowercase() }
        .thenBy { it.title.trim().lowercase() }
        .thenBy { it.id }

private val TRAILING_GENERATED_ID_REGEX = Regex(
    """\s+(?:[b-df-hj-np-tv-z0-9]{6,}|(?=[a-z0-9]{6,}\b)[a-z]*\d[a-z0-9]*)(?:\s+\d{1,2})?\s*$"""
)

internal fun String.stripGeneratedFilenameSuffix(): String {
    val trimmed = trim()
    val match = TRAILING_GENERATED_ID_REGEX.find(trimmed) ?: return trimmed
    val token = match.value.trim().substringBefore(' ')
    // Never strip legitimate 4-digit years, episode tags (e.g. s01e01, ep05), or words with normal vowels.
    if (token.length == 4 && token.all(Char::isDigit)) return trimmed
    if (token.matches(Regex("^(?:s\\d+e\\d+|ep?\\d+|part\\d+|vol\\d+)$", RegexOption.IGNORE_CASE))) return trimmed
    val vowelCount = token.count { it in "aeiou" }
    if (token.all(Char::isLetter) && vowelCount >= 2) return trimmed
    val cleaned = trimmed.removeRange(match.range).trim()
    return cleaned.ifBlank { trimmed }
}

internal fun DownloadItem.displayTitle(): String {
    val raw = if (isEpisode) {
        episodeTitle?.trim()?.takeIf { it.isNotBlank() } ?: title
    } else {
        title
    }
    return raw.stripGeneratedFilenameSuffix()
}

internal fun isDownloadableDirectUrl(url: String?): Boolean =
    url?.trim()?.takeIf { it.isNotBlank() }?.isSupportedDownloadUrl() == true

/** Keep the transfer ID/file on repeated taps; only a different inactive source replaces it. */
internal fun repeatedDownloadResult(item: DownloadItem, sourceUrl: String): DownloadEnqueueResult? = when {
    item.status == DownloadStatus.Completed -> DownloadEnqueueResult.AlreadyDownloaded
    item.isActive -> DownloadEnqueueResult.AlreadyQueued
    item.sourceUrl == sourceUrl && item.isResumable -> DownloadEnqueueResult.Resumed
    else -> null
}
