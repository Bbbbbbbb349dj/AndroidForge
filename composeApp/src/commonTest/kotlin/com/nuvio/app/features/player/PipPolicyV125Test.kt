package com.nuvio.app.features.player

import kotlin.test.*

class PipPolicyV125Test {
    @Test fun everyAutomaticEntryRequiresAllThreeConditions() {
        for (enabled in listOf(false, true)) for (active in listOf(false, true)) for (playing in listOf(false, true)) {
            assertEquals(enabled && active && playing, automaticPlayerPipAllowed(enabled, active, playing))
        }
    }
}
