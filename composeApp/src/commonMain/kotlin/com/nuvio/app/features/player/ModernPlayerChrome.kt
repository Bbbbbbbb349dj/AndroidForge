package com.nuvio.app.features.player

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.nuvio.app.core.ui.LocalNuvioThemeTokens
import com.nuvio.app.core.ui.ModernDesign
import com.nuvio.app.core.ui.nuvio

/** Player menus remain cinematic/readable independently of the application's day palette. */
@Composable
internal fun ModernPlayerChrome(content: @Composable () -> Unit) {
    val accent = LocalPlayerControlAccent.current
    val scheme = ModernDesign.colors(darkColorScheme(primary = accent,
        onPrimary = if (accent.luminance() > .5f) Color.Black else Color.White,
        background = Color(0xFF0D1119)))
    val base = ModernDesign.tokens(MaterialTheme.nuvio, scheme)
    val tokens = base.copy(colors = base.colors.copy(accent = accent, accentStrong = accent,
        onAccent = scheme.onPrimary, focusRing = accent, borderSelected = accent.copy(alpha = .6f)))
    CompositionLocalProvider(LocalNuvioThemeTokens provides tokens) {
        MaterialTheme(colorScheme = scheme, typography = MaterialTheme.typography, content = content)
    }
}
