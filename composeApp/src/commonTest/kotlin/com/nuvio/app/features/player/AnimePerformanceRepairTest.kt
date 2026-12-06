package com.nuvio.app.features.player

import kotlin.test.*

class AnimePerformanceRepairTest {
    @Test fun policyNeverExceedsScreen() {
        val p = AnimePerformancePolicy.resolve(1280, 720, false, false, 512, 35)
        assertEquals(1280, p.longSide)
        assertEquals(720, p.shortSide)
    }
    @Test fun ordinaryDeviceDoesNotRunCnn() {
        val p = AnimePerformancePolicy.resolve(2400, 1080, false, false, 256, 0)
        assertFalse(p.allowCnn)
        assertTrue(p.longSide <= 1920 && p.shortSide <= 1080)
    }
    @Test fun powerSaveAndLowMemoryOverridePerformanceClass() {
        for ((low, power) in listOf(true to false, false to true)) {
            val p = AnimePerformancePolicy.resolve(3840, 2160, low, power, 512, 35)
            assertFalse(p.allowCnn)
            assertTrue(p.longSide <= 1280 && p.shortSide <= 720)
        }
    }
    @Test fun highTierStillHasFiniteBudget() {
        val p = AnimePerformancePolicy.resolve(7680, 4320, false, false, 512, 35)
        assertTrue(p.allowCnn)
        assertEquals(2560, p.longSide)
        assertEquals(1440, p.shortSide)
    }
}
