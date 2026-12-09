package com.nuvio.app.features.discovery

import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.library.LibraryContentIdentity
import com.nuvio.app.features.library.libraryMembershipIdentityKey
import kotlinx.serialization.Serializable

@Serializable
enum class RecommendationFeedback { MORE_LIKE_THIS, LESS_LIKE_THIS, NOT_INTERESTED, NEVER_RECOMMEND }

@Serializable
enum class DiscoveryMood(val label: String, val genres: Set<String>) {
    ANY("Any mood", emptySet()),
    LIGHT("Light-hearted", setOf("comedy", "family", "animation")),
    THRILLING("Thrilling", setOf("thriller", "action", "crime", "horror")),
    THOUGHTFUL("Thoughtful", setOf("drama", "documentary", "mystery", "science fiction", "sci-fi")),
    ADVENTUROUS("Adventurous", setOf("adventure", "fantasy", "science fiction", "sci-fi")),
}

@Serializable
data class DiscoveryPreferences(
    val genres: Set<String> = emptySet(),
    val languages: Set<String> = emptySet(),
    val actors: Set<String> = emptySet(),
    val directors: Set<String> = emptySet(),
    val mood: DiscoveryMood = DiscoveryMood.ANY,
    val availableMinutes: Int? = null,
    val includeRewatches: Boolean = false,
    // Preserve the existing Home layout until the user explicitly adds this section.
    val showOnHome: Boolean = false,
)

@Serializable
data class DiscoveryTitle(
    val id: String,
    val type: String,
    val name: String,
    val imdbId: String? = null,
    val tmdbId: Int? = null,
) {
    fun keys(): Set<String> = buildSet {
        add(discoveryKey(type, id))
        imdbId?.takeIf { it.matches(Regex("(?i)tt[0-9]+")) }?.let { add(discoveryKey(type, it)) }
        tmdbId?.takeIf { it > 0 }?.let { add(discoveryKey(type, "tmdb:$it")) }
    }
}

@Serializable
data class DiscoveryFacts(
    val title: DiscoveryTitle,
    val genres: List<String> = emptyList(),
    val language: String? = null,
    val runtimeMinutes: Int? = null,
    val actors: List<String> = emptyList(),
    val directors: List<String> = emptyList(),
    val country: String? = null,
    val rating: Double? = null,
    val voteCount: Int? = null,
    val popularity: Double? = null,
    val year: Int? = null,
    val platforms: List<String> = emptyList(),
)

@Serializable
data class DiscoveryFeedbackEntry(val title: DiscoveryTitle, val feedback: RecommendationFeedback)

@Serializable
data class DiscoveryExclusion(val title: DiscoveryTitle, val identityKeys: Set<String> = title.keys())

@Serializable
data class DiscoveryStoredState(
    val preferences: DiscoveryPreferences = DiscoveryPreferences(),
    val feedback: List<DiscoveryFeedbackEntry> = emptyList(),
    // Permanent exclusions are separate: other feedback must NEVER implicitly clear them.
    val permanentExclusions: List<DiscoveryExclusion> = emptyList(),
    val facts: List<DiscoveryFacts> = emptyList(),
    val watchNext: List<com.nuvio.app.features.queue.WatchNextEntry> = emptyList(),
    val queueAutoAdvance: Boolean = false,
    val personalReviews: List<PersonalReview> = emptyList(),
)

data class DiscoveryRecommendation(
    val item: MetaPreview,
    /** Explainable relevance points, not a probability, health score or invented percentage. */
    val score: Double,
    val reasons: List<String>,
    val sourceVariants: List<MetaPreview>,
    val isHiddenGem: Boolean,
)

data class DiscoveryUiState(
    val recommendations: List<DiscoveryRecommendation> = emptyList(),
    val hiddenGems: List<DiscoveryRecommendation> = emptyList(),
    val isPersonalised: Boolean = false,
    val availableCandidateCount: Int = 0,
    val message: String = "Load Home catalogues to discover titles. Cached metadata is used offline.",
)

internal fun discoveryKey(type: String, id: String): String =
    libraryMembershipIdentityKey(LibraryContentIdentity(id, type))

internal fun discoveryNormal(value: String): String = value.trim().lowercase()

internal fun discoveryRuntimeMinutes(value: String?): Int? {
    val text = value?.trim()?.lowercase() ?: return null
    text.toIntOrNull()?.takeIf { it > 0 }?.let { return it }
    Regex("^(\\d+)\\s*(?:min|mins|minutes|m)$").matchEntire(text)?.groupValues?.get(1)?.toIntOrNull()?.let { return it.takeIf { n -> n > 0 } }
    val hours = Regex("^(\\d+)\\s*(?:h|hr|hours?)\\s*(?:(\\d+)\\s*(?:m|min|minutes?)?)?$").matchEntire(text) ?: return null
    val h = hours.groupValues[1].toLongOrNull()?.takeIf { it in 0..Int.MAX_VALUE.toLong() } ?: return null
    val minutePart = hours.groupValues[2]
    val m = if (minutePart.isEmpty()) 0L else minutePart.toLongOrNull()?.takeIf { it in 0..59 } ?: return null
    return (h * 60L + m).takeIf { it in 1..Int.MAX_VALUE.toLong() }?.toInt()
}

internal fun MetaPreview.discoveryFacts(): DiscoveryFacts = DiscoveryFacts(
    title = DiscoveryTitle(id, type, name), genres = genres, language = language,
    runtimeMinutes = discoveryRuntimeMinutes(runtime), rating = imdbRating?.replace(',', '.')?.toDoubleOrNull()?.takeIf { it in 0.0..10.0 },
    voteCount = voteCount?.takeIf { it >= 0 }, popularity = popularity?.takeIf { it.isFinite() && it >= 0 },
    year = releaseInfo?.let { Regex("\\b(19|20)\\d{2}\\b").find(it)?.value?.toIntOrNull() },
)

@Serializable
data class PersonalReview(val title: DiscoveryTitle, val rating: Int, val review: String, val updatedEpochMs: Long)
