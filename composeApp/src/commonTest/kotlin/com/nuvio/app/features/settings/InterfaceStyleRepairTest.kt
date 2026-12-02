package com.nuvio.app.features.settings

import kotlin.test.*

class InterfaceStyleRepairTest {
    @Test fun existingInstallKeepsOriginal() {
        assertEquals(InterfaceStyle.Original, InterfaceStyle.decode(null))
    }
    @Test fun bothPersistedChoicesDecodeExactly() {
        InterfaceStyle.entries.forEach { assertEquals(it, InterfaceStyle.decode(it.key)) }
    }
    @Test fun unknownStyleRecoversToOriginal() {
        listOf("", "future", "MODERN").forEach { assertEquals(InterfaceStyle.Original, InterfaceStyle.decode(it)) }
    }
}
