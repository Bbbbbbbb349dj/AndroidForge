package com.nuvio.app.features.player

import androidx.compose.runtime.*
import com.nuvio.app.features.settings.NuvioEnhancedSettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

internal val LocalInternetSubtitleIdentity = staticCompositionLocalOf<InternetMediaIdentity?> { null }
internal val LocalInternetSubtitleStatus = staticCompositionLocalOf<String?> { null }
internal val LocalInternetSubtitleSuggestions = staticCompositionLocalOf<List<InternetSubtitleCandidate>> { emptyList() }

/** Stable content AND release identity. Anime IDs are never guessed into season numbering. */
@Serializable
data class InternetMediaIdentity(
    val contentId: String,
    val type: String,
    val title: String,
    val imdbId: String? = null,
    val tmdbId: Int? = null,
    val year: Int? = null,
    val season: Int? = null,
    val episode: Int? = null,
    val episodeTitle: String? = null,
    val filename: String? = null,
    val size: Long? = null,
    val hash: String? = null,
    val durationMs: Long = 0,
    val releaseIdentity: String,
) {
    val isEpisode get() = type == "series"
    val cacheIdentity get() = listOf(contentId, type, season, episode, filename, size, hash, durationMs / 1000, releaseIdentity).joinToString("\u0000")
}

internal data class InternetSubtitleCandidate(val fileId: Long, val name: String, val highConfidence: Boolean, val sdh: Boolean)
internal class SubtitleProviderUnavailable(message: String) : Exception(message)

/** Android stores credentials with the system keystore and exact-release cache in private files. */
internal expect object InternetSubtitlePlatform {
    suspend fun readSubtitle(url: String): String
    fun configuration(): Pair<String, String>
    fun saveConfiguration(apiKey: String, token: String)
    suspend fun login(apiKey: String, username: String, password: String): String
    suspend fun request(path: String, parameters: Map<String, String> = emptyMap(), body: String? = null): String
    suspend fun cached(identity: InternetMediaIdentity): AddonSubtitle?
    suspend fun remember(identity: InternetMediaIdentity, subtitle: AddonSubtitle, localUri: String, delayMs: Int)
    suspend fun clearCache()
}

private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.takeUnless { it.isBlank() || it == "0" }
private fun String.releaseKey(): String {
    val name = substringAfterLast('/').lowercase()
    val base = if (name.substringAfterLast('.') in setOf("mp4", "mkv", "webm", "avi", "srt", "vtt", "ass", "ssa", "ttml")) name.substringBeforeLast('.') else name
    return base.filter(Char::isLetterOrDigit)
}

/** Contradictions always reject, irrespective of hash, popularity, or relaxed suggestion setting. */
internal fun matchInternetSubtitle(identity: InternetMediaIdentity, attributes: JsonObject): List<InternetSubtitleCandidate> {
    if (attributes.text("language") != "en" || attributes["ai_translated"]?.jsonPrimitive?.booleanOrNull == true ||
        attributes["machine_translated"]?.jsonPrimitive?.booleanOrNull == true || attributes["foreign_parts_only"]?.jsonPrimitive?.booleanOrNull == true) return emptyList()
    val feature = attributes["feature_details"] as? JsonObject ?: return emptyList()
    val resultEpisode = feature.text("feature_type").equals("Episode", true)
    if (identity.isEpisode != resultEpisode) return emptyList()
    if (!identity.isEpisode && !feature.text("feature_type").equals("Movie", true)) return emptyList()
    fun id(value: String?) = value?.removePrefix("tt")?.trimStart('0')
    val resultImdb = feature.text(if (resultEpisode) "parent_imdb_id" else "imdb_id")
    val resultTmdb = feature.text(if (resultEpisode) "parent_tmdb_id" else "tmdb_id")?.toIntOrNull()
    if (identity.imdbId != null && resultImdb != null && id(identity.imdbId) != id(resultImdb)) return emptyList()
    if (identity.tmdbId != null && resultTmdb != null && identity.tmdbId != resultTmdb) return emptyList()
    if (!resultEpisode && identity.year != null && feature.text("year")?.toIntOrNull()?.let { it != identity.year } == true) return emptyList()
    if (resultEpisode && (identity.season == null || identity.episode == null ||
        feature.text("season_number")?.toIntOrNull() != identity.season || feature.text("episode_number")?.toIntOrNull() != identity.episode)) return emptyList()
    val stable = (identity.imdbId != null && resultImdb != null && id(identity.imdbId) == id(resultImdb)) ||
        (identity.tmdbId != null && resultTmdb == identity.tmdbId)
    val hashMatch = identity.hash != null && attributes["moviehash_match"]?.jsonPrimitive?.booleanOrNull == true
    if (!stable && !hashMatch) return emptyList()
    if (identity.isEpisode && identity.contentId.substringBefore(':') in setOf("mal", "kitsu", "anilist") && !hashMatch) return emptyList() // no guessed absolute/season conversion
    val release = attributes.text("release").orEmpty()
    val videoName = identity.filename.orEmpty().releaseKey()
    val editions = listOf("extended", "directorscut", "theatrical", "unrated", "remastered")
    if (videoName.isNotEmpty() && editions.any { (it in release.releaseKey()) != (it in videoName) }) return emptyList()
    return (attributes["files"] as? JsonArray).orEmpty().mapNotNull { file ->
        val obj = file as? JsonObject ?: return@mapNotNull null
        val name = obj.text("file_name") ?: return@mapNotNull null
        if (identity.isEpisode) {
            val numbered = Regex("(?i)s(\\d{1,3})[ ._-]*e(\\d{1,4})").find(name)
            if (numbered != null && (numbered.groupValues[1].toIntOrNull() != identity.season || numbered.groupValues[2].toIntOrNull() != identity.episode)) return@mapNotNull null
        }
        val fileId = obj.text("file_id")?.toLongOrNull() ?: return@mapNotNull null
        val exactRelease = videoName.length >= 12 && (name.releaseKey() == videoName || release.releaseKey() == videoName)
        InternetSubtitleCandidate(fileId, name, hashMatch || (stable && exactRelease), attributes["hearing_impaired"]?.jsonPrimitive?.booleanOrNull == true)
    }
}

