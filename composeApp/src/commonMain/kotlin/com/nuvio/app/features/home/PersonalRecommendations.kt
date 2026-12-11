package com.nuvio.app.features.home

import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.library.LibraryItem
import com.nuvio.app.features.library.toMetaPreview
import com.nuvio.app.features.watched.WatchedItem
import com.nuvio.app.features.watchprogress.WatchProgressEntry
import kotlinx.serialization.Serializable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt

@Serializable
internal enum class RecommendationFeedback { More, Less, Hidden, Watched }

@Serializable
internal data class RecommendationReaction(
    val name: String, val feedback: RecommendationFeedback,
    val features: List<String> = emptyList(),
)

@Serializable
internal data class RecommendationViewing(val watchedMs: Long = 0, val sessions: Int = 0,
    val lastWatchedAt: Long = 0, val completions: Int = 0)

@Serializable
internal data class RecommendationPreferences(
    val enabled: Boolean = true,
    val reactions: Map<String, RecommendationReaction> = emptyMap(),
    val viewing: Map<String, RecommendationViewing> = emptyMap(),
) {
    fun update(item: MetaPreview, details: MetaDetails?, feedback: RecommendationFeedback): RecommendationPreferences =
        copy(reactions = reactions + (recommendationKey(item.type, item.id) to
            RecommendationReaction(item.name, feedback, recommendationFeatures(item, details).toList())))
}

internal object RecommendationPreferencesStore {
    private val json = Json { ignoreUnknownKeys = true }
    private val states = mutableMapOf<Int, MutableStateFlow<RecommendationPreferences>>()
    fun observe(profileId: Int): StateFlow<RecommendationPreferences> =
        states.getOrPut(profileId) { MutableStateFlow(load(profileId)) }
    private fun load(profileId: Int): RecommendationPreferences =
        runCatching {
            HomeCatalogSettingsStorage.loadRecommendationPreferences(profileId)
                ?.let { json.decodeFromString(RecommendationPreferences.serializer(), it) }
        }.getOrNull() ?: RecommendationPreferences()
    fun save(profileId: Int, preferences: RecommendationPreferences) {
        HomeCatalogSettingsStorage.saveRecommendationPreferences(profileId,
            json.encodeToString(RecommendationPreferences.serializer(), preferences))
        states.getOrPut(profileId) { MutableStateFlow(preferences) }.value = preferences
    }
    fun recordViewing(profileId: Int, key: String, elapsedMs: Long, sessions: Int, completions: Int, now: Long) {
        if (elapsedMs <= 0 && sessions == 0 && completions == 0) return
        val current = observe(profileId).value
        val previous = current.viewing[key] ?: RecommendationViewing()
        val updated = previous.copy(
            watchedMs = previous.watchedMs + elapsedMs.coerceAtLeast(0),
            sessions = previous.sessions + sessions,
            completions = previous.completions + completions,
            lastWatchedAt = now,
        )
        val viewing = (current.viewing + (key to updated)).entries
            .sortedByDescending { it.value.lastWatchedAt }.take(1500).associate { it.key to it.value }
        save(profileId, current.copy(viewing = viewing))
    }

}

internal fun recommendationKey(type: String, id: String): String {
    val normalized = when (type.trim().lowercase()) {
        "movie", "film" -> "movie"
        "series", "tv", "show", "tvshow", "anime" -> "series"
        else -> type.trim().lowercase()
    }
    return "$normalized:${id.trim().lowercase()}"
}

internal fun recommendationFeatures(item: MetaPreview, details: MetaDetails?): Set<String> =
    buildSet {
        (item.genres + details?.genres.orEmpty()).forEach { if (it.isNotBlank()) add("genre:${it.trim().lowercase()}") }
        (details?.language ?: item.language)?.takeIf { it.isNotBlank() }?.let { add("language:${it.trim().lowercase()}") }
        details?.director.orEmpty().take(4).forEach { if (it.isNotBlank()) add("director:${it.trim().lowercase()}") }
        details?.cast.orEmpty().take(6).forEach { if (it.name.isNotBlank()) add("cast:${it.name.trim().lowercase()}") }
    }

internal data class RecommendationPick(val item: MetaPreview, val score: Double, val reason: String)
internal data class RecommendationResult(val shelves: List<HomeSmartShelf>, val reasons: Map<String, String>, val topGenres: List<String>)

