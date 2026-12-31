package com.nuvio.app.features.downloads

import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.streams.StreamSourcePrefillSelector
import com.nuvio.app.features.streams.reportedAudioLanguages
import com.nuvio.app.features.streams.SmartCodec
import com.nuvio.app.features.streams.SmartDeviceProfile
import com.nuvio.app.features.streams.SmartStreamQuality
import com.nuvio.app.features.streams.currentSmartDeviceProfile

/** Filters are constraints on automatic picks, manual picks and the final queue submission. */
@kotlinx.serialization.Serializable
data class BatchDownloadFilters(
    val deviceSuitableOnly: Boolean = false,
    val sourceKey: String? = null,
    val languageCode: String? = null,
    val quality: String? = null,
    val audioVariant: String? = null,
    val codec: String? = null,
    val maximumSizeMb: Long? = null,
    val allowHigherQuality: Boolean = false,
    val priority: String = "Best match",
    val saveSubtitles: Boolean = true,
    val saveSkipMarkers: Boolean = true,
    val subtitleLanguages: Set<String> = emptySet(),
    val enforceSizeDuringTransfer: Boolean = false,
    val recoveryFields: Map<String,String> = emptyMap(),
    val flexibleFields: Set<String> = emptySet(),
    val minimumSizeMb: Long? = null,
)

fun StreamItem.batchFilterSourceKey(): String =
    addonId + "\u0000" + (BatchSourcePreference.from(this).sourceName ?: "")

fun StreamItem.batchFilterSourceLabel(): String =
    BatchSourcePreference.from(this).sourceName?.takeIf { it.isNotBlank() }
        ?.let { "$addonName · $it" } ?: addonName

fun StreamItem.batchFilterLanguages(): Set<String> = reportedAudioLanguages()

/** Unknown metadata remains visible; explicitly unsupported labelled formats are excluded. */
internal fun StreamItem.isBatchDeviceSuitable(device: SmartDeviceProfile): Boolean {
    val info = SmartStreamQuality.cached(this)
    if ((info.resolution?.lines ?: 0) > device.maxComfortableLines) return false
    if (info.codec == SmartCodec.HEVC && !device.screen.hevcHardware) return false
    if (info.codec == SmartCodec.AV1 && !device.screen.av1Hardware) return false
    if (info.hdr != null && info.hdr !in device.screen.hdrFormats) return false
    return true
}

/** Capture device capabilities once for a complete list, not once per candidate. */
fun batchDownloadFilterPredicate(filters: BatchDownloadFilters): (StreamItem) -> Boolean {
    val device = if (filters.deviceSuitableOnly) currentSmartDeviceProfile() else null
    return { stream ->
        (filters.sourceKey == null || stream.batchFilterSourceKey() == filters.sourceKey) &&
            (filters.languageCode == null || filters.languageCode in stream.batchFilterLanguages()) &&
            (filters.quality == null || filters.quality == batchSourceQuality(stream) ||
                (filters.allowHigherQuality && (batchQualityHeight(batchSourceQuality(stream)) ?: 0) >= (batchQualityHeight(filters.quality) ?: Int.MAX_VALUE))) &&
            (filters.codec == null || SmartStreamQuality.cached(stream).codec?.name == filters.codec) &&
            (filters.maximumSizeMb == null || StreamSourcePrefillSelector.sizeBytes(stream)?.let { it <= filters.maximumSizeMb * 1_000_000L } ?: filters.enforceSizeDuringTransfer) &&
            (filters.audioVariant == null || filters.audioVariant == com.nuvio.app.features.streams.StreamBadgePresentation.audioVariantOf(stream)) &&
            (device == null || stream.isBatchDeviceSuitable(device))
    }
}

fun StreamItem.matchesBatchDownloadFilters(filters: BatchDownloadFilters): Boolean = batchDownloadFilterPredicate(filters)(this)

internal fun BatchDownloadPlan.batchStreamPredicate(): (StreamItem) -> Boolean {
    val advanced = batchDownloadFilterPredicate(downloadFilters)
    return { stream -> stream.matchesBatchSourceFilter(sourceFilter) && stream.matchesBatchSearchQuery(searchQuery) && advanced(stream) }
}

internal fun BatchDownloadPlan.acceptsBatchStream(stream: StreamItem): Boolean = batchStreamPredicate()(stream)

internal fun batchQualityHeight(quality: String?): Int? = quality?.removeSuffix("p")?.toIntOrNull()

internal fun rankBatchCandidates(streams: List<StreamItem>, filters: BatchDownloadFilters): List<StreamItem> = when (filters.priority) {
    "Smallest size" -> streams.sortedBy { StreamSourcePrefillSelector.sizeBytes(it) ?: Long.MAX_VALUE }
    "Highest quality" -> streams.sortedByDescending { batchQualityHeight(batchSourceQuality(it)) ?: 0 }
    else -> streams
}
