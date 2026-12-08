package com.nuvio.app.features.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.nuvio.app.features.player.BottomControlRowSurface

@Composable
internal fun BottomControlRowSettings(isTablet: Boolean) {
    val settings by NuvioEnhancedSettingsRepository.uiState.collectAsState()
    var open by remember { mutableStateOf(false) }
    SettingsNavigationRow(title = "Bottom Control Row Background", description = settings.bottomRowStyle,
        isTablet = isTablet, onClick = { open = true })
    if (open) com.nuvio.app.core.ui.DialogSurface(onDismissRequest = { open = false }, title = "Bottom Control Row Background") {
        Column(Modifier.fillMaxWidth().heightIn(max = 440.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("Transparent", "Solid", "Translucent", "Frosted Glass").forEach { style ->
                    FilterChip(settings.bottomRowStyle == style, { NuvioEnhancedSettingsRepository.setBottomRowStyle(style) }, label = { Text(style) })
                }
            }
            Box(Modifier.fillMaxWidth().background(Color(0xFF34415A)).padding(12.dp)) {
                BottomControlRowSurface { Text("Sources    Subtitles    Audio    Download    ⋮", color = Color.White, modifier = Modifier.padding(8.dp)) }
            }
            Text("Frosted Glass uses a lightweight translucent sheen and rim, not live video blur. Translucent reduces the selected tint; Solid uses the full opacity. Video frames are never captured for this surface.", style = MaterialTheme.typography.bodySmall)
            RowSlider("Opacity", settings.bottomRowOpacity * 100, 0f..100f) { NuvioEnhancedSettingsRepository.setBottomRowOpacity(it / 100) }
            RowSlider("Corner radius (dp)", settings.bottomRowRadius.toFloat(), 0f..32f) { NuvioEnhancedSettingsRepository.setBottomRowRadius(it.toInt()) }
            var color by remember(settings.bottomRowColor) { mutableStateOf(settings.bottomRowColor.toString(16).padStart(6, '0')) }
            OutlinedTextField(color, { value -> color = value.filter { it.isDigit() || it.lowercaseChar() in 'a'..'f' }.take(6); if (color.length == 6) color.toIntOrNull(16)?.let(NuvioEnhancedSettingsRepository::setBottomRowColor) }, label = { Text("Background color (RRGGBB)") }, singleLine = true)
            RowSlider("Horizontal padding (dp)", settings.bottomRowHorizontalPadding.toFloat(), 0f..24f) { NuvioEnhancedSettingsRepository.setBottomRowHorizontalPadding(it.toInt()) }
            RowSlider("Vertical padding (dp)", settings.bottomRowVerticalPadding.toFloat(), 0f..16f) { NuvioEnhancedSettingsRepository.setBottomRowVerticalPadding(it.toInt()) }
            TextButton({ open = false }) { Text("Close") }
        }
    }
}

@Composable
private fun RowSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, change: (Float) -> Unit) {
    Text("$label: ${value.toInt()}")
    Slider(value, change, valueRange = range)
}
