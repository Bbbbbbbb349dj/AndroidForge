package com.nuvio.app.features.cloudstream

import io.ktor.http.decodeURLQueryComponent
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.PosterShape
import com.nuvio.app.features.streams.StreamBehaviorHints
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.streams.StreamProxyHeaders
import com.nuvio.app.features.streams.StreamSubtitle

private const val cloudStreamRoutePrefix = "cloudstream:"

data class CloudStreamRouteData(
    val providerId: String,
    val data: String,
)

fun cloudStreamRouteId(providerId: String, data: String): String =
    "$cloudStreamRoutePrefix${providerId.length}:$providerId$data"

fun parseCloudStreamRouteId(value: String): CloudStreamRouteData? {
    if (!value.startsWith(cloudStreamRoutePrefix)) return null
    val payload = value.removePrefix(cloudStreamRoutePrefix)
    val separator = payload.indexOf(':')
    if (separator <= 0) return null
    val providerLength = payload.substring(0, separator).toIntOrNull() ?: return null
    val content = payload.substring(separator + 1)
    if (providerLength <= 0 || providerLength > content.length) return null
    val providerId = content.substring(0, providerLength)
    val data = content.substring(providerLength)
    if (providerId.isBlank() || data.isBlank()) return null
    return CloudStreamRouteData(providerId = providerId, data = data)
}

// All known playable routes for the same grouped episode. The canonical progress
// key is still the title + season + episode, and no stored row is rewritten.
internal fun cloudStreamEpisodeAliases(videoId: String): Set<String> {
    val route = parseCloudStreamRouteId(videoId) ?: return setOf(videoId)
    val variants = decodeLanguageVariants(route.data) ?: return setOf(videoId)
    return setOf(videoId) + variants.map { (_, data) -> cloudStreamRouteId(route.providerId, data) }
}

fun CloudStreamSearchItem.toMetaPreview(): MetaPreview = MetaPreview(
    id = cloudStreamRouteId(providerId, data),
    type = type.nuvioType,
    name = name,
    poster = posterUrl,
    banner = backgroundUrl,
    posterShape = if (type == CloudStreamTvType.Live) PosterShape.Landscape else PosterShape.Poster,
    description = description,
    releaseInfo = year?.toString(),
)

fun CloudStreamLoadItem.toMetaDetails(): MetaDetails {
    val routeId = cloudStreamRouteId(providerId, data)
    val sortedEpisodes = sortCloudStreamEpisodes(episodes)
    val videos = if (sortedEpisodes.isEmpty()) {
        listOf(
            MetaVideo(
                id = routeId,
                title = if (type == CloudStreamTvType.Live) name.ifBlank { "Live Stream" } else name,
                available = true,
                thumbnail = backgroundUrl ?: posterUrl,
            ),
        )
    } else {
        sortedEpisodes.map { episode ->
            MetaVideo(
                id = cloudStreamRouteId(providerId, episode.data),
                title = episode.name,
                available = true,
                thumbnail = episode.posterUrl,
                season = episode.season,
                episode = episode.episode,
                overview = episode.description,
            )
        }
    }
    return MetaDetails(
        id = routeId,
        type = type.nuvioType,
        name = name,
        poster = posterUrl,
        background = backgroundUrl,
        description = description,
        releaseInfo = year?.toString(),
        imdbRating = ratingPercent?.let { rating ->
            val score = rating.coerceIn(0, 100) / 10.0
            if (score % 1.0 == 0.0) score.toInt().toString() else score.toString()
        },
        genres = tags,
        videos = videos,
    )
}

fun CloudStreamPlaybackSource.toStreamItem(
    providerId: String,
    providerName: String,
): StreamItem = CloudStreamStreamItemMapper(providerId, providerName).map(this)

/** A snapshot-local mapper: absolute subtitle lists and their headers are shared
 * across sources instead of creating every subtitle again for every mirror. */
internal class CloudStreamStreamItemMapper(providerId: String, private val providerName: String) {
    private val addonId = com.nuvio.app.features.streams.cloudStreamAddonId(providerId)
    private data class SubtitleKey(
        val subtitles: List<CloudStreamSubtitle>, val baseUrl: String?, val referer: String?,
    )
    private val mappedSubtitles = mutableMapOf<SubtitleKey, List<StreamSubtitle>>()
    private var lastRaw: List<CloudStreamSubtitle>? = null
    private var lastAllAbsolute = false
    private val normalizedLanguages = mutableMapOf<String, String>()

    fun map(source: CloudStreamPlaybackSource): StreamItem =
        source.mapStreamItem(providerName, addonId) { baseUrl ->
            subtitles(source, baseUrl)
        }

    private fun subtitles(source: CloudStreamPlaybackSource, baseUrl: String): List<StreamSubtitle> {
        val raw = source.subtitles
        if (raw.isEmpty()) return emptyList()
        if (lastRaw !== raw) {
            lastRaw = raw
            lastAllAbsolute = raw.all { it.url.trimStart().startsWith("https://") || it.url.trimStart().startsWith("http://") }
        }
        val key = SubtitleKey(raw, if (lastAllAbsolute) null else baseUrl, source.referer)
        return mappedSubtitles.getOrPut(key) {
            raw.mapNotNull { subtitle ->
                val resolved = try {
                    resolveCloudStreamUrl(baseUrl, subtitle.url)
                } catch (_: IllegalArgumentException) {
                    return@mapNotNull null
                }
                val parsed = parseCloudStreamPlaybackUrl(resolved)
                if (parsed.url.isBlank()) return@mapNotNull null
                StreamSubtitle(
                    url = parsed.url,
                    language = normalizedLanguages.getOrPut(subtitle.language) {
                        com.nuvio.app.features.player.normalizeLanguageCode(subtitle.language) ?: subtitle.language
                    },
                    name = subtitle.name,
                    headers = cloudStreamRequestHeaders(parsed.headers, subtitle.headers, source.referer).takeIf { it.isNotEmpty() },
                    source = "CloudStream · $providerName",
                )
            }
        }
    }
}

