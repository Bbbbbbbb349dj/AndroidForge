package com.nuvio.app.features.player

import kotlin.test.*

class PlayerStabilityV123Test {
    @Test fun engineCycleContainsOnlySupportedEmbeddedEngines() {
        assertEquals(setOf("Auto", "ExoPlayer", "Libmpv", "AndroidNative"), AndroidPlaybackEngine.entries.map { it.name }.toSet())
        assertEquals(AndroidPlaybackEngine.Libmpv, AndroidPlaybackEngine.ExoPlayer.switchTarget)
        assertEquals(AndroidPlaybackEngine.AndroidNative, AndroidPlaybackEngine.Libmpv.switchTarget)
        assertEquals(AndroidPlaybackEngine.ExoPlayer, AndroidPlaybackEngine.AndroidNative.switchTarget)
        assertEquals(AndroidPlaybackEngine.ExoPlayer, AndroidPlaybackEngine.Auto.switchTarget)
    }
    @Test fun extensionDiscoveryDoesNotAddAnotherPlayerEngine() {
        assertEquals(AndroidPlaybackEngine.entries.toList(),
            com.nuvio.app.features.settings.availablePlaybackEngines())
    }
    @Test fun startupAndRecoveryRetainSafetyMargins() {
        assertEquals(1500, PlaybackStartupPolicy.startBufferMs)
        assertTrue(PlaybackStartupPolicy.networkRebufferMs >= PlaybackStartupPolicy.startBufferMs)
    }
}
