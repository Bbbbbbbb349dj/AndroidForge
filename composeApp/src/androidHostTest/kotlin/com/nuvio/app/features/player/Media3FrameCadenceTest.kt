package com.nuvio.app.features.player

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class Media3FrameCadenceTest {
    @Test fun sustainedOneFpsIsDetectedDespiteAdvancingClock() {
        val monitor = Media3FrameCadence()
        for (tick in 0..31) {
            assertFalse(monitor.observe(tick * 250L, tick * 250L, tick / 4L, 24f, 1f, true))
        }
        assertTrue(monitor.observe(8000, 8000, 8, 24f, 1f, true))
    }

    @Test fun normalVideoDoesNotRecover() {
        val monitor = Media3FrameCadence()
        for (tick in 0..120) {
            assertFalse(monitor.observe(tick * 250L, tick * 250L, tick * 6L, 24f, 1f, true))
        }
    }

    @Test fun pauseAndSeekDiscardPriorSlowWindow() {
        val monitor = Media3FrameCadence()
        for (tick in 0..16) {
            assertFalse(monitor.observe(tick * 250L, tick * 250L, tick / 4L, 24f, 1f, true))
        }
        assertFalse(monitor.observe(4250, 4000, 4, 24f, 1f, false))
        for (tick in 0..16) {
            assertFalse(monitor.observe(5000 + tick * 250L, 60000 + tick * 250L, 4 + tick / 4L, 24f, 1f, true))
        }
        assertFalse(monitor.observe(9250, 120000, 8, 24f, 1f, true))
    }

    @Test fun unknownFpsAndCounterResetAreNotTreatedAsLag() {
        val monitor = Media3FrameCadence()
        for (tick in 0..40) {
            assertFalse(monitor.observe(tick * 250L, tick * 250L, tick / 4L, 0f, 1f, true))
        }
        for (tick in 0..16) {
            assertFalse(monitor.observe(11000 + tick * 250L, 11000 + tick * 250L, 100 + tick / 4L, 24f, 1f, true))
        }
        assertFalse(monitor.observe(15250, 15250, 0, 24f, 1f, true))
    }
}
