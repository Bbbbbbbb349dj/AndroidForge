package com.nuvio.app.features.discovery

import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.library.LibraryItem
import com.nuvio.app.features.library.LocalLibraryCategory
import com.nuvio.app.features.watched.WatchedItem
import kotlinx.serialization.encodeToString
import kotlin.test.*

class DiscoveryEngineTest {
    private fun item(id: String, genres: List<String> = emptyList(), runtime: String? = null, language: String? = null,
                     rating: String? = null, votes: Int? = null, type: String = "movie") =
        MetaPreview(id, type, "Identical names are not identities", genres = genres, runtime = runtime, language = language, imdbRating = rating, voteCount = votes)
    private fun build(items: List<MetaPreview>, state: DiscoveryStoredState = DiscoveryStoredState()) = buildDiscovery(state, DiscoveryInputs(items))

    @Test fun coldStartIsLabelledAndDeterministic() {
        val input = listOf(item("tt2", rating = "8"), item("tt1", rating = "8"))
        val first = build(input)
        assertFalse(first.isPersonalised)
        assertTrue(first.message.contains("Not yet personalised"))
        assertEquals(first, build(input.reversed()))
        assertEquals(setOf("tt1", "tt2"), first.recommendations.map { it.item.id }.toSet())
    }
    @Test fun allHardFiltersAreAppliedTogetherAndMissingFactsAreNotGuessed() {
        val state = DiscoveryStoredState(preferences = DiscoveryPreferences(genres = setOf("Comedy"), languages = setOf("hi"), availableMinutes = 100, mood = DiscoveryMood.LIGHT))
        val results = build(listOf(item("yes", listOf("Comedy"), "90 min", "hi"), item("long", listOf("Comedy"), "110", "hi"),
            item("unknown", listOf("Comedy"), null, "hi"), item("language", listOf("Comedy"), "90", "en"), item("genre", listOf("Drama"), "90", "hi")), state)
        assertEquals(listOf("yes"), results.recommendations.map { it.item.id })
        assertTrue(results.recommendations.single().reasons.any { it.contains("90 minutes") })
    }
    @Test fun explicitCrosswalkDeduplicatesAndPreservesVariantsWithoutNameMatching() {
        val facts = DiscoveryFacts(DiscoveryTitle("tt123", "movie", "x", imdbId = "tt123", tmdbId = 42))
        val result = build(listOf(item("tt123"), item("tmdb:42"), item("extension:42")), DiscoveryStoredState(facts = listOf(facts)))
        assertEquals(2, result.recommendations.size)
        assertEquals(2, result.recommendations.single { it.item.id == "tt123" }.sourceVariants.size)
    }
    @Test fun ambiguousProviderIdDoesNotMergeDifferentImdbTitles() {
        val index = DiscoveryIdentityIndex(listOf(DiscoveryTitle("provider:1", "movie", "x", "tt11", 1), DiscoveryTitle("provider:1", "movie", "x", "tt22", 2)))
        assertNotEquals(index.key(DiscoveryTitle("tt11", "movie", "")), index.key(DiscoveryTitle("tt22", "movie", "")))
        assertEquals(setOf(discoveryKey("movie", "provider:1")), index.keys(DiscoveryTitle("provider:1", "movie", "")))
    }
    @Test fun conflictingTmdbAliasDoesNotReconnectAtLookupTime() {
        val index = DiscoveryIdentityIndex(listOf(DiscoveryTitle("tt11", "movie", "x", "tt11", 1), DiscoveryTitle("tt22", "movie", "x", "tt22", 1)))
        assertNotEquals(index.key(DiscoveryTitle("tt11", "movie", "")), index.key(DiscoveryTitle("tt22", "movie", "")))
        assertEquals(setOf(discoveryKey("movie", "tmdb:1")), index.keys(DiscoveryTitle("tmdb:1", "movie", "")))
    }
    @Test fun movieAndSeriesIdsNeverMerge() {
        assertEquals(2, build(listOf(item("tt1"), item("tt1", type = "series"))).recommendations.size)
    }
    @Test fun permanentExclusionIsStrongerThanRewatchPreferencesAndPositiveFeedback() {
        val title = DiscoveryTitle("tt123", "movie", "x", "tt123", 42)
        val state = DiscoveryStoredState(preferences = DiscoveryPreferences(includeRewatches = true), facts = listOf(DiscoveryFacts(title)),
            feedback = listOf(DiscoveryFeedbackEntry(title, RecommendationFeedback.MORE_LIKE_THIS)), permanentExclusions = listOf(DiscoveryExclusion(title)))
        val restored = decodeDiscoveryState(DiscoveryJson.encodeToString(state))
        assertEquals(state, restored)
        assertTrue(build(listOf(item("tmdb:42"), item("tt123")), restored).recommendations.isEmpty())
    }
    @Test fun exclusionsSurviveMetadataCacheEviction() {
        val title = DiscoveryTitle("tt123", "movie", "x", "tt123", 42)
        val state = DiscoveryStoredState(permanentExclusions = listOf(DiscoveryExclusion(title)))
        assertTrue(build(listOf(item("tmdb:42")), state).recommendations.isEmpty())
    }
    @Test fun watchedExcludedByDefaultAndExplicitRewatchOptInWorks() {
        val input = DiscoveryInputs(listOf(item("tt1")), watched = listOf(WatchedItem("tt1", "movie", "x", markedAtEpochMs = 0)))
        assertTrue(buildDiscovery(DiscoveryStoredState(), input).recommendations.isEmpty())
        assertEquals(1, buildDiscovery(DiscoveryStoredState(preferences = DiscoveryPreferences(includeRewatches = true)), input).recommendations.size)
    }
    @Test fun episodeCompletionAloneDoesNotMarkWholeSeriesWatched() {
        val input = DiscoveryInputs(listOf(item("tt1", type = "series")), watched = listOf(WatchedItem("tt1", "series", "x", season = 1, episode = 1, markedAtEpochMs = 0)))
        assertEquals(1, buildDiscovery(DiscoveryStoredState(), input).recommendations.size)
    }
    @Test fun completedLibraryStatusExcludesAndFavouritesTeachGenres() {
        val saved = LibraryItem("saved", "movie", "x", genres = listOf("Comedy"), listKeys = setOf(LocalLibraryCategory.FAVOURITES.key), savedAtEpochMs = 0)
        val complete = saved.copy(id = "done", listKeys = setOf(LocalLibraryCategory.COMPLETED.key))
        val result = buildDiscovery(DiscoveryStoredState(), DiscoveryInputs(listOf(item("comedy", listOf("Comedy")), item("drama", listOf("Drama")), item("done")), library = listOf(saved, complete)))
        assertTrue(result.isPersonalised)
        assertEquals("comedy", result.recommendations.first().item.id)
        assertFalse(result.recommendations.any { it.item.id == "done" })
    }
    @Test fun negativeFeedbackChangesRankingAndNotInterestedHidesTitle() {
        val a = item("a"); val b = item("b")
        val feedback = DiscoveryFeedbackEntry(DiscoveryTitle("a", "movie", "a"), RecommendationFeedback.LESS_LIKE_THIS)
        assertEquals("b", build(listOf(a,b), DiscoveryStoredState(feedback = listOf(feedback))).recommendations.first().item.id)
        assertEquals(listOf("b"), build(listOf(a,b), DiscoveryStoredState(feedback = listOf(feedback.copy(feedback = RecommendationFeedback.NOT_INTERESTED)))).recommendations.map { it.item.id })
    }
    @Test fun gemsRequireRealRatingsVotesAndRelativeLowPopularity() {
        val result = build(listOf(item("gem", rating = "8", votes = 25), item("popular", rating = "9", votes = 10000),
            item("middle", rating = "8", votes = 500), item("unknown", rating = "9"), item("tiny", rating = "9", votes = 1), item("low", rating = "4", votes = 30)))
        assertEquals(listOf("gem"), result.hiddenGems.map { it.item.id })
        assertTrue(result.hiddenGems.single().reasons.any { it.contains("median") })
    }
    @Test fun singleTitleCannotClaimRelativeObscurity() {
        assertTrue(build(listOf(item("a", rating = "9", votes = 100))).hiddenGems.isEmpty())
    }
    @Test fun cachedMetadataEnablesTimeAndPeopleFiltersWithoutNetwork() {
        val state = DiscoveryStoredState(preferences = DiscoveryPreferences(availableMinutes = 120, actors = setOf("Actor")), facts = listOf(
            DiscoveryFacts(DiscoveryTitle("a", "movie", "x"), runtimeMinutes = 90, actors = listOf("Actor"))))
        assertEquals("a", build(listOf(item("a")), state).recommendations.single().item.id)
        assertTrue(build(listOf(item("a")), state).recommendations.single().reasons.any { it.contains("actor") })
    }
    @Test fun metadataMergeDoesNotEraseKnownFactsWithSparsePreview() {
        val rich = DiscoveryFacts(DiscoveryTitle("tt1", "movie", "x", "tt1", 2), genres = listOf("Comedy"), language = "hi", runtimeMinutes = 90, actors = listOf("Actor"), voteCount = 500)
        val merged = mergeDiscoveryFacts(rich, item("tt1").discoveryFacts())
        assertEquals(rich, merged.copy(title = rich.title))
    }
    @Test fun runtimeParserRejectsUnknownZeroNegativeAndOverflow() {
        assertEquals(90, discoveryRuntimeMinutes("1h 30m"))
        assertEquals(120, discoveryRuntimeMinutes("2 hours"))
        assertEquals(45, discoveryRuntimeMinutes("45 min"))
        listOf(null, "unknown", "0", "-2", "9223372036854775807 hours", "999999999999999999999 min", "1h 99m").forEach { assertNull(discoveryRuntimeMinutes(it), it) }
    }
    @Test fun sharedVisibilityFiltersExistingHomeAndRelatedRailsWithoutMutatingRawSources() {
        val blocked = item("tt123")
        val alias = item("tmdb:42")
        val keep = item("tt456")
        val state = DiscoveryStoredState(permanentExclusions = listOf(DiscoveryExclusion(DiscoveryTitle("tt123", "movie", "x", "tt123", 42))))
        val visibility = buildDiscoveryVisibility(state, emptyList(), true)
        assertEquals(listOf(keep), visibility.filter(listOf(blocked, alias, keep)))
        val home = com.nuvio.app.features.home.HomeUiState(heroItems = listOf(blocked, keep))
        assertEquals(listOf(keep), visibility.filter(home).heroItems)
        assertEquals(2, home.heroItems.size)
        assertFalse(buildDiscoveryVisibility(state, emptyList(), false).allows(keep))
    }
    @Test fun sharedVisibilityLearnsOnlyExplicitLibraryCrosswalksAndNeverUsesNames() {
        val title = DiscoveryTitle("tt123", "movie", "Identical names are not identities")
        val state = DiscoveryStoredState(permanentExclusions = listOf(DiscoveryExclusion(title)))
        val library = listOf(LibraryItem("tmdb:42", "movie", title.name, imdbId = "tt123", tmdbId = 42, savedAtEpochMs = 0))
        val visibility = buildDiscoveryVisibility(state, library, true)
        assertFalse(visibility.allows(item("tmdb:42")))
        assertTrue(visibility.allows(item("provider:42")))
        assertTrue(visibility.allows(item("tt123", type = "series")))
    }

    @Test fun discoveryCatalogueRoutesApplyExclusionsButExplicitSearchAndLibraryRemainAccessible() {
        val addon = com.nuvio.app.features.catalog.CatalogTarget.Addon("https://example.invalid/manifest.json", "movie", "top")
        val library = com.nuvio.app.features.catalog.CatalogTarget.Library("movie", "all")
        val catalogue = com.nuvio.app.features.catalog.CatalogTarget.CloudStream("provider", "popular", contentType = "movie")
        assertTrue(catalogUsesDiscoveryExclusions(addon))
        assertTrue(catalogUsesDiscoveryExclusions(catalogue))
        assertFalse(catalogUsesDiscoveryExclusions(catalogue.copy(searchQuery = "explicit search")))
        assertFalse(catalogUsesDiscoveryExclusions(library))
    }

    @Test fun unreadableStateFailsClosedInsteadOfErasingExclusions() {
        assertFails { decodeDiscoveryState("{broken") }
        assertEquals(DiscoveryStoredState(), decodeDiscoveryState(null))
    }
}
