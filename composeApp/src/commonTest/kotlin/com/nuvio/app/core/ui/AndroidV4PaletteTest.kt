package com.nuvio.app.core.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import kotlin.test.*

class AndroidV4PaletteTest {
    @Test fun normalTextIsWhiteInEveryThemeAndSurfacesHaveContrast() {
        AppTheme.entries.forEach { theme ->
            val p = ThemeColors.getColorPalette(theme).androidV4Palette(theme)
            assertEquals(Color.White, p.textPrimary, theme.name)
            assertEquals(Color.White, p.textSecondary, theme.name)
            assertEquals(Color.White, p.textMuted, theme.name)
            assertFalse(p.isLight, theme.name)
            listOf(p.background, p.backgroundElevated, p.backgroundCard, p.focusBackground).forEach {
                assertTrue(1.05f / (it.luminance() + 0.05f) >= 4.5f, theme.name)
            }
        }
    }

    @Test fun defaultSurfaceTonesMatchApprovedV4() {
        val p = ThemeColors.White.androidV4Palette(AppTheme.WHITE)
        assertEquals(Color(0xFF202126), p.background)
        assertEquals(Color(0xFF292B31), p.backgroundElevated)
        assertEquals(Color(0xFF33353D), p.backgroundCard)
        assertEquals(Color(0xFF44464E), p.borderDefault)
    }
}
