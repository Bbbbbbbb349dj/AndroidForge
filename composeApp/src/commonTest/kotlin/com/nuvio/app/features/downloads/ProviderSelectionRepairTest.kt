package com.nuvio.app.features.downloads

import com.nuvio.app.features.streams.StreamItem
import kotlin.test.*

class ProviderSelectionRepairTest {
    @Test fun duplicateDisplayNamesDoNotSelectAnotherAddon() {
        val stream = StreamItem(addonId = "cloudstream:repo#provider", addonName = "Provider", url = "https://cdn.test/episode-2")
        assertTrue(stream.matchesBatchProvider("cloudstream:repo#provider", "renamed"))
        assertFalse(stream.matchesBatchProvider("cloudstream:other#provider", "Provider"))
        assertTrue(stream.matchesBatchProvider(null, "PROVIDER"))
    }
    @Test fun selectingProviderRetainsEachEpisodesOwnMediaUrl() {
        val sources = (1..4).map { episode ->
            StreamItem(addonId = "addon-a", addonName = "A", url = "https://cdn.test/episode-$episode")
        }
        val selected = sources.filter { it.matchesBatchProvider("addon-a", "A") }
        assertEquals(4, selected.map { it.url }.distinct().size)
        assertEquals(sources, selected)
    }
}