internal fun rankPersonalRecommendations(
    sections: List<HomeCatalogSection>, library: List<LibraryItem>,
    progress: List<WatchProgressEntry>, watched: List<WatchedItem>,
    preferences: RecommendationPreferences, details: Map<String, MetaDetails>, now: Long,
): RecommendationResult {
    if (!preferences.enabled) return RecommendationResult(emptyList(), emptyMap(), emptyList())
    val catalog = (sections.flatMap { it.items } + details.values.flatMap { it.moreLikeThis.take(16) })
        .filter { recommendationKey(it.type, it.id).substringBefore(':') in setOf("movie", "series") }
        .distinctBy { recommendationKey(it.type, it.id) }
    val previews = (catalog + library.map { it.toMetaPreview() } + details.values.map {
        MetaPreview(it.id, it.type, it.name, genres = it.genres, language = it.language)
    }).associateBy { recommendationKey(it.type, it.id) }
    val weights = mutableMapOf<String, Double>()
    fun add(features: Set<String>, weight: Double) {
        features.forEach { f -> weights[f] = (weights[f] ?: 0.0) + weight }
    }
    fun learn(key: String, weight: Double) {
        val item = previews[key] ?: return
        add(recommendationFeatures(item, details[key]), weight)
    }
    fun decay(at: Long): Double = exp(-((now - at).coerceAtLeast(0L) / 86_400_000.0) / 120.0).coerceAtLeast(.12)
    library.distinctBy { recommendationKey(it.type, it.id) }.forEach {
        learn(recommendationKey(it.type, it.id), .8 * decay(it.savedAtEpochMs))
    }
    // Existing progress is a historical signal. New sessions provide actual elapsed viewing below.
    progress.groupBy { recommendationKey(it.parentMetaType, it.parentMetaId) }.forEach { (key, rows) ->
        val best = rows.maxByOrNull { it.progressFraction } ?: return@forEach
        if (best.isEffectivelyCompleted || (best.lastPositionMs >= 600_000L && best.progressFraction >= .15f)) {
            learn(key, (if (best.isEffectivelyCompleted) 3.0 else best.progressFraction.toDouble() * 1.8) * decay(best.lastUpdatedEpochMs))
        }
    }
    watched.groupBy { recommendationKey(it.type, it.id) }.forEach { (key, rows) ->
        learn(key, 2.5 * decay(rows.maxOf { it.markedAtEpochMs }))
    }
    preferences.viewing.forEach { (key, viewed) ->
        if (viewed.watchedMs >= 300_000L) {
            val hours = viewed.watchedMs / 3_600_000.0
            learn(key, (ln(1.0 + hours) * 2 + viewed.completions.coerceAtMost(3) * 0.8) * decay(viewed.lastWatchedAt))
        }
    }
    preferences.reactions.forEach { (key, reaction) ->
        val weight = when (reaction.feedback) {
            RecommendationFeedback.More -> 5.0
            RecommendationFeedback.Less -> -5.0
            else -> 0.0
        }
        if (reaction.features.isNotEmpty()) add(reaction.features.toSet(), weight) else learn(key, weight)
    }
    val excluded = watched.map { recommendationKey(it.type, it.id) }.toMutableSet()
    excluded += progress.filter { it.isEffectivelyCompleted }.map { recommendationKey(it.parentMetaType, it.parentMetaId) }
    // Already-watching series belong in Continue Watching, not discovery.
    excluded += progress.filter { it.lastPositionMs >= 600_000L && it.progressFraction >= .15f }
        .map { recommendationKey(it.parentMetaType, it.parentMetaId) }
    excluded += preferences.viewing.filterValues { it.completions > 0 || it.watchedMs >= 600_000L }.keys
    excluded += preferences.reactions.filterValues {
        it.feedback == RecommendationFeedback.Hidden || it.feedback == RecommendationFeedback.Watched
    }.keys
    val positive = weights.filterValues { it > 0.0 }
    val topGenres = positive.entries.filter { it.key.startsWith("genre:") }.sortedByDescending { it.value }
        .take(5).map { it.key.substringAfter(':').replaceFirstChar { c -> c.uppercase() } }
    val ranked = catalog.filterNot { recommendationKey(it.type, it.id) in excluded }.map { item ->
        val key = recommendationKey(item.type, item.id)
        val features = recommendationFeatures(item, details[key])
        val affinities = features.map { it to (weights[it] ?: 0.0) }.sortedByDescending { it.second }
        val match = affinities.sumOf { it.second } / sqrt(features.size.coerceAtLeast(1).toDouble())
        val rating = item.imdbRating?.replace(',', '.')?.substringBefore('/')?.toDoubleOrNull()?.coerceIn(0.0, 10.0) ?: 5.0
        val confidence = ln(1.0 + (item.voteCount ?: 0).coerceAtLeast(0).toDouble()).coerceAtMost(10.0)
        val direct = when (preferences.reactions[key]?.feedback) {
            RecommendationFeedback.More -> 2.0
            RecommendationFeedback.Less -> -7.0
            else -> 0.0
        }
        val reason = affinities.firstOrNull { it.second > 0.0 }?.let {
            "Matches your interest in " + it.first.substringAfter(':').replaceFirstChar { c -> c.uppercase() }
        } ?: "Discovery pick from your installed catalogs"
        RecommendationPick(item, match + rating * .30 + confidence * .07 + direct, reason)
    }.sortedWith(compareByDescending<RecommendationPick> { it.score }.thenBy { it.item.name })
    val used = mutableSetOf<String>()
    val shelves = buildList {
        fun shelf(key: String, title: String, candidates: List<RecommendationPick>) {
            val items = candidates.filter { recommendationKey(it.item.type, it.item.id) !in used }.take(18)
            if (items.isEmpty()) return
            used += items.map { recommendationKey(it.item.type, it.item.id) }
            add(HomeSmartShelf(key, title, "", "Personalized", items.map { it.item }))
        }
        shelf("personal-top", if (positive.isEmpty()) "Discover something new" else "Top picks for you", ranked)
        topGenres.take(2).forEach { genre ->
            shelf("personal-genre-${genre.lowercase()}", "$genre for you", ranked.filter { pick ->
                pick.item.genres.any { it.equals(genre, ignoreCase = true) } ||
                    details[recommendationKey(pick.item.type, pick.item.id)]?.genres.orEmpty().any { it.equals(genre, ignoreCase = true) }
            })
        }
        shelf("personal-gems", "Hidden gems", ranked.filter { (it.item.voteCount ?: Int.MAX_VALUE) in 10..1500 &&
            (it.item.imdbRating?.substringBefore('/')?.toDoubleOrNull() ?: 0.0) >= 6.5 })
    }
    return RecommendationResult(shelves, ranked.associate { recommendationKey(it.item.type, it.item.id) to it.reason }, topGenres)
}
