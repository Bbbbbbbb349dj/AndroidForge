package com.nuvio.app.features.downloads

import com.nuvio.app.core.diagnostics.DownloadEvidence
import com.nuvio.app.core.diagnostics.Observability

import com.nuvio.app.features.player.PlayerSubtitleCueParser
import com.nuvio.app.features.player.loadAddonSubtitles
import com.nuvio.app.features.streams.StreamSubtitle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal class OfflineSubtitleFailure(val category: String, val status: Int = -1) : Exception(category)

internal object DownloadSubtitles {
    private val json = Json { ignoreUnknownKeys = true }
    private val preparationPermit = Semaphore(1)
    private const val FAILURE_COOLDOWN_MS = 15 * 60 * 1000L
    private const val DISCOVERY_COOLDOWN_MS = 60_000L
    private const val MAX_FAILURE_IDENTITIES = 256
    private val manifestLocks = Array(32) { kotlinx.coroutines.sync.Mutex() }
    private fun manifestLock(uri: String) = manifestLocks[(uri.hashCode() and Int.MAX_VALUE) % manifestLocks.size]

    suspend fun prepare(item: DownloadItem, localVideoUri: String) =
        prepare(item, localVideoUri) { subtitle ->
            com.nuvio.app.features.player.InternetSubtitlePlatform.readSubtitle(
                com.nuvio.app.features.player.prepareInternetSubtitle(subtitle.toOfflineAddon()))
        }