private fun CloudStreamPlaybackSource.mapStreamItem(
    providerName: String,
    addonId: String,
    mapSubtitles: (String) -> List<StreamSubtitle>,
): StreamItem {
    val parsedUrl = parseCloudStreamPlaybackUrl(url)
    val requestHeaders = cloudStreamRequestHeaders(parsedUrl.headers, headers, referer)

    val qualityLabel = quality?.cloudStreamQualityLabel()
    val inferredStreamType = inferCloudStreamType(parsedUrl.url)
    return StreamItem(
        name = listOfNotNull(name.takeIf { it.isNotBlank() }, qualityLabel).joinToString(" · "),
        title = name,
        url = parsedUrl.url,
        sourceName = name,
        extractorLabel = extractorLabel,
        addonName = providerName,
        addonId = addonId,
        needsProviderTransport = needsProviderTransport,
        nativeActionHandle = nativeActionHandle,
        streamType = when {
            isHls -> "hls"
            isDash -> "dash"
            inferredStreamType != null -> inferredStreamType
            else -> "direct"
        },
        behaviorHints = StreamBehaviorHints(
            notWebReady = requestHeaders.isNotEmpty(),
            proxyHeaders = requestHeaders.takeIf { it.isNotEmpty() }?.let { StreamProxyHeaders(request = it) },
        ),
        externalSubtitles = mapSubtitles(parsedUrl.url),
    )
}

private fun Int.cloudStreamQualityLabel(): String? =
    // CloudStream uses 400 as its Unknown enum sentinel, not a real 400p rendition.
    takeIf { it != 400 && (it in knownCloudStreamQualities || (it in 144..4320 && it % 10 == 0)) }?.let { "${it}p" }

private val knownCloudStreamQualities = setOf(144, 240, 360, 480, 540, 576, 720, 1080, 1440, 2160, 4320)

internal data class ParsedCloudStreamPlaybackUrl(
    val url: String,
    val headers: Map<String, String>,
)

internal fun parseCloudStreamPlaybackUrl(rawUrl: String): ParsedCloudStreamPlaybackUrl {
    val trimmed = rawUrl.trim()
    val url = trimmed.substringBefore('|').trim()
    val headerPayload = trimmed.substringAfter('|', missingDelimiterValue = "")
    if (headerPayload.isBlank()) return ParsedCloudStreamPlaybackUrl(url = url, headers = emptyMap())

    val headers = headerPayload
        .split('&')
        .mapNotNull { entry ->
            val key = entry.substringBefore('=', missingDelimiterValue = "").trim()
            val value = entry.substringAfter('=', missingDelimiterValue = "").trim()
            if (key.isBlank() || value.isBlank()) null else decodeCloudStreamHeader(key) to decodeCloudStreamHeader(value)
        }
        .toMap()
    return ParsedCloudStreamPlaybackUrl(url = url, headers = headers)
}

private fun decodeCloudStreamHeader(value: String): String =
    runCatching { value.decodeURLQueryComponent(plusIsSpace = false) }.getOrDefault(value)

private fun inferCloudStreamType(url: String): String? {
    val normalized = url.trim().lowercase()
    val path = normalized.substringBefore('#').substringBefore('?')
    if (path.endsWith(".m3u8") || ".m3u8/" in path || "/hls/" in path) return "hls"
    if (path.endsWith(".mpd") || ".mpd/" in path) return "dash"
    // A token or signature containing 'hls' is not a format declaration.
    val format = normalized.substringBefore('#').substringAfter('?', "").split('&')
        .mapNotNull { entry ->
            val key = entry.substringBefore('=')
            if (key !in setOf("type", "format", "mime", "mimetype")) null
            else decodeCloudStreamHeader(entry.substringAfter('=', ""))
        }
    return when {
        format.any { it in setOf("hls", "m3u8", "application/vnd.apple.mpegurl", "application/x-mpegurl") } -> "hls"
        format.any { it in setOf("dash", "mpd", "application/dash+xml") } -> "dash"
        else -> null
    }
}

/** One validated, case-insensitive header merge for media, subtitle and metadata identities. */
internal fun cloudStreamRequestHeaders(
    inlineHeaders: Map<String, String>,
    explicitHeaders: Map<String, String>,
    referer: String? = null,
): Map<String, String> {
    val requestHeaders = linkedMapOf<String, String>()
    fun addHeader(key: String, value: String) {
        val name = key.trim()
        if (name.isBlank() || name.any { it <= ' ' || it >= '\u007f' || it == ':' } ||
            value.any { it == '\r' || it == '\n' || it == '\u0000' }) return
        requestHeaders.keys.firstOrNull { it.equals(name, ignoreCase = true) }?.let(requestHeaders::remove)
        requestHeaders[name] = value
    }
    referer?.takeIf { it.isNotBlank() }?.let { addHeader("Referer", it) }
    inlineHeaders.forEach { (key, value) -> addHeader(key, value) }
    explicitHeaders.forEach { (key, value) -> addHeader(key, value) }
    return requestHeaders
}
