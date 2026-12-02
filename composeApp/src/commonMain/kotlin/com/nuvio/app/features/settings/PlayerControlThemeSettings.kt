package com.nuvio.app.features.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
internal fun PlayerControlThemeSettings(isTablet: Boolean) {
    val settings by remember {
        NuvioEnhancedSettingsRepository.ensureLoaded()
        NuvioEnhancedSettingsRepository.uiState
    }.collectAsStateWithLifecycle()
    val rgb = PlayerControlThemes.color(settings)
    val accent = Color(rgb or 0xFF000000.toInt())
    var hex by remember(settings.customPlayerControlColor) {
        mutableStateOf(settings.customPlayerControlColor.toString(16).padStart(6, '0').uppercase())
    }
    SettingsSection(title = "Player Control Themes", isTablet = isTablet) {
        SettingsGroup(isTablet = isTablet) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Preview", style = MaterialTheme.typography.labelLarge)
                Surface(color = Color(0xFF16191F), shape = MaterialTheme.shapes.medium) {
                    Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        Row(Modifier.align(Alignment.CenterHorizontally), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                            Icon(Icons.Rounded.Replay10, "Rewind 10 seconds", tint = accent)
                            Icon(Icons.Rounded.PlayArrow, "Play", tint = accent)
                            Icon(Icons.Rounded.Forward10, "Forward 10 seconds", tint = accent)
                        }
                        Box(Modifier.fillMaxWidth().height(7.dp).background(Color.White.copy(alpha = 0.25f), CircleShape)) {
                            Box(Modifier.fillMaxWidth(0.55f).fillMaxHeight().background(accent, CircleShape))
                        }
                    }
                }
                PlayerControlThemes.names.chunked(3).forEach { names ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        names.forEach { name ->
                            FilterChip(
                                selected = settings.playerControlTheme == name,
                                onClick = { NuvioEnhancedSettingsRepository.setPlayerControlTheme(name) },
                                label = { Text(name) },
                            )
                        }
                    }
                }
                if (settings.playerControlTheme == "Custom") {
                    ThemeColorPicker(
                        color = settings.customPlayerControlColor,
                        colorIndex = 125,
                        onColorChanged = NuvioEnhancedSettingsRepository::setCustomPlayerControlColor,
                    )
                    val normalized = hex.removePrefix("#")
                    val valid = normalized.length == 6 && normalized.all { it in "0123456789abcdefABCDEF" }
                    OutlinedTextField(
                        value = hex,
                        onValueChange = { value ->
                            hex = value
                            val text = value.removePrefix("#")
                            if (text.length == 6 && text.all { it in "0123456789abcdefABCDEF" }) {
                                NuvioEnhancedSettingsRepository.setCustomPlayerControlColor(text.toInt(16))
                            }
                        },
                        label = { Text("HEX color (#RRGGBB)") },
                        isError = !valid,
                        supportingText = { if (!valid) Text("Enter six hexadecimal digits") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}
