package com.nuvio.app.features.discovery

import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.library.LibraryItem
import com.nuvio.app.features.library.LocalLibraryCategory
import com.nuvio.app.features.watched.WatchedItem
import com.nuvio.app.features.watchprogress.WatchProgressEntry

/** Explicit metadata crosswalk only. No name/year similarity and no arbitrary provider-ID stripping. */
internal class DiscoveryIdentityIndex(titles: List<DiscoveryTitle>) {
    private val parents = mutableMapOf<String, String>()
    private val groups: Map<String, Set<String>>
    init {
        val imdb = mutableMapOf<String, MutableSet<String>>()
        val tmdb = mutableMapOf<String, MutableSet<Int>>()
        titles.forEach { title -> title.keys().forEach { key ->
            val implicitImdb = title.id.lowercase().removePrefix("imdb:").takeIf { it.matches(Regex("tt[0-9]+")) }
            listOfNotNull(title.imdbId, implicitImdb).forEach { imdb.getOrPut(key) { mutableSetOf() }.add(it.lowercase()) }
            val implicitTmdb = title.id.lowercase().takeIf { it.startsWith("tmdb:") }?.substringAfter(':')?.toIntOrNull()
            listOfNotNull(title.tmdbId, implicitTmdb).forEach { tmdb.getOrPut(key) { mutableSetOf() }.add(it) }
        } }
        val ambiguous = imdb.filterValues { it.size > 1 }.keys + tmdb.filterValues { it.size > 1 }.keys
        titles.forEach { title ->
            if (discoveryKey(title.type, title.id) in ambiguous) return@forEach
            val safe = title.keys().filterNot { it in ambiguous }
            val first = safe.firstOrNull() ?: return@forEach
            safe.forEach { parents[root(it)] = root(first) }
        }
        groups = parents.keys.toList().groupBy(::root).mapValues { it.value.toSet() }
    }
    private fun root(key: String): String {
        var node = key
        while (true) {
            val next = parents.getOrPut(node) { node }
            if (next == node) break
            node = next
        }
        val resolved = node
        node = key
        while (node != resolved) {
            val next = parents[node] ?: break
            parents[node] = resolved
            node = next
        }
        return resolved
    }
    fun keys(title: DiscoveryTitle): Set<String> {
        // Resolve from the primary identity, not every supplied alias: an ambiguous
        // crosswalk must never rejoin otherwise unrelated titles at query time.
        val primary = discoveryKey(title.type, title.id)
        return groups[root(primary)].orEmpty() + primary
    }
    fun key(title: DiscoveryTitle): String = keys(title).minOrNull() ?: discoveryKey(title.type, title.id)
}

internal data class DiscoveryInputs(
    val candidates: List<MetaPreview>,
    val library: List<LibraryItem> = emptyList(),
    val watched: List<WatchedItem> = emptyList(),
    val progress: List<WatchProgressEntry> = emptyList(),
    val favouritePeople: Set<String> = emptySet(),
    val viewing: List<com.nuvio.app.features.insights.ViewingBucket> = emptyList(),
)

