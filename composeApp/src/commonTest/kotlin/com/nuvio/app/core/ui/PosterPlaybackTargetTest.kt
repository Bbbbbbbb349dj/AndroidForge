package com.nuvio.app.core.ui

import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.watchprogress.WatchProgressEntry
import kotlin.test.*

class PosterPlaybackTargetTest {
    private val movie = MetaPreview("tt1", "movie", "Film")
    private val series = MetaPreview("tt2", "series", "Series")
    private fun progress(parent: String = "tt1", type: String = "movie", complete: Boolean = false) = WatchProgressEntry(
        contentType = type, parentMetaId = parent, parentMetaType = type, videoId = parent, title = "x",
        lastPositionMs = 30000, durationMs = 120000, lastUpdatedEpochMs = 1000, isCompleted = complete)
    @Test fun movieResumesOnlySameTypedIdentityAndKeepsDefaultVideoId() {
        val result = posterPlaybackTarget(movie, MetaDetails("tt1", "movie", "Film", defaultVideoId = "exactVideo"),
            listOf(progress(), progress(type = "series").copy(lastPositionMs = 100000, lastUpdatedEpochMs = 2000)), emptyList(), emptySet(), "2026-11-25")
        assertEquals("Resume", result?.label)
        assertEquals(30000L, result?.resumePositionMs)
        assertEquals("exactVideo", result?.videoId)
    }
    @Test fun completedMovieStartsAgainNotAtEnd() {
        val result = posterPlaybackTarget(movie, null, listOf(progress(complete = true)), emptyList(), emptySet(), "2026-11-25")
        assertEquals("Play", result?.label)
        assertNull(result?.resumePositionMs)
    }
    @Test fun seriesWithoutMetadataCannotInventEpisodeId() {
        assertNull(posterPlaybackTarget(series, null, emptyList(), emptyList(), emptySet(), "2026-11-25"))
    }
    @Test fun seriesUsesExistingReleasedEpisodePolicy() {
        val meta = MetaDetails("tt2", "series", "Series", videos = listOf(
            MetaVideo("tt2:1:1", "Pilot", season = 1, episode = 1, released = "2020-01-01"),
            MetaVideo("tt2:1:2", "Future", season = 1, episode = 2, released = "2099-01-01")))
        val result = posterPlaybackTarget(series, meta, emptyList(), emptyList(), emptySet(), "2026-11-25")
        assertEquals(1, result?.episode)
        assertEquals("tt2:1:1", result?.videoId)
    }
    @Test fun futureEpisodeIsNeverAnAutomaticPlayTarget() {
        val meta = MetaDetails("tt2", "series", "Series", videos = listOf(MetaVideo("future", "Future", season = 1, episode = 1, released = "2099-01-01")))
        assertNull(posterPlaybackTarget(series, meta, emptyList(), emptyList(), emptySet(), "2026-11-25"))
    }
    @Test fun shareNeverIncludesPrivateProviderOrStreamIds() {
        val private = movie.copy(id = "provider:https://secret.invalid/token-value", name = "Public title")
        assertEquals("Public title", titleShareText(private))
        assertEquals("Public title\nhttps://www.imdb.com/title/tt1/", titleShareText(private, "tt1"))
        assertFalse(titleShareText(private, "https://private.invalid").contains("https://"))
    }
}
