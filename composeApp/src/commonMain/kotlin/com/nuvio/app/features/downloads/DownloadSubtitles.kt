package com.nuvio.app.features.downloads

import com.nuvio.app.core.diagnostics.DownloadEvidence
import com.nuvio.app.core.diagnostics.Observability

import com.nuvio.app.features.addons.httpGetTextWithHeaders
import com.nuvio.app.features.player.PlayerSubtitleCueParser
import com.nuvio.app.features.player.loadAddonSubtitles
import com.nuvio.app.features.streams.StreamSubtitle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal object DownloadSubtitles {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun prepare(item: DownloadItem, localVideoUri: String): Unit = withContext(Dispatchers.Default) {
        val storage = DownloadSubtitleStorage(localVideoUri)
        val contentKey = item.videoId.takeIf { it.isNotBlank() } ?: item.fileName
        val manifest = readManifest(storage).takeIf { it.contentKey == null || it.contentKey == contentKey }
            ?: SubtitleManifest()
        val languagePolicy = com.nuvio.app.features.player.PlayerSettingsRepository.uiState.value.subtitleStyle.appearance.downloadLanguage
        val saved = manifest.tracks.filter { storage.localFileUri(it.fileName) != null }.toMutableList()
        // Revisit manifests sealed by the retired English-only policy without discarding saved tracks.
        if (manifest.complete && manifest.languagePolicyVersion >= 2 && manifest.downloadLanguage == languagePolicy && saved.size == manifest.tracks.size) {
            DownloadEvidence.event(item, "subtitle-manifest-reused", mapOf("saved" to saved.size.toLong()), subsystem = "media-assets")
            return@withContext
        }
        var nextFileIndex = (saved.maxOfOrNull { it.fileName.substringBefore('.').toIntOrNull() ?: -1 } ?: -1) + 1
        val requests = (item.subtitleRequests + listOfNotNull(com.nuvio.app.features.player.builtInEnglishSubtitleRequest(item.contentType, item.videoId))).distinctBy { it.url }
        val addonSubtitles = loadAddonSubtitles(requests).map {
            StreamSubtitle(url = it.url, language = it.language, name = it.display, headers = it.headers)
        }
        val internet = try {
            val identity = item.subtitleIdentity
            val existingEnglish = (item.sourceSubtitles + addonSubtitles).any { com.nuvio.app.features.player.SubtitleLanguageMatching.matchesLanguageCode(it.language, "en") }
            if (!existingEnglish && identity != null && com.nuvio.app.features.settings.NuvioEnhancedSettingsRepository.uiState.value.autoEnglishSubtitles) {
                val cached = com.nuvio.app.features.player.InternetSubtitlePlatform.cached(identity)
                val sub = cached ?: com.nuvio.app.features.player.discoverInternetEnglish(identity).firstOrNull { it.highConfidence }
                    ?.let { com.nuvio.app.features.player.downloadInternetEnglish(it) }
                listOfNotNull(sub?.let { StreamSubtitle(it.url, it.language, it.label ?: it.display, it.headers, it.addonName.orEmpty(), it.delayMs) })
            } else emptyList()
        } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
        val pending = (item.sourceSubtitles + internet + addonSubtitles)
            .distinctBy { it.url }
            .filter { languagePolicy == "all" || com.nuvio.app.features.player.SubtitleLanguageMatching.matchesLanguageCode(it.language, languagePolicy) }
            .filter { subtitle ->
                (subtitle.url.startsWith("https://", true) || subtitle.url.startsWith("http://", true) || subtitle.url.startsWith("file:") || subtitle.url.startsWith("content:")) &&
                    saved.none { it.sourceUrl == subtitle.url || it.sourceUrl == com.nuvio.app.features.cloudstream.sha256Hex(subtitle.url.encodeToByteArray()) }
            }
        DownloadEvidence.event(item, "subtitle-discovery", mapOf("sourceTracks" to item.sourceSubtitles.size.toLong(),
            "addonRequests" to requests.size.toLong(), "addonTracks" to addonSubtitles.size.toLong(),
            "internetTracks" to internet.size.toLong(), "pending" to pending.size.toLong(), "alreadySaved" to saved.size.toLong()), subsystem = "media-assets")
        var failedCount = 0
        for (batch in pending.chunked(4)) {
            val fetched = coroutineScope {
                batch.map { subtitle ->
                    async {
                        var body: String? = null
                        val subtitleId = Observability.privateId("subtitle", subtitle.url)
                        for (attempt in 0..1) {
                            Observability.event("media-assets", "subtitle-fetch", "DEBUG", mapOf("attempt" to attempt.toLong()), correlation = subtitleId, parent = DownloadEvidence.task(item.id))
                            body = try {
                                withTimeoutOrNull(15_000L) {
                                    com.nuvio.app.features.player.InternetSubtitlePlatform.readSubtitle(com.nuvio.app.features.player.prepareInternetSubtitle(subtitle.toOfflineAddon()))
                                }?.takeIf { it.isNotBlank() && PlayerSubtitleCueParser.parse(it, subtitle.url).isNotEmpty() }
                            } catch (error: Exception) {
                                if (error is CancellationException) throw error
                                null
                            }
                            if (body != null) break
                            Observability.event("media-assets", "subtitle-fetch-or-parse-failed", "WARN", mapOf("attempt" to attempt.toLong()), correlation = subtitleId, parent = DownloadEvidence.task(item.id))
                        }
                        subtitle to body
                    }
                }.awaitAll()
            }
            for ((subtitle, body) in fetched) {
                currentCoroutineContext().ensureActive()
                if (body == null) {
                    failedCount++
                    continue
                }
                val extension = PlayerSubtitleCueParser.fileExtension(body, subtitle.url)
                val fileName = "${nextFileIndex++}.$extension"
                try {
                    storage.write(fileName, body)
                    saved += DownloadedSubtitle(com.nuvio.app.features.cloudstream.sha256Hex(subtitle.url.encodeToByteArray()), fileName, subtitle.language, subtitle.name, subtitle.delayMs)
                    storage.write("manifest.json", json.encodeToString(SubtitleManifest(tracks = saved.toList())))
                    DownloadEvidence.event(item, "subtitle-stored", mapOf("characters" to body.length.toLong(), "saved" to saved.size.toLong()),
                        code = when (extension.lowercase()) { "srt", "vtt", "ass", "ssa", "ttml" -> extension.lowercase(); else -> "other" }, subsystem = "media-assets")
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    failedCount++
                    DownloadEvidence.event(item, "subtitle-write-failed", severity = "WARN", code = error::class.simpleName, subsystem = "media-assets")
                }
            }
        }
        currentCoroutineContext().ensureActive()
        // Nuvio Enhanced: only seal the manifest when nothing failed, so later runs
        // retry tracks that could not be fetched (e.g. a transient track failure).
        // An empty addon response may be a timeout, not a permanent absence of subtitles.
        val allFetched = failedCount == 0 && (requests.isEmpty() || addonSubtitles.isNotEmpty())
        val written = runCatching {
            storage.write(
                "manifest.json",
                json.encodeToString(
                    SubtitleManifest(
                        complete = allFetched,
                        languagePolicyVersion = 2,
                        downloadLanguage = languagePolicy,
                        contentKey = contentKey,
                        tracks = saved,
                    ),
                ),
            )
        }
        DownloadEvidence.event(item, "subtitle-preparation-result", mapOf("available" to (item.sourceSubtitles.size + addonSubtitles.size + internet.size).toLong(),
            "pending" to pending.size.toLong(), "failed" to failedCount.toLong(), "saved" to saved.size.toLong(),
            "manifestComplete" to if (allFetched && written.isSuccess) 1L else 0L),
            if (failedCount > 0 || written.isFailure) "WARN" else "INFO",
            if (pending.isEmpty() && saved.isEmpty()) "no-available-track-observed" else "attempted", "media-assets")
        Unit
    }

    private val selectedTrackMutex = kotlinx.coroutines.sync.Mutex()

    /** Save the user-selected track once; later playback reads it with no network. */
    suspend fun cacheSelected(localVideoUri: String, subtitle: com.nuvio.app.features.player.AddonSubtitle): String =
        withContext(Dispatchers.IO) {
            selectedTrackMutex.lock()
            try {
                val storage = DownloadSubtitleStorage(localVideoUri)
                val manifest = readManifest(storage)
                val existing = manifest.tracks.firstOrNull { (it.sourceUrl == subtitle.url || it.sourceUrl == com.nuvio.app.features.cloudstream.sha256Hex(subtitle.url.encodeToByteArray())) }
                existing?.let { track -> storage.localFileUri(track.fileName)?.let { return@withContext it } }
                val body = kotlinx.coroutines.withTimeout(20_000L) { com.nuvio.app.features.player.InternetSubtitlePlatform.readSubtitle(com.nuvio.app.features.player.prepareInternetSubtitle(subtitle)) }
                require(PlayerSubtitleCueParser.parse(body, subtitle.url).isNotEmpty()) { "Invalid subtitle response" }
                val extension = PlayerSubtitleCueParser.fileExtension(body, subtitle.url)
                val index = (manifest.tracks.maxOfOrNull { it.fileName.substringBefore('.').toIntOrNull() ?: -1 } ?: -1) + 1
                val fileName = "$index.$extension"
                storage.write(fileName, body)
                val saved = DownloadedSubtitle(com.nuvio.app.features.cloudstream.sha256Hex(subtitle.url.encodeToByteArray()), fileName, subtitle.language, subtitle.label ?: subtitle.display, subtitle.delayMs)
                storage.write("manifest.json", json.encodeToString(manifest.copy(
                    tracks = manifest.tracks.filterNot { (it.sourceUrl == subtitle.url || it.sourceUrl == com.nuvio.app.features.cloudstream.sha256Hex(subtitle.url.encodeToByteArray())) } + saved,
                )))
                requireNotNull(storage.localFileUri(fileName)) { "Subtitle could not be saved" }
            } finally {
                selectedTrackMutex.unlock()
            }
        }

    fun localSubtitles(localVideoUri: String): List<StreamSubtitle> {
        // Nuvio Enhanced: content:// SAF URIs are supported by DownloadSubtitleStorage too.
        if (!localVideoUri.startsWith("file:") && !localVideoUri.startsWith("content:")) return emptyList()
        val storage = DownloadSubtitleStorage(localVideoUri)
        return readManifest(storage).tracks.mapNotNull { track ->
            val uri = storage.localFileUri(track.fileName) ?: return@mapNotNull null
            StreamSubtitle(url = uri, language = track.language, name = track.name, source = "Local cache", delayMs = track.delayMs)
        }
    }

    private fun readManifest(storage: DownloadSubtitleStorage): SubtitleManifest =
        runCatching {
            storage.read("manifest.json")?.let { json.decodeFromString<SubtitleManifest>(it) }
        }.getOrNull() ?: SubtitleManifest()
}

@Serializable
private data class SubtitleManifest(
    val languagePolicyVersion: Int = 1,
    val downloadLanguage: String = "all",
    val complete: Boolean = false,
    /** Logical content identity (videoId, falling back to the download file name). */
    val contentKey: String? = null,
    val tracks: List<DownloadedSubtitle> = emptyList(),
)

@Serializable
private data class DownloadedSubtitle(
    val sourceUrl: String,
    val fileName: String,
    val language: String,
    val name: String? = null,
    val delayMs: Int? = null,
)

internal expect class DownloadSubtitleStorage(localVideoUri: String) {
    fun read(fileName: String): String?
    fun write(fileName: String, text: String)
    fun localFileUri(fileName: String): String?
    fun remove()
}

private fun StreamSubtitle.toOfflineAddon() = com.nuvio.app.features.player.AddonSubtitle(url, url, language, name ?: language, headers = headers.orEmpty(), delayMs = delayMs)
