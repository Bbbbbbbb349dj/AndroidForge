package com.nuvio.app.features.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.nuvio.app.features.settings.NuvioEnhancedSettingsRepository

/** Scoped to action buttons; never wraps the timeline, timestamps, or video. */
@Composable
internal fun BottomControlRowSurface(content: @Composable () -> Unit) {
    NuvioEnhancedSettingsRepository.ensureLoaded()
    val s by NuvioEnhancedSettingsRepository.uiState.collectAsState()
    val shape = RoundedCornerShape(s.bottomRowRadius.dp)
    val color = Color(0xFF000000L or (s.bottomRowColor.toLong() and 0xFFFFFF))
    var surface = Modifier.fillMaxWidth().clip(shape)
    if (s.bottomRowStyle != "Transparent") {
        surface = surface.background(color.copy(alpha = if (s.bottomRowStyle == "Solid") s.bottomRowOpacity else s.bottomRowOpacity.coerceAtMost(.94f)))
        if (s.bottomRowStyle == "Frosted Glass") surface = surface.playerLiquidGlass(shape)
    }
    Box(surface.padding(horizontal = s.bottomRowHorizontalPadding.dp, vertical = s.bottomRowVerticalPadding.dp)) { content() }
}
