package com.nuvio.app.features.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@Composable
internal fun InterfaceStyleSettings(isTablet: Boolean) {
    InterfaceStyleRepository.ensureLoaded()
    val selected by InterfaceStyleRepository.style.collectAsState()
    SettingsSection(title = "Interface Style", isTablet = isTablet) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Change the layout instantly. Your theme, accent and content stay the same.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            InterfaceStyle.entries.forEach { style ->
                OutlinedCard(Modifier.fillMaxWidth().selectable(selected == style, role = Role.RadioButton,
                    onClick = { InterfaceStyleRepository.select(style) }),
                    border = androidx.compose.foundation.BorderStroke(if (selected == style) 2.dp else 1.dp,
                        if (selected == style) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)) {
                    Row(Modifier.padding(14.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        InterfaceStylePreview(style, Modifier.width(104.dp).height(128.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(style.title, style = MaterialTheme.typography.titleMedium)
                            Text(style.description, style = MaterialTheme.typography.bodyMedium)
                            RadioButton(selected = selected == style, onClick = null)
                        }
                    }
                }
            }
        }
    }
}

/** Actual layout schematics, drawn locally using the user's selected accent. No network imagery. */
@Composable
internal fun InterfaceStylePreview(style: InterfaceStyle, modifier: Modifier = Modifier) {
    val accent = MaterialTheme.colorScheme.primary
    val surface = MaterialTheme.colorScheme.surfaceContainerHigh
    val ink = MaterialTheme.colorScheme.onSurface
    Canvas(modifier.semantics { contentDescription = "${style.title} layout preview" }) {
        fun block(x: Float, y: Float, w: Float, h: Float, color: androidx.compose.ui.graphics.Color = surface, radius: Float = 4f) {
            drawRoundRect(color, Offset(size.width*x, size.height*y), Size(size.width*w, size.height*h), CornerRadius(radius))
        }
        block(0f, 0f, 1f, 1f, MaterialThemePreviewBackground)
        when (style) {
            InterfaceStyle.Cinematic -> {
                block(.03f,.02f,.94f,.46f,accent.copy(alpha=.32f),2f)
                block(.1f,.32f,.7f,.045f,ink); block(.1f,.4f,.28f,.05f,accent)
                repeat(3) { block(.03f+it*.33f,.54f,.29f,.32f,accent.copy(alpha=.2f),2f) }
                block(.03f,.93f,.94f,.035f,accent)
            }
            InterfaceStyle.Modern -> {
                block(.08f,.07f,.6f,.04f,ink)
                repeat(3) { row -> block(.08f,.19f+row*.22f,.84f,.18f); block(.12f,.22f+row*.22f,.2f,.12f,accent.copy(alpha=.4f)); block(.37f,.23f+row*.22f,.45f,.025f,ink) }
                block(.08f,.9f,.84f,.06f,accent.copy(alpha=.3f))
            }
            InterfaceStyle.Original -> {
                block(.08f,.05f,.5f,.04f,ink); block(.06f,.14f,.88f,.28f,accent.copy(alpha=.2f),12f)
                repeat(2) { block(.08f+it*.46f,.48f,.38f,.33f,accent.copy(alpha=.3f),9f) }
                block(.16f,.9f,.68f,.07f,accent.copy(alpha=.3f),18f)
            }
        }
    }
}
private val MaterialThemePreviewBackground = androidx.compose.ui.graphics.Color(0xFF111318)