internal suspend fun discoverInternetEnglish(identity: InternetMediaIdentity): List<InternetSubtitleCandidate> {
    val parameters = mutableMapOf("languages" to "en", "ai_translated" to "exclude", "machine_translated" to "exclude")
    identity.imdbId?.removePrefix("tt")?.toLongOrNull()?.let { parameters[if (identity.isEpisode) "parent_imdb_id" else "imdb_id"] = it.toString() }
    identity.tmdbId?.let { parameters[if (identity.isEpisode) "parent_tmdb_id" else "tmdb_id"] = it.toString() }
    if (identity.isEpisode) {
        val s = identity.season ?: return emptyList()
        val e = identity.episode ?: return emptyList()
        parameters["season_number"] = "$s"; parameters["episode_number"] = "$e"
    }
    identity.hash?.let { parameters["moviehash"] = it }
    if (parameters.keys.none { it in setOf("imdb_id", "parent_imdb_id", "tmdb_id", "parent_tmdb_id", "moviehash") }) return emptyList()
    val response = Json.parseToJsonElement(InternetSubtitlePlatform.request("subtitles", parameters)).jsonObject
    return (response["data"] as? JsonArray).orEmpty().take(100).flatMap { element ->
        (element.jsonObject["attributes"] as? JsonObject)?.let { matchInternetSubtitle(identity, it) }.orEmpty()
    }.distinctBy { it.fileId }.sortedByDescending { it.highConfidence }
}

internal suspend fun downloadInternetEnglish(candidate: InternetSubtitleCandidate): AddonSubtitle {
    val response = Json.parseToJsonElement(InternetSubtitlePlatform.request("download", body = buildJsonObject {
        put("file_id", candidate.fileId); put("sub_format", "srt")
    }.toString())).jsonObject
    val link = response.text("link") ?: throw SubtitleProviderUnavailable("Subtitle provider download quota or account unavailable")
    require(link.startsWith("https://")) { "Insecure subtitle provider response" }
    return AddonSubtitle("opensubtitles:${candidate.fileId}", link, "en", "English · OpenSubtitles",
        addonName = "Internet · OpenSubtitles", label = candidate.name, isSdh = candidate.sdh, format = "srt")
}

internal fun PlayerScreenRuntime.internetMediaIdentity(): InternetMediaIdentity {
    val meta = (metaUiState.meta ?: playerMeta)?.takeIf { it.id == parentMetaId }
    val imdb = meta?.imdbId ?: parentMetaId.takeIf { Regex("tt[0-9]+").matches(it) }
    return InternetMediaIdentity(parentMetaId, if (isSeries || (activeSeasonNumber != null && activeEpisodeNumber != null)) "series" else "movie", title, imdbId = imdb,
        tmdbId = parentMetaId.removePrefix("tmdb:").takeIf { parentMetaId.startsWith("tmdb:") }?.toIntOrNull(),
        year = meta?.releaseInfo?.take(4)?.toIntOrNull(), season = activeSeasonNumber, episode = activeEpisodeNumber,
        episodeTitle = activeEpisodeTitle, filename = activeSourceFilename ?: activeStream?.behaviorHints?.filename ?: sourceFilenameFromUrl(activeSourceUrl),
        size = activeSubtitleExtras?.videoSize ?: activeStream?.behaviorHints?.videoSize,
        hash = activeSubtitleExtras?.videoHash ?: activeStream?.behaviorHints?.videoHash,
        durationMs = playbackSnapshot.durationMs,
        releaseIdentity = activeSourceIdentityKey ?: activeSourceUrl)
}

