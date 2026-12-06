package com.nuvio.app.features.player

import kotlin.test.Test
import kotlin.test.assertEquals

class PlayerQualityAutoTest {
    @Test fun automaticQualityKeepsTheAdaptiveMaster() {
        val state = PlayerQualitySelectionState(sourceUrl = "https://media.test/master.m3u8",
            variants = listOf(PlayerQualityVariant("hd", "1080p", 1920, 1080, 4_000_000L, "avc1", null,
                "https://media.test/hd.m3u8", "file:///temporary.m3u8")), recommendedVariantId = "hd")
        assertEquals(state.sourceUrl, state.playbackUrlFor(null))
        assertEquals(state.sourceUrl, state.playbackUrlFor(PlayerQualityAutoId))
        assertEquals("file:///temporary.m3u8", state.playbackUrlFor("hd"))
    }

}
