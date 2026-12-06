package com.nuvio.app.features.downloads

import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaVideo
import kotlin.test.*

class BatchTargetsV125Test {
    @Test fun moviesNeverInheritProviderEpisodeNumbers() {
        for (id in listOf("tt0111161", "tmdb:123", "provider:movie-456")) {
            val meta = MetaDetails(id = id, type = "movie", name = "Movie $id")
            val target = meta.batchTargetFor(MetaVideo(id = id, title = "Movie", season = 1, episode = 1), 7)
            assertTrue(target.isSingleTitle)
            assertNull(target.season)
            assertNull(target.episode)
            assertEquals(id, target.streamVideoId)
            assertEquals(id, meta.batchTargetFor(MetaVideo(id = "", title = "Movie"), 1).streamVideoId)
            assertEquals(id, meta.batchTargetFor(MetaVideo(id = "$id:1:1", title = "Movie", season = 1, episode = 1), 1).streamVideoId)
        }
    }

    @Test fun explicitMovieStreamIdsRemainIntact() {
        val meta = MetaDetails(id = "tt123", type = "MOVIE", name = "Movie")
        assertEquals("provider:movie:cut", meta.batchTargetFor(MetaVideo(id = "provider:movie:cut", title = "Cut", episode = 1), 1).streamVideoId)
    }

    @Test fun singleAndMultipleEpisodeSeriesKeepEpisodeIdentity() {
        val meta = MetaDetails(id = "tt456", type = "series", name = "Series")
        for (season in 1..3) for (episode in 1..10) {
            val target = meta.batchTargetFor(MetaVideo(id = "", title = "Episode", season = season, episode = episode), 9)
            assertFalse(target.isSingleTitle)
            assertEquals(season, target.season)
            assertEquals(episode, target.episode)
            assertEquals("tt456:$season:$episode", target.streamVideoId)
        }
        val explicit = meta.batchTargetFor(MetaVideo(id = "provider:episode", title = "Pilot", episode = 1), 2)
        assertEquals(2, explicit.season)
        assertEquals("provider:episode", explicit.streamVideoId)
    }

    @Test fun unlimitedPolicyIsNotClampedToSixteen() {
        DownloadConcurrencyLimit.entries.forEach { assertEquals(Int.MAX_VALUE, it.clamp(Int.MAX_VALUE)) }
    }
}