@Composable
internal fun PlayerScreenRuntime.BindAutomaticInternetSubtitles() {
    val settings by NuvioEnhancedSettingsRepository.uiState.collectAsState()
    LaunchedEffect(activePlaybackIdentity, initialLoadCompleted, settings.autoEnglishSubtitles, settings.strictInternetSubtitles,
        isUserExplicitSubtitleSelection, playerController, internetSubtitleRefresh, externalSubtitles) {
        internetSubtitleStatus = null
        if (!settings.autoEnglishSubtitles || !initialLoadCompleted || isLiveTvPlayback || isUserExplicitSubtitleSelection || playerController == null) return@LaunchedEffect
        val session = activePlaybackIdentity
        val profile = com.nuvio.app.features.profiles.ProfileRepository.activeProfileId
        delay(1800) // embedded/source callback discovery; never on the video startup critical path
        fun permitted() = com.nuvio.app.features.profiles.ProfileRepository.activeProfileId == profile && activePlaybackIdentity == session && !isUserExplicitSubtitleSelection &&
            NuvioEnhancedSettingsRepository.uiState.value.autoEnglishSubtitles
        val embedded = subtitleTracks.firstOrNull { SubtitleLanguageMatching.matchesLanguageCode(it.language.orEmpty(), "en") && !it.isForced }
        if (embedded != null) {
            playerController?.selectSubtitleTrack(embedded.index); selectedSubtitleIndex = embedded.index
            automaticEnglishAttached = true; preferredSubtitleSelectionApplied = true; return@LaunchedEffect
        }
        val suppliedUrls = externalSubtitles.map { it.url }.toSet()
        val supplied = addonSubtitles.filter { it.url in suppliedUrls && SubtitleLanguageMatching.matchesLanguageCode(it.language, "en") && !it.isForced }
            .sortedBy { if (it.addonName?.startsWith("CloudStream") == true) 1 else if (it.addonName?.startsWith("Stremio") == true) 3 else 0 }
        if (supplied.isNotEmpty()) {
            for (sub in supplied.take(4)) {
                try {
                    prepareInternetSubtitle(sub)
                    if (!permitted()) return@LaunchedEffect
                    automaticEnglishAttached = true
                    selectedAddonSubtitleId = sub.selectionKey; useCustomSubtitles = true; selectedSubtitleIndex = -1
                    attachRuntimeAddonSubtitle(sub, AddonSubtitleAttachment.Preferred)
                    return@LaunchedEffect
                } catch (e: CancellationException) { throw e } catch (_: Exception) { /* try next usable source */ }
            }
        }
        val cacheIdentity = internetMediaIdentity()
        var identity = cacheIdentity
        try {
            InternetSubtitlePlatform.cached(identity)?.let { cached ->
                if (!permitted()) return@LaunchedEffect
                internetSubtitleTracks = listOf(cached)
                automaticEnglishAttached = true
                selectedAddonSubtitleId = cached.selectionKey; selectedSubtitleIndex = -1; useCustomSubtitles = true
                attachRuntimeAddonSubtitle(cached, AddonSubtitleAttachment.Restored)
                internetSubtitleStatus = "English subtitles loaded · Local cache"
                return@LaunchedEffect
            }
            if (activeSourceUrl.isLocalSubtitleUri()) return@LaunchedEffect // offline sidecars handled by existing renderer
            internetSubtitleStatus = "Searching for English subtitles…"
            val result = withTimeoutOrNull(50_000) {
                if (identity.hash == null && !isNetworkOffline()) {
                    withTimeoutOrNull(5000) { computeVideoHash(activeSourceUrl, activeSourceHeaders) }?.let { (hash, size) -> identity = identity.copy(hash = hash, size = size) }
                }
                val candidates = discoverInternetEnglish(identity)
                val candidate = candidates.firstOrNull { it.highConfidence }
                if (candidate == null) {
                    internetSubtitleStatus = if (candidates.isEmpty()) "No matching English subtitles found." else "Matching subtitles found · release uncertain; manual selection required"
                    internetSubtitleSuggestions = if (settings.strictInternetSubtitles) candidates.filter { it.highConfidence } else candidates
                    return@withTimeoutOrNull false
                }
                internetSubtitleStatus = "Matching subtitles found"
                val subtitle = downloadInternetEnglish(candidate)
                val local = prepareInternetSubtitle(subtitle)
                if (!permitted()) return@withTimeoutOrNull false
                InternetSubtitlePlatform.remember(cacheIdentity, subtitle, local, 0)
                val cached = InternetSubtitlePlatform.cached(cacheIdentity) ?: subtitle.copy(url = local)
                internetSubtitleTracks = listOf(cached)
                automaticEnglishAttached = true
                selectedAddonSubtitleId = cached.selectionKey; selectedSubtitleIndex = -1; useCustomSubtitles = true
                attachRuntimeAddonSubtitle(cached, AddonSubtitleAttachment.Preferred)
                preferredSubtitleSelectionApplied = true
                automaticEnglishAttached = true
                internetSubtitleStatus = "English subtitles loaded"
                true
            }
            if (result == null) internetSubtitleStatus = "Subtitle provider unavailable"
        } catch (e: CancellationException) { throw e
        } catch (e: SubtitleProviderUnavailable) { internetSubtitleStatus = e.message ?: "Subtitle provider unavailable"
        } catch (_: Exception) { internetSubtitleStatus = "Subtitle provider unavailable" }
    }
}