    suspend fun prepare(
        item: DownloadItem,
        localVideoUri: String,
        readTrack: suspend (StreamSubtitle) -> String,
    ): Unit = withContext(Dispatchers.Default) {
        if (!item.recoveryFilters.saveSubtitles) return@withContext
        preparationPermit.withPermit { manifestLock(localVideoUri).withLock {
        val storage = DownloadSubtitleStorage(localVideoUri)
        val contentKey = item.videoId.takeIf { it.isNotBlank() } ?: item.fileName
        val manifest = readManifest(storage).takeIf { it.contentKey == null || it.contentKey == contentKey }
            ?: SubtitleManifest()
        val languagePolicy = item.recoveryFilters.subtitleLanguages.takeIf { it.isNotEmpty() }?.sorted()?.joinToString(",") ?: com.nuvio.app.features.player.PlayerSettingsRepository.uiState.value.subtitleStyle.appearance.downloadLanguage
        val requests = (item.subtitleRequests + listOfNotNull(com.nuvio.app.features.player.builtInEnglishSubtitleRequest(item.contentType, item.videoId))).distinctBy { it.url }
        fun trackKey(subtitle: StreamSubtitle): String {
            val headers = subtitle.headers.orEmpty().entries.sortedBy { it.key.lowercase() }
                .joinToString("\n") { "${it.key.lowercase()}:${it.value}" }
            return com.nuvio.app.features.cloudstream.sha256Hex((subtitle.url + "\n" + headers).encodeToByteArray())
        }
        // A refreshed source with new URLs or request credentials must not inherit the
        // old discovery cooldown. Persist only opaque fingerprints, never raw headers.
        val discoveryKey = com.nuvio.app.features.cloudstream.sha256Hex(
            (item.sourceSubtitles.map(::trackKey).sorted() + requests.map { it.url }.sorted()).joinToString("\u0000").encodeToByteArray())
        val sameDiscovery = manifest.discoveryKey == discoveryKey
        val saved = manifest.tracks.filter { storage.localFileUri(it.fileName) != null }.toMutableList()
        // Revisit manifests sealed by the retired English-only policy without discarding saved tracks.
        if (manifest.complete && (sameDiscovery || manifest.discoveryKey == null) && manifest.languagePolicyVersion >= 2 && manifest.downloadLanguage == languagePolicy && saved.size == manifest.tracks.size) {
            DownloadEvidence.event(item, "subtitle-manifest-reused", mapOf("saved" to saved.size.toLong()), subsystem = "media-assets")
            return@withLock
        }
        val now = DownloadsClock.nowEpochMs()
        val samePolicy = manifest.downloadLanguage == languagePolicy
        // Never classify a transient failure as success. Persist only hashed track identities
        // with an expiry so a transfer restart does not immediately repeat failed HTTP calls.
        val failures = (if (samePolicy) manifest.failedAtMs else emptyMap())
            .filterValues { now - it in 0L until FAILURE_COOLDOWN_MS }
            .toMutableMap()
        if (samePolicy && sameDiscovery && saved.size == manifest.tracks.size &&
            manifest.discoveryFinishedAtMs > 0 && now - manifest.discoveryFinishedAtMs in 0L until DISCOVERY_COOLDOWN_MS) {
            DownloadEvidence.event(item, "subtitle-discovery-cooled-down", subsystem = "media-assets")
            return@withLock
        }
        fun checkpoint(complete: Boolean = false, finishedAt: Long = 0L) {
            storage.write("manifest.json", json.encodeToString(SubtitleManifest(
                complete = complete, languagePolicyVersion = 2, downloadLanguage = languagePolicy,
                contentKey = contentKey, tracks = saved.toList(),
                failedAtMs = failures.entries.sortedByDescending { it.value }.take(MAX_FAILURE_IDENTITIES).associate { it.key to it.value },
                discoveryFinishedAtMs = finishedAt, discoveryKey = discoveryKey,
            )))
        }
        var nextFileIndex = (saved.maxOfOrNull { it.fileName.substringBefore('.').toIntOrNull() ?: -1 } ?: -1) + 1
        val discovered = try { withTimeoutOrNull(10_000L) { loadAddonSubtitles(requests) } }
        catch (error: CancellationException) { throw error }
        catch (_: Exception) { null }
        val addonSubtitles = discovered.orEmpty().map {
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
        val savedSources = saved.mapTo(HashSet()) { it.sourceUrl }
        val pending = (item.sourceSubtitles + internet + addonSubtitles)
            .distinctBy { it.url }
            .filter { languagePolicy == "best" || languagePolicy == "all" || languagePolicy.split(",").any { code -> com.nuvio.app.features.player.SubtitleLanguageMatching.matchesLanguageCode(it.language, code) } }
            .filter { subtitle ->
                (subtitle.url.startsWith("https://", true) || subtitle.url.startsWith("http://", true) || subtitle.url.startsWith("file:") || subtitle.url.startsWith("content:")) &&
                    subtitle.url !in savedSources &&
                    com.nuvio.app.features.cloudstream.sha256Hex(subtitle.url.encodeToByteArray()) !in savedSources
            }
        DownloadEvidence.event(item, "subtitle-discovery", mapOf("sourceTracks" to item.sourceSubtitles.size.toLong(),
            "addonRequests" to requests.size.toLong(), "addonTracks" to addonSubtitles.size.toLong(),
            "internetTracks" to internet.size.toLong(), "pending" to pending.size.toLong(), "alreadySaved" to saved.size.toLong()), subsystem = "media-assets")
        // Try one track in each language before spending the grace window on duplicates.
        val groups = pending.groupBy { it.language.lowercase() }.values
        val attempts = groups.flatMap { tracks -> tracks.mapIndexed { index, track -> index to track } }
            .sortedBy { it.first }.map { (_, track) -> track to trackKey(track) }
        val languageWins=saved.mapTo(hashSetOf()) {it.language.trim().lowercase()}
        val triesByLanguage=mutableMapOf<String,Int>()
        val bodies=saved.mapNotNullTo(hashSetOf()) { it.bodyHash }
        val cooledDown = attempts.count { it.second in failures }
        var failedCount = cooledDown
        if (cooledDown > 0) DownloadEvidence.event(item, "subtitle-failure-cooldown", mapOf("skipped" to cooledDown.toLong()), subsystem = "media-assets")
        var dirty = 0
        var lastCheckpoint = DownloadsClock.nowEpochMs()
        fun changed() {
            dirty++
            val nowMs = DownloadsClock.nowEpochMs()
            if (dirty >= 8 || nowMs - lastCheckpoint >= 1_000L) {
                checkpoint()
                dirty = 0
                lastCheckpoint = nowMs
            }
        }
        try {
            for ((subtitle, key) in attempts) {
                if (key in failures) continue
                val language=subtitle.language.trim().lowercase()
                if(languagePolicy=="best") {
                    val tries=triesByLanguage[language] ?: 0
                    if(language in languageWins || tries>=3) continue
                    triesByLanguage[language]=tries+1
                }
                currentCoroutineContext().ensureActive()
                val subtitleId = Observability.privateId("subtitle", subtitle.url)
                Observability.event("media-assets", "subtitle-fetch", "DEBUG", mapOf("attempt" to 1L),
                    correlation = subtitleId, parent = DownloadEvidence.task(item.id))
                var category = "transport"
                var status = -1
                val body = try {
                    val text = withTimeoutOrNull(15_000L) { readTrack(subtitle) }
                        ?: throw OfflineSubtitleFailure("timeout")
                    if (text.isBlank()) throw OfflineSubtitleFailure("empty")
                    if (text.length > 2 * 1024 * 1024 || text.count { it == '\n' } > 100_000) {
                        throw OfflineSubtitleFailure("size-limit")
                    }
                    category = "parse"
                    text.takeIf { PlayerSubtitleCueParser.parse(it, subtitle.url).isNotEmpty() }
                } catch (error: CancellationException) {
                    Observability.event("media-assets", "subtitle-cancelled", "INFO",
                        correlation = subtitleId, parent = DownloadEvidence.task(item.id))
                    throw error
                } catch (error: Exception) {
                    if (error is OfflineSubtitleFailure) {
                        category = error.category
                        status = error.status
                    }
                    null
                }
                if (body == null) {
                    failedCount++
                    failures[key] = DownloadsClock.nowEpochMs()
                    changed()
                    Observability.event("media-assets", "subtitle-failed", "WARN", mapOf(
                        "attempt" to 1L, "status" to status.toLong()), code = category,
                        correlation = subtitleId, parent = DownloadEvidence.task(item.id))
                    continue
                }
                val digest=com.nuvio.app.features.cloudstream.sha256Hex(body.encodeToByteArray())+
                    "|"+subtitle.language.lowercase()+"|"+(subtitle.delayMs ?: 0)
                if(digest in bodies) {
                    DownloadEvidence.event(item,"subtitle-duplicate",subsystem="media-assets")
                    continue
                }
                val extension = PlayerSubtitleCueParser.fileExtension(body, subtitle.url)
                val fileName = "${nextFileIndex++}.$extension"
                try {
                    storage.write(fileName, body)
                    saved += DownloadedSubtitle(com.nuvio.app.features.cloudstream.sha256Hex(subtitle.url.encodeToByteArray()), fileName, subtitle.language, subtitle.name, subtitle.delayMs,digest)
                    bodies.add(digest)
                    languageWins.add(language)
                    failures.remove(key)
                    changed()
                    DownloadEvidence.event(item, "subtitle-stored", mapOf("characters" to body.length.toLong(), "saved" to saved.size.toLong()),
                        code = when (extension.lowercase()) { "srt", "vtt", "ass", "ssa", "ttml" -> extension.lowercase(); else -> "other" }, subsystem = "media-assets")
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    failedCount++
                    DownloadEvidence.event(item, "subtitle-write-failed", severity = "WARN", code = error::class.simpleName, subsystem = "media-assets")
                }
            }
            currentCoroutineContext().ensureActive()
        } catch (error: Exception) {
            // Flush before ownership handoff, so fast failures cannot loop on restart.
            if (dirty > 0) runCatching { checkpoint() }
            throw error
        }
        // Nuvio Enhanced: only seal the manifest when nothing failed, so later runs
        // retry tracks that could not be fetched (e.g. a transient track failure).
        // An empty addon response may be a timeout, not a permanent absence of subtitles.
        val allFetched = failedCount == 0 && (requests.isEmpty() || addonSubtitles.isNotEmpty())
        val written = runCatching {
            checkpoint(complete = allFetched, finishedAt = DownloadsClock.nowEpochMs())
        }
        DownloadEvidence.event(item, "subtitle-preparation-result", mapOf("available" to (item.sourceSubtitles.size + addonSubtitles.size + internet.size).toLong(),
            "pending" to pending.size.toLong(), "failed" to failedCount.toLong(), "saved" to saved.size.toLong(),
            "manifestComplete" to if (allFetched && written.isSuccess) 1L else 0L),
            if (failedCount > 0 || written.isFailure) "WARN" else "INFO",
            if (pending.isEmpty() && saved.isEmpty()) "no-available-track-observed" else "attempted", "media-assets")
        Unit
        } }
    }

    /** Save the user-selected track once; later playback reads it with no network. */
    suspend fun cacheSelected(localVideoUri: String, subtitle: com.nuvio.app.features.player.AddonSubtitle): String =
        withContext(Dispatchers.IO) {
            val selectedTrackMutex = manifestLock(localVideoUri)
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

    suspend fun restore(uri:String,video:String,name:String,language:String,delay:Int?,body:String) {
        manifestLock(uri).withLock {
            val storage=DownloadSubtitleStorage(uri)
            val old=readManifest(storage)
            if(old.contentKey!=null && old.contentKey!=video) return@withLock
            if(old.tracks.any {it.fileName==name} && storage.localFileUri(name)!=null) return@withLock
            storage.write(name,body)
            val track=DownloadedSubtitle(name.substringBefore('.'),name,language.take(40),delayMs=delay)
            storage.write("manifest.json",json.encodeToString(old.copy(contentKey=video,
                tracks=old.tracks.filterNot {it.fileName==name}+track)))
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
    val failedAtMs: Map<String, Long> = emptyMap(),
    val discoveryFinishedAtMs: Long = 0L,
    val discoveryKey: String? = null,
)

@Serializable
private data class DownloadedSubtitle(
    val sourceUrl: String,
    val fileName: String,
    val language: String,
    val name: String? = null,
    val delayMs: Int? = null,
    val bodyHash:String? = null,
)

internal expect class DownloadSubtitleStorage(localVideoUri: String) {
    fun read(fileName: String): String?
    fun write(fileName: String, text: String)
    fun localFileUri(fileName: String): String?
    fun remove()
}

private fun StreamSubtitle.toOfflineAddon() = com.nuvio.app.features.player.AddonSubtitle(url, url, language, name ?: language, headers = headers.orEmpty(), delayMs = delayMs)
