package com.nuvio.app.features.player

import com.nuvio.app.core.ui.glass.LiquidGlassEffectDefaults
import com.nuvio.app.core.ui.glass.decodeLiquidGlassEffectSettings
import com.nuvio.app.core.ui.glass.encodeLiquidGlassEffectSettings
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.*

class LensPersistenceV125Test {
    @Test fun explicitFalseLensFlagsRoundTripWithoutChangingMissingFieldDefaults() {
        val defaults = LiquidGlassEffectDefaults.selectionLens
        val limits = LiquidGlassEffectDefaults.selectionLensLimits
        for (icons in listOf(false, true)) for (bar in listOf(false, true)) {
            val selected = defaults.copy(affectTabIcons = icons, affectFloatingBar = bar)
            val encoded = encodeLiquidGlassEffectSettings(selected, defaults, limits)
            val fields = Json.parseToJsonElement(encoded).jsonObject
            assertEquals(icons, fields.getValue("affectTabIcons").jsonPrimitive.boolean)
            assertEquals(bar, fields.getValue("affectFloatingBar").jsonPrimitive.boolean)
            assertEquals(selected, decodeLiquidGlassEffectSettings(encoded, defaults, limits))
        }
        // Existing partial JSON keeps its established defaults; don't reset users.
        val partial = decodeLiquidGlassEffectSettings("{\"refractionAmountDp\":10}", defaults, limits)
        assertTrue(partial.affectTabIcons)
        assertTrue(partial.affectFloatingBar)
        assertEquals(defaults, decodeLiquidGlassEffectSettings(null, defaults, limits))
    }
}