internal fun buildDiscovery(state: DiscoveryStoredState, input: DiscoveryInputs): DiscoveryUiState {
    val observed = input.candidates.map { it.discoveryFacts() }
    val libraryFacts = input.library.map { item -> DiscoveryFacts(
        DiscoveryTitle(item.id, item.type, item.name, item.imdbId, item.tmdbId), genres = item.genres,
        rating = item.imdbRating?.toDoubleOrNull()?.takeIf { it in 0.0..10.0 }) }
    val sessionFacts = input.viewing.map { bucket ->
        val t = bucket.title
        DiscoveryFacts(DiscoveryTitle(t.id, t.type, t.name), genres = t.genres, language = t.language,
            actors = t.actors, directors = t.directors, country = t.country, year = t.year)
    }
    val allFacts = observed + libraryFacts + sessionFacts + state.facts
    val identities = DiscoveryIdentityIndex(allFacts.map { it.title } + state.feedback.map { it.title } + state.permanentExclusions.map { it.title })
    val facts = linkedMapOf<String, DiscoveryFacts>()
    allFacts.forEach { f ->
        val key = identities.key(f.title)
        facts[key] = mergeDiscoveryFacts(facts[key], f)
    }
    fun ref(type: String, id: String) = DiscoveryTitle(id, type, "")
    fun key(type: String, id: String) = identities.key(ref(type, id))
    val preferences = state.preferences
    val permanentlyHidden = state.permanentExclusions.flatMapTo(mutableSetOf()) { ex ->
        ex.identityKeys + identities.keys(ex.title)
    }
    val uninterested = state.feedback.filter { it.feedback == RecommendationFeedback.NOT_INTERESTED || it.feedback == RecommendationFeedback.NEVER_RECOMMEND }
        .mapTo(mutableSetOf()) { identities.key(it.title) }
    val watched = input.watched.filter { it.season == null && it.episode == null }.mapTo(mutableSetOf()) { key(it.type, it.id) }
    input.library.filter { LocalLibraryCategory.COMPLETED.key in it.listKeys }.forEach { watched += key(it.type, it.id) }
    input.progress.filter { it.isEffectivelyCompleted && !it.isEpisode }.forEach { watched += key(it.parentMetaType, it.parentMetaId) }

    val genreWeights = mutableMapOf<String, Double>()
    val languageWeights = mutableMapOf<String, Double>()
    val peopleWeights = mutableMapOf<String, Double>()
    var learnedTitles = 0
    fun seed(titleKey: String, weight: Double) {
        val f = facts[titleKey] ?: return
        if (weight > 0 && (f.genres.isNotEmpty() || f.language != null || f.actors.isNotEmpty())) learnedTitles++
        f.genres.forEach { genreWeights.add(discoveryNormal(it), weight) }
        f.language?.let { languageWeights.add(discoveryNormal(it), weight) }
        (f.actors + f.directors).forEach { peopleWeights.add(discoveryNormal(it), weight) }
    }
    val seedWeights = mutableMapOf<String, Double>()
    input.library.forEach { item ->
        val weight = when {
            LocalLibraryCategory.FAVOURITES.key in item.listKeys -> 3.0
            LocalLibraryCategory.COMPLETED.key in item.listKeys -> 2.0
            else -> .5
        }
        val k = key(item.type, item.id)
        seedWeights[k] = maxOf(seedWeights[k] ?: 0.0, weight)
    }
    watched.forEach { seedWeights[it] = maxOf(seedWeights[it] ?: 0.0, 2.0) }
    val now = kotlin.time.Clock.System.now().toEpochMilliseconds()
    val sessionSeeds = input.viewing.groupBy { key(it.title.type, it.title.id) }.mapValues { (_, buckets) ->
        // A bounded per-title contribution prevents one long-running series dominating taste.
        buckets.sumOf { bucket ->
            val ageDays = ((now - bucket.lastEpochMs).coerceAtLeast(0L) / 86_400_000.0)
            bucket.activeMs / 3_600_000.0 / (1.0 + ageDays / 30.0)
        }.coerceIn(0.0, 4.0)
    }
    sessionSeeds.forEach { (k, weight) -> seedWeights[k] = (seedWeights[k] ?: 0.0) + weight }
    // Completion/progress is an affinity signal, NEVER counted as actual watched time.
    input.progress.groupBy { key(it.parentMetaType, it.parentMetaId) }.forEach { (k, entries) ->
        val observedFraction = entries.maxOfOrNull { it.progressFraction.toDouble() } ?: 0.0
        seedWeights[k] = maxOf(seedWeights[k] ?: 0.0, observedFraction)
    }
    state.personalReviews.forEach { review ->
        val k = identities.key(review.title)
        seedWeights[k] = (seedWeights[k] ?: 0.0) + ((review.rating - 5.5) / 4.5 * 3.0).coerceIn(-3.0, 3.0)
    }
    seedWeights.forEach { (k, weight) -> seed(k, weight) }
    state.feedback.forEach { feedback -> when (feedback.feedback) {
        RecommendationFeedback.MORE_LIKE_THIS -> seed(identities.key(feedback.title), 4.0)
        RecommendationFeedback.LESS_LIKE_THIS -> seed(identities.key(feedback.title), -4.0)
        else -> Unit
    } }
    val preferredGenres = preferences.genres.mapTo(mutableSetOf(), ::discoveryNormal)
    val preferredLanguages = preferences.languages.mapTo(mutableSetOf(), ::discoveryNormal)
    val preferredPeople = (preferences.actors + preferences.directors + input.favouritePeople).mapTo(mutableSetOf(), ::discoveryNormal)
    val personalised = learnedTitles > 0 || preferredGenres.isNotEmpty() || preferredLanguages.isNotEmpty() || preferredPeople.isNotEmpty()
    val variants = input.candidates.groupBy { key(it.type, it.id) }
    val knownVotes = variants.keys.mapNotNull { facts[it]?.voteCount?.takeIf { n -> n > 0 } }.sorted()
    val medianVotes = knownVotes.getOrNull(knownVotes.size / 2)
    val recommendations = variants.mapNotNull { (titleKey, sources) ->
        val item = sources.first()
        val f = facts[titleKey] ?: item.discoveryFacts()
        val aliases = identities.keys(f.title)
        if (titleKey in uninterested || aliases.any(permanentlyHidden::contains)) return@mapNotNull null
        if (!preferences.includeRewatches && titleKey in watched) return@mapNotNull null
        val genres = f.genres.mapTo(mutableSetOf(), ::discoveryNormal)
        val language = f.language?.let(::discoveryNormal)
        if (preferredGenres.isNotEmpty() && genres.intersect(preferredGenres).isEmpty()) return@mapNotNull null
        if (preferredLanguages.isNotEmpty() && language !in preferredLanguages) return@mapNotNull null
        if (preferences.mood != DiscoveryMood.ANY && genres.intersect(preferences.mood.genres).isEmpty()) return@mapNotNull null
        preferences.availableMinutes?.let { max ->
            val runtime = f.runtimeMinutes ?: return@mapNotNull null
            if (runtime > max) return@mapNotNull null
        }
        val reasons = mutableListOf<String>()
        var score = 0.0
        when (state.feedback.lastOrNull { identities.key(it.title) == titleKey }?.feedback) {
            RecommendationFeedback.MORE_LIKE_THIS -> { score += 4.0; reasons += "You asked for more like this" }
            RecommendationFeedback.LESS_LIKE_THIS -> score -= 4.0
            else -> Unit
        }
        val matchingGenres = genres.intersect(preferredGenres)
        if (matchingGenres.isNotEmpty()) {
            score += matchingGenres.size * 3.0
            reasons += "Matches your preferred genres: ${matchingGenres.joinToString()}"
        }
        val learnedGenreScore = genres.sumOf { genreWeights[it] ?: 0.0 }
        if (learnedGenreScore != 0.0) score += learnedGenreScore / maxOf(1, learnedTitles)
        if (learnedGenreScore > 0) reasons += "Shares genres with your recorded viewing, saved titles or feedback"
        if (language != null) {
            score += (languageWeights[language] ?: 0.0) / maxOf(1, learnedTitles)
            if (language in preferredLanguages) { score += 2.0; reasons += "In your preferred language: ${f.language}" }
            else if ((languageWeights[language] ?: 0.0) > 0) reasons += "A language found in your viewing history or Library: ${f.language}"
        }
        val people = (f.actors + f.directors).mapTo(mutableSetOf(), ::discoveryNormal)
        val matchingPeople = people.intersect(preferredPeople)
        if (matchingPeople.isNotEmpty()) { score += 4.0 * matchingPeople.size; reasons += "Features your favourites: ${matchingPeople.joinToString()}" }
        score += people.sumOf { peopleWeights[it] ?: 0.0 } / maxOf(1, learnedTitles)
        if (preferences.mood != DiscoveryMood.ANY) reasons += "Matches ${preferences.mood.label.lowercase()} genre filters"
        preferences.availableMinutes?.let { reasons += "Fits your $it-minute window (${f.runtimeMinutes} minutes reported)" }
        f.rating?.let { score += it / 10.0; reasons += "Reported rating: $it/10" }
        val gem = (f.rating ?: 0.0) >= 7.0 && f.voteCount != null && f.voteCount >= 20 &&
            medianVotes != null && f.voteCount < medianVotes
        if (gem) reasons += "Fewer votes than the median of loaded catalogues (${f.voteCount} votes)"
        if (reasons.isEmpty()) reasons += "Available in your loaded catalogues; insufficient preference metadata"
        DiscoveryRecommendation(item, score, reasons, sources.distinctBy { "${it.type}:${it.id}" }, gem)
    }.sortedWith(compareByDescending<DiscoveryRecommendation> { it.score }.thenBy { discoveryKey(it.item.type, it.item.id) })
    // Deterministic diversity: avoid exhausting one genre before surfacing other relevant titles.
    val pending = recommendations.toMutableList()
    val diverse = mutableListOf<DiscoveryRecommendation>()
    val seen = mutableMapOf<String, Int>()
    while (pending.isNotEmpty() && diverse.size < 100) {
        val next = pending.maxBy { rec -> rec.score - rec.item.genres.sumOf { (seen[discoveryNormal(it)] ?: 0) * .15 } }
        pending.remove(next)
        diverse += next
        next.item.genres.forEach { g -> seen[discoveryNormal(g)] = (seen[discoveryNormal(g)] ?: 0) + 1 }
    }
    return DiscoveryUiState(diverse, diverse.filter { it.isHiddenGem }, personalised, variants.size,
        if (personalised) "Based on recorded active playback, available Library, progress, preferences and feedback. Only loaded catalogues are considered."
        else "Not yet personalised: add preferences or watch/save titles. Using available catalogue metadata, not invented taste scores.")
}

private fun MutableMap<String, Double>.add(key: String, weight: Double) { this[key] = (this[key] ?: 0.0) + weight }

internal fun mergeDiscoveryFacts(old: DiscoveryFacts?, fresh: DiscoveryFacts): DiscoveryFacts = if (old == null) fresh else fresh.copy(
    title = fresh.title.copy(imdbId = fresh.title.imdbId ?: old.title.imdbId, tmdbId = fresh.title.tmdbId ?: old.title.tmdbId),
    genres = fresh.genres.ifEmpty { old.genres }, language = fresh.language ?: old.language,
    runtimeMinutes = fresh.runtimeMinutes ?: old.runtimeMinutes, actors = fresh.actors.ifEmpty { old.actors },
    directors = fresh.directors.ifEmpty { old.directors }, country = fresh.country ?: old.country,
    rating = fresh.rating ?: old.rating, voteCount = fresh.voteCount ?: old.voteCount,
    popularity = fresh.popularity ?: old.popularity, year = fresh.year ?: old.year,
    platforms = fresh.platforms.ifEmpty { old.platforms },
)
