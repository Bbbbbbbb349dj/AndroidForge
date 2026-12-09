package com.nuvio.app.features.settings

import com.nuvio.app.core.ui.layout
import kotlin.test.*

class InterfaceStyleRepairTest {
    @Test fun newInstallDefaultsToModernDark() {
        assertEquals(InterfaceStyle.Modern, InterfaceStyle.decode(null))
        assertEquals(InterfaceStyle.Modern, InterfaceStyle.decode("unknown"))
    }
    @Test fun allStylesRoundTripWithoutBeingForcedBackToClassic() {
        InterfaceStyle.entries.forEach { assertEquals(it, InterfaceStyle.decode(it.key)) }
        assertEquals(InterfaceStyle.Original, InterfaceStyle.decode("original"))
        assertEquals(InterfaceStyle.Modern, InterfaceStyle.decode("modern"))
    }
    @Test fun layoutsAreStructurallyDistinctNotJustColors() {
        val layouts = InterfaceStyle.entries.map { it.layout() }
        assertEquals(3, layouts.distinct().size)
        assertTrue(InterfaceStyle.Cinematic.layout().posterWidth > InterfaceStyle.Modern.layout().posterWidth)
        assertTrue(InterfaceStyle.Cinematic.layout().compactNavigation)
    }
}
