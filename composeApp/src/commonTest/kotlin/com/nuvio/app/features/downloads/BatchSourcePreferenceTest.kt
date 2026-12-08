package com.nuvio.app.features.downloads

import com.nuvio.app.features.streams.StreamItem
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BatchSourcePreferenceTest {
    private fun stream(episode: Int, quality: Int = 1080, source: String = "Hindmoviez", addon: String = "cloudstream:fixture") =
        StreamItem(name = "$source S01E$episode ${quality}p", sourceName = "$source Episode $episode ${quality}p",
            url = "https://fixture.invalid/$episode", addonId = addon, addonName = "StreamPlay")

    @Test fun chosenSourceMatchesOtherEpisodesWithoutCopyingTheirUrls() {
        val choice = BatchSourcePreference.from(stream(5))
        for (episode in 6..9) assertTrue(choice.matches(stream(episode)))
    }

    @Test fun differentQualityDoesNotMakeSameProviderDisappear() {
        val choice = BatchSourcePreference.from(stream(5))
        assertTrue(choice.matches(stream(7, 720)))
        assertFalse(choice.prefers(stream(7, 720)))
        assertTrue(choice.prefers(stream(7, 1080)))
    }

    @Test fun sameExtensionIsNotEnoughToSelectAnUnrelatedExtractor() {
        val choice = BatchSourcePreference.from(stream(5))
        assertFalse(choice.matches(stream(6, source = "OtherSource")))
        assertFalse(choice.matches(stream(6, addon = "cloudstream:other")))
    }
}
