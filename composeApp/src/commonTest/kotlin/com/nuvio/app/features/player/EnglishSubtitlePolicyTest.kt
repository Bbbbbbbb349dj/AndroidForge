package com.nuvio.app.features.player

import kotlin.test.*

class EnglishSubtitlePolicyTest {
    @Test fun acceptsEnglishCodesAndRejectsOtherLanguages() {
        listOf("en", "eng", "en-US", "English").forEach { assertTrue(isEnglishSubtitle(it), it) }
        listOf("fr", "es", "hin", "ja", "de").forEach { assertFalse(isEnglishSubtitle(it, "English"), it) }
        assertTrue(isEnglishSubtitle(null, "English SDH"))
        assertFalse(isEnglishSubtitle(null, "French"))
        assertFalse(isEnglishSubtitle(null, ""))
    }

    @Test fun subtitleLanguagePreferencesAreHonoredWithoutDiscardingOtherLanguages() {
        val subtitles = listOf(
            AddonSubtitle("en", "https://example.test/en", "en", "English"),
            AddonSubtitle("fr", "https://example.test/fr", "fr", "French"),
        )
        for (preferredOnly in listOf(true, false)) {
            val settings = PlayerSettingsUiState(preferredSubtitleLanguage = "fr",
                subtitleStyle = SubtitleStyleState.DEFAULT.copy(showOnlyPreferredLanguages = preferredOnly))
            assertEquals(if (preferredOnly) listOf("fr") else listOf("en", "fr"),
                filterAddonSubtitlesForSettings(subtitles, settings).map { it.id })
        }
    }

    @Test fun builtinWorksWithoutAnInstalledSubtitleAddon() {
        assertEquals("https://opensubtitles-v3.strem.io/subtitles/movie/tt1160419.json",
            builtInEnglishSubtitleRequest("movie", "tt1160419")?.url)
        assertNotNull(builtInEnglishSubtitleRequest("series", "tt123:1:2"))
        assertNull(builtInEnglishSubtitleRequest("movie", "tmdb:123"))
        assertNull(builtInEnglishSubtitleRequest("movie", "../unsafe"))
    }

    @Test fun titleLookupUsesOnlyImdbIdentifiers() {
        val results = parseSubtitleTitleResults("""{"metas":[{"id":"tt1160419","name":"Dune","releaseInfo":"2021"},{"id":"invalid","name":"Bad"}]}""", "movie")
        assertEquals(listOf("tt1160419"), results.map { it.id })
        assertEquals("2021", results.single().releaseInfo)
    }
}
