package com.nuvio.app.features.home

import com.nuvio.app.features.catalog.CatalogTarget
import com.nuvio.app.features.library.LibraryItem
import com.nuvio.app.features.watched.WatchedItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json

class PersonalRecommendationsTest {
    private val now = 1_800_000_000_000L
    private fun movie(id: String, genre: String, type: String = "movie") =
        MetaPreview(id, type, id, genres = listOf(genre), imdbRating = "8.0", voteCount = 400)
    private fun catalog(vararg items: MetaPreview) = listOf(HomeCatalogSection(
        key = "test", title = "test", subtitle = "", addonName = "test",
        target = CatalogTarget.Addon("https://example.invalid/manifest.json", "movie", "test"),
        items = items.toList()))
    @Test fun filtersWatchedAndUnwantedAcrossAliasesAndShelves() {
        val hidden = movie("tt1", "Crime")
        val watched = movie("tt2", "Crime")
        val a = movie("tt3", "Crime")
        val prefs = RecommendationPreferences().update(hidden, null, RecommendationFeedback.Hidden)
        val result = rankPersonalRecommendations(catalog(hidden, watched, a, a.copy(type = "film")),
            emptyList(), emptyList(), listOf(WatchedItem("tt2", "film", "Watched", markedAtEpochMs = now)),
            prefs, emptyMap(), now)
        assertEquals(listOf("tt3"), result.shelves.flatMap { it.items }.map { it.id })
    }
    @Test fun learnsFromFeedbackAndRecency() {
        val seed = movie("tt1", "Crime")
        val crime = movie("tt2", "Crime")
        val romance = movie("tt3", "Romance")
        val prefs = RecommendationPreferences().update(seed, null, RecommendationFeedback.More)
        val result = rankPersonalRecommendations(catalog(crime, romance), emptyList(), emptyList(),
            emptyList(), prefs, emptyMap(), now)
        assertEquals("tt2", result.shelves.first().items.first().id)
        assertTrue(result.reasons[recommendationKey("movie", "tt2")].orEmpty().contains("Crime"))
    }
    @Test fun exclusionSurvivesSerializationAndCanBeUndone() {
        val item = movie("tt1", "Crime")
        val prefs = RecommendationPreferences().update(item, null, RecommendationFeedback.Hidden)
        val restored = Json.decodeFromString(RecommendationPreferences.serializer(),
            Json.encodeToString(RecommendationPreferences.serializer(), prefs))
        assertEquals(prefs, restored)
        assertTrue(rankPersonalRecommendations(catalog(item), emptyList(), emptyList(), emptyList(),
            restored, emptyMap(), now).shelves.isEmpty())
        assertFalse(rankPersonalRecommendations(catalog(item), emptyList(), emptyList(), emptyList(),
            restored.copy(reactions = emptyMap()), emptyMap(), now).shelves.isEmpty())
    }
}
