package com.nuvio.app.features.player

import kotlin.test.*

class PlayerReliabilityRepairTest {
    @Test fun seekTargetsStayWithinKnownDuration() {
        assertEquals(0L, clampPlayerSeek(-200L, 1000L))
        assertEquals(1000L, clampPlayerSeek(5000L, 1000L))
        assertEquals(750L, clampPlayerSeek(750L, 1000L))
        assertEquals(5000L, clampPlayerSeek(5000L, 0L))
    }

    @Test fun staleNonLoadingPollDoesNotUndoASeek() {
        assertFalse(playerSeekAcknowledged(60_000L, 10_000L, false, 100L))
        assertFalse(playerSeekAcknowledged(60_000L, 10_000L, false, 4999L))
        assertTrue(playerSeekAcknowledged(60_000L, 59_500L, false, 500L))
        assertTrue(playerSeekAcknowledged(60_000L, 10_000L, false, 5000L))
        assertTrue(playerSeekAcknowledged(60_000L, 10_000L, true, 100L))
    }
}
