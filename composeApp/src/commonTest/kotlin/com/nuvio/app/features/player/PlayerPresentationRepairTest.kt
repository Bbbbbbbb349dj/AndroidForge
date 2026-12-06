package com.nuvio.app.features.player

import kotlin.test.*

class PlayerPresentationRepairTest {
    @Test fun missingDecodedFormatDoesNotInventQuality() {
        assertEquals("Quality", actualPlayingQualityLabel(null, null, true, true))
        assertEquals("Quality", actualPlayingQualityLabel(0, 0, false, true))
    }
    @Test fun adaptiveLabelTracksCurrentRendition() {
        assertEquals("Auto · 720p", actualPlayingQualityLabel(1280, 720, true, true))
        assertEquals("Auto · 1080p", actualPlayingQualityLabel(1920, 1080, true, true))
    }
    @Test fun fixedSourceShowsDecodedResolution() {
        assertEquals("1080p", actualPlayingQualityLabel(1920, 1080, false, true))
        assertEquals("4K UHD", actualPlayingQualityLabel(3840, 2160, true, false))
    }
}
