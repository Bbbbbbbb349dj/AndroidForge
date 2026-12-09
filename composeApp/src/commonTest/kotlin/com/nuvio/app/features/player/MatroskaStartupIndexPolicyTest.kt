package com.nuvio.app.features.player

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MatroskaStartupIndexPolicyTest {
    @Test fun noResumeIsAValidFreshOnlineStart() {
        assertTrue(shouldDeferMatroskaStartupIndex(false, false, false, null))
        assertTrue(shouldDeferMatroskaStartupIndex(false, false, false, 0L))
        assertTrue(shouldDeferMatroskaStartupIndex(false, false, false, -1L))
    }
    @Test fun positiveResumeKeepsTheExistingEagerIndexPolicy() {
        assertFalse(shouldDeferMatroskaStartupIndex(false, false, false, 1L))
        assertFalse(shouldDeferMatroskaStartupIndex(false, false, false, Long.MAX_VALUE))
    }
    @Test fun excludedPlaybackTypesNeverCreateTheDeferredGate() {
        for (position in listOf(null, 0L, 3000L)) {
            assertFalse(shouldDeferMatroskaStartupIndex(true, false, false, position))
            assertFalse(shouldDeferMatroskaStartupIndex(false, true, false, position))
            assertFalse(shouldDeferMatroskaStartupIndex(false, false, true, position))
        }
    }
}
