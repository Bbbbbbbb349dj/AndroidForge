package com.nuvio.app.features.player

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.assertEquals

class PlaybackWarningGateTest {
    private val title = PlaybackWarningIdentity(1, 20L, "tt0120737", "movie", "tt0120737", null, null)

    @Test fun duplicateFocusReadyNetworkAndSourceEventsCannotRearmTheSamePlayback() {
        val gate = PlaybackWarningGate()
        assertTrue(gate.enter(title))
        assertTrue(gate.claim(true))
        repeat(20) {
            assertFalse(gate.enter(title))
            assertFalse(gate.claim(true))
        }
    }

    @Test fun ineligibleOrDisabledDoesNotConsumeTheRequiredWarning() {
        val gate = PlaybackWarningGate()
        gate.enter(title)
        assertFalse(gate.claim(false))
        assertTrue(gate.claim(true))
        assertFalse(gate.claim(false))
        assertFalse(gate.claim(true))
    }

    @Test fun newEpisodeTitleProfileOrIntentionalNewPlaybackRearms() {
        val gate = PlaybackWarningGate()
        listOf(title, title.copy(episode = 2), title.copy(parentId = "tt0133093"),
            title.copy(profileId = 2), title.copy(launchId = 21L)).forEach {
            assertTrue(gate.enter(it))
            assertTrue(gate.claim(true))
            assertFalse(gate.claim(true))
        }
    }

    @Test fun noPresentationBeforeEnteringLogicalPlaybackAndDurationIsUnchanged() {
        assertFalse(PlaybackWarningGate().claim(true))
        assertEquals(6990L, parentalGuidePresentationDurationMs(1))
        assertEquals(8950L, parentalGuidePresentationDurationMs(5))
    }
}
