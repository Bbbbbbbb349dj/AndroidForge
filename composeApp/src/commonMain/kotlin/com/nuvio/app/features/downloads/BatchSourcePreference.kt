package com.nuvio.app.features.downloads

import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.streams.StreamBadgePresentation

/** A release/source recipe, NEVER an episode's URL. An extension can return many sources. */
data class BatchSourcePreference(
    val addonId: String,
    val addonName: String,
    val sourceName: String?,
    val releaseName: String,
    val sourceHost: String?,
    val quality: String?,
    val audioVariant: String?,
) {
    fun matches(stream: StreamItem): Boolean {
        if (!stream.matchesBatchProvider(addonId, addonName)) return false
        if (sourceName != stream.sourceName?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }) return false
        if (releaseName != batchReleaseName(stream.name.orEmpty())) return false
        if (sourceHost != null && sourceHost != batchSourceHost(stream.url)) return false
        if (quality != batchSourceQuality(stream)) return false
        return audioVariant == StreamBadgePresentation.audioVariantOf(stream)
    }

    companion object {
        fun from(stream: StreamItem) = BatchSourcePreference(
            stream.addonId, stream.addonName,
            stream.sourceName?.trim()?.lowercase()?.takeIf { it.isNotEmpty() },
            batchReleaseName(stream.name.orEmpty()),
            if (stream.sourceName.isNullOrBlank()) batchSourceHost(stream.url) else null,
            batchSourceQuality(stream),
            StreamBadgePresentation.audioVariantOf(stream),
        )
    }
}

private val batchQualityPattern = Regex("(?i)\\b(2160|1440|1080|720|480|360)p\\b|\\b4k\\b")
private val batchEpisodePattern = Regex("\\bs\\d{1,3}[ ._-]*e\\d{1,4}\\b|\\b\\d{1,3}x\\d{1,4}\\b|\\b(?:episode|ep)\\s*\\d{1,4}\\b")
private val batchWhitespacePattern = Regex("\\s+")

private fun batchSourceQuality(stream: StreamItem): String? =
    batchQualityPattern.find(listOfNotNull(stream.name, stream.title, stream.description).joinToString(" "))?.value?.lowercase()
        ?.let { if (it == "4k") "2160p" else it }

/** Remove episode identifiers only; preserve host/release/codec/quality distinctions. */
internal fun batchReleaseName(name: String): String = name.lowercase()
    .replace(batchEpisodePattern, " ")
    .replace(batchWhitespacePattern, " ").trim()

private fun batchSourceHost(url: String?): String? = url?.takeIf { "://" in it }
    ?.substringAfter("://")?.substringBefore('/')?.substringAfterLast('@')
    ?.substringBefore(':')?.lowercase()?.takeIf { it.isNotEmpty() }
