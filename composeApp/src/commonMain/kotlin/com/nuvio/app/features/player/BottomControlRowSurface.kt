package com.nuvio.app.features.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.dp
import com.nuvio.app.features.settings.NuvioEnhancedSettingsRepository

/** Scoped to action buttons; never wraps the timeline, timestamps, or video. */
@Composable
internal fun BottomControlRowSurface(content: @Composable () -> Unit) {
    NuvioEnhancedSettingsRepository.ensureLoaded()
    val s by NuvioEnhancedSettingsRepository.uiState.collectAsState()
    val shape = RoundedCornerShape(s.bottomRowRadius.dp)
    val color = Color(0xFF000000L or (s.bottomRowColor.toLong() and 0xFFFFFF))
    val reportClearance = LocalPlayerSubtitleClearanceReporter.current
    var surface = Modifier.fillMaxWidth().onGloballyPositioned { coordinates ->
        // Include actual row height, custom surface padding and the safe-area offset below it.
        reportClearance((coordinates.findRootCoordinates().size.height - coordinates.positionInRoot().y).coerceAtLeast(0f))
    }.clip(shape)
    val opacity = s.bottomRowOpacity.coerceIn(0f, 1f)
    surface = when (s.bottomRowStyle) {
        "Solid" -> surface.background(color.copy(alpha = opacity))
        "Translucent" -> surface.background(color.copy(alpha = opacity * 0.45f))
        "Frosted Glass" -> surface
            // Styled safe fallback, not an opaque playerLiquidGlass control backing.
            .background(color.copy(alpha = opacity * 0.30f))
            .background(Brush.verticalGradient(listOf(
                Color.White.copy(alpha = opacity * 0.20f),
                Color.White.copy(alpha = opacity * 0.04f),
                color.copy(alpha = opacity * 0.16f),
            )))
            .border(0.75.dp, Color.White.copy(alpha = opacity * 0.30f), shape)
        else -> surface
    }
    Box(surface.padding(horizontal = s.bottomRowHorizontalPadding.dp, vertical = s.bottomRowVerticalPadding.dp)) { content() }
}
