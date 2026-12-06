package com.nuvio.app.features.settings

import kotlin.test.*

class InterfaceStyleRepairTest {
    @Test fun unsetChoiceUsesOriginal() {
        assertEquals(InterfaceStyle.Original, InterfaceStyle.decode(null))
    }
    @Test fun legacyPersistedChoicesMigrateToTheRequestedOriginalLayout() {
        InterfaceStyle.entries.forEach { assertEquals(InterfaceStyle.Original, InterfaceStyle.decode(it.key)) }
    }
    @Test fun unknownStyleRecoversToOriginal() {
        listOf("", "future", "MODERN").forEach { assertEquals(InterfaceStyle.Original, InterfaceStyle.decode(it)) }
    }
}
