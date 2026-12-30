package com.nuvio.app.features.downloads

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DownloadOwnership372Test {
    @Test fun repeatedCapabilitiesCallbacksDoNotRestartDownload() {
        var ownerNetwork = 42
        var restarts = 0
        repeat(280) {
            if (requiresDownloadNetworkHandoff(ownerNetwork, 42)) {
                ownerNetwork = 42
                restarts++
            }
        }
        assertEquals(0, restarts)
    }

    @Test fun realNetworkHandoffOccursOnlyOnce() {
        assertTrue(requiresDownloadNetworkHandoff(42, 43))
        assertFalse(requiresDownloadNetworkHandoff(43, 43))
        assertFalse(requiresDownloadNetworkHandoff(43, null))
        assertTrue(requiresDownloadNetworkHandoff(null, 43))
    }
}
