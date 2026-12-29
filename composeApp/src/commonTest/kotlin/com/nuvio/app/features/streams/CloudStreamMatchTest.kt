package com.nuvio.app.features.streams

import com.nuvio.app.features.cloudstream.CloudStreamEpisode
import com.nuvio.app.features.cloudstream.CloudStreamSearchItem
import com.nuvio.app.features.cloudstream.CloudStreamLoadItem
import com.nuvio.app.features.cloudstream.CloudStreamTvType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CloudStreamMatchTest {
    @Test fun numberedSeriesUsesMetadataReleaseYearNotTitleNumber() {
        val request = CloudStreamSearchRequest("Blade Runner 2099", type = "series",
            year = 2026, season = 1, episode = 1)
        val correct = CloudStreamSearchItem("route-numbered", "native-2099", "Blade Runner 2099",
            CloudStreamTvType.TvSeries)
        val wrong = correct.copy(data = "native-2049", name = "Blade Runner 2049", year = 2026)
        val exact = correct.copy(data = "native-year", year = 2026)
        assertEquals(setOf("native-2099", "native-year"),
            listOf(wrong, correct, exact).bestCloudStreamMatches(request).map { it.data }.toSet())
        val loaded = CloudStreamLoadItem("route-numbered", "series-data", "Blade Runner 2099",
            CloudStreamTvType.TvSeries, episodes = listOf(CloudStreamEpisode("episode-data", "Episode 1", 1, 1)))
        assertTrue(loaded.matchesCloudStreamRequest(request, correct))
        assertEquals("episode-data", loaded.linkDataForCloudStreamRequest(request))
        assertFalse(loaded.copy(name = "Blade Runner 2049", year = 2026)
            .matchesCloudStreamRequest(request, wrong, allowProviderRankedFallback = true))
        assertFalse(loaded.copy(name = "Blade Runner 2049", year = 2026)
            .matchesCloudStreamRequest(request, correct, allowProviderRankedFallback = true))
        assertFalse(loaded.copy(name = "Blade Runner", year = 2026)
            .matchesCloudStreamRequest(request, correct, allowProviderRankedFallback = true))
        assertNull(loaded.copy(episodes = emptyList()).linkDataForCloudStreamRequest(request))
    }

    @Test fun catalogueAndOtherAddonUseSameNumberedTitleIdentity() {
        val index = com.nuvio.app.features.cloudstream.CloudStreamSearchRouteIndex
        val card = CloudStreamSearchItem("route-numbered-index", "exact-provider-url", "Blade Runner 2099",
            CloudStreamTvType.TvSeries)
        index.remember(card.providerId, "catalogue", listOf(card,
            card.copy(data = "wrong-installment", name = "Blade Runner 2049")))
        assertEquals(listOf(card), index.find(card.providerId, listOf("BladeRunner 2099"), "series", 2026))
        assertTrue(index.find(card.providerId, listOf("Blade Runner 2048"), "series", 2026).isEmpty())
    }

    @Test fun catalogueRoutesRespectProviderTitleAndYear() {
        val index = com.nuvio.app.features.cloudstream.CloudStreamSearchRouteIndex
        val item = CloudStreamSearchItem("route-test", "native", "Tank", CloudStreamTvType.Movie, year = 1984)
        index.remember("route-test", "Tank", listOf(item, item.copy(data = "other", name = "Tank Girl")))
        assertEquals(listOf(item), index.find("route-test", listOf("Tank"), "movie", 1984))
        assertTrue(index.find("route-test", listOf("Tank"), "movie", 2020).isEmpty())
        assertTrue(index.find("other-provider", listOf("Tank"), "movie", 1984).isEmpty())
    }

    @Test
    fun doesNotSelectPrefixOnlyMovieForShortTitle() {
        val match = listOf(
            CloudStreamSearchItem(
                providerId = "provider",
                data = "tank-girl",
                name = "Tank Girl",
                type = CloudStreamTvType.Movie,
                year = 1995,
            ),
        ).bestCloudStreamMatch(
            searchTitle = "Tank",
            type = "movie",
        )

        assertNull(match)
    }

    @Test
    fun matchesLeadingArticleDifference() {
        val match = listOf(
            CloudStreamSearchItem(
                providerId = "provider",
                data = "the-tank",
                name = "The Tank",
                type = CloudStreamTvType.Movie,
                year = 2023,
            ),
        ).bestCloudStreamMatch(
            searchTitle = "Tank",
            type = "movie",
        )

        assertEquals("the-tank", match?.data)
    }

    @Test
    fun matchesTrailingYearDifference() {
        val match = listOf(
            CloudStreamSearchItem(
                providerId = "provider",
                data = "tank-2023",
                name = "Tank 2023",
                type = CloudStreamTvType.Movie,
            ),
        ).bestCloudStreamMatch(
            searchTitle = "Tank",
            type = "movie",
        )

        assertEquals("tank-2023", match?.data)
    }

    @Test
    fun excludesExplicitWrongMovieYear() {
        val matches = listOf(
            CloudStreamSearchItem(
                providerId = "provider",
                data = "fury-1936",
                name = "Fury",
                type = CloudStreamTvType.Movie,
                year = 1936,
            ),
            CloudStreamSearchItem(
                providerId = "provider",
                data = "fury-2014",
                name = "Fury",
                type = CloudStreamTvType.Movie,
                year = 2014,
            ),
        ).bestCloudStreamMatches(
            CloudStreamSearchRequest(
                title = "Fury",
                type = "movie",
                year = 2014,
                season = null,
                episode = null,
            ),
        )

        assertEquals(listOf("fury-2014"), matches.map { it.data })
    }

    @Test
    fun matchesTmdbAliasTitleCandidate() {
        val matches = listOf(
            CloudStreamSearchItem(
                providerId = "provider",
                data = "fury-2014",
                name = "Fury",
                type = CloudStreamTvType.Movie,
                year = 2014,
            ),
        ).bestCloudStreamMatches(
            CloudStreamSearchRequest(
                title = "Hiddet",
                aliases = listOf("Fury"),
                type = "movie",
                year = 2014,
                season = null,
                episode = null,
            ),
        )

        assertEquals(listOf("fury-2014"), matches.map { it.data })
    }

    @Test
    fun rejectsUnverifiedMovieYearWhenRequestedYearIsKnown() {
        val request = CloudStreamSearchRequest(
            title = "Fury",
            type = "movie",
            year = 2014,
            season = null,
            episode = null,
        )
        val searchItem = CloudStreamSearchItem(
            providerId = "provider",
            data = "fury",
            name = "Fury",
            type = CloudStreamTvType.Movie,
        )
        val loaded = CloudStreamLoadItem(
            providerId = "provider",
            data = "fury",
            name = "Fury",
            type = CloudStreamTvType.Movie,
        )

        assertFalse(loaded.matchesCloudStreamRequest(request, searchItem))
    }

    @Test
    fun acceptsProviderRankedLocalizedTitleWhenMovieYearMatches() {
        val request = CloudStreamSearchRequest(
            title = "The Shawshank Redemption",
            type = "movie",
            year = 1994,
            season = null,
            episode = null,
        )
        val searchItem = CloudStreamSearchItem(
            providerId = "provider",
            data = "shawshank",
            name = "Les Evades",
            type = CloudStreamTvType.Movie,
        )
        val loaded = CloudStreamLoadItem(
            providerId = "provider",
            data = "shawshank",
            name = "Les Evades",
            type = CloudStreamTvType.Movie,
            year = 1994,
        )

        assertTrue(
            loaded.matchesCloudStreamRequest(
                request = request,
                searchItem = searchItem,
                allowProviderRankedFallback = true,
            ),
        )
    }

    @Test
    fun rejectsProviderRankedLocalizedTitleWhenMovieYearDiffers() {
        val request = CloudStreamSearchRequest(
            title = "The Shawshank Redemption",
            type = "movie",
            year = 1994,
            season = null,
            episode = null,
        )
        val searchItem = CloudStreamSearchItem(
            providerId = "provider",
            data = "wrong",
            name = "Un autre film",
            type = CloudStreamTvType.Movie,
            year = 2001,
        )
        val loaded = CloudStreamLoadItem(
            providerId = "provider",
            data = "wrong",
            name = "Un autre film",
            type = CloudStreamTvType.Movie,
            year = 2001,
        )

        assertFalse(
            loaded.matchesCloudStreamRequest(
                request = request,
                searchItem = searchItem,
                allowProviderRankedFallback = true,
            ),
        )
    }

    @Test
    fun doesNotSelectEpisodeOnlyFromWrongSeason() {
        val loaded = CloudStreamLoadItem(
            providerId = "provider",
            data = "show",
            name = "Show",
            type = CloudStreamTvType.TvSeries,
            episodes = listOf(
                CloudStreamEpisode(data = "s1e1", name = "Episode 1", season = 1, episode = 1),
                CloudStreamEpisode(data = "s2e2", name = "Episode 2", season = 2, episode = 2),
            ),
        )
        val request = CloudStreamSearchRequest(
            title = "Show",
            type = "series",
            year = null,
            season = 2,
            episode = 1,
        )

        assertNull(loaded.linkDataForCloudStreamRequest(request))
    }

    @Test
    fun selectsUnknownSeasonEpisodeOnlyForFirstSeasonFallback() {
        val loaded = CloudStreamLoadItem(
            providerId = "provider",
            data = "show",
            name = "Show",
            type = CloudStreamTvType.TvSeries,
            episodes = listOf(
                CloudStreamEpisode(data = "e1", name = "Episode 1", episode = 1),
            ),
        )
        val request = CloudStreamSearchRequest(
            title = "Show",
            type = "series",
            year = null,
            season = 1,
            episode = 1,
        )

        assertEquals("e1", loaded.linkDataForCloudStreamRequest(request))
    }
}
