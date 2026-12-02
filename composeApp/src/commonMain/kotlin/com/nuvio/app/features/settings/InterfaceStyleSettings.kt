package com.nuvio.app.features.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.nuvio

/** Always accessible, including in the preserved Original interface. */
@Composable
internal fun InterfaceStyleSettings() {
    InterfaceStyleRepository.ensureLoaded()
    val selected by InterfaceStyleRepository.style.collectAsState()
    val tokens = MaterialTheme.nuvio
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Interface Style", style = MaterialTheme.typography.titleLarge, color = tokens.colors.textPrimary)
        Text("Switch the interface without changing your content, accounts or player settings.",
            style = MaterialTheme.typography.bodyMedium, color = tokens.colors.textMuted)
        InterfaceStyle.entries.forEach { style ->
            Surface(shape = RoundedCornerShape(18.dp),
                border = BorderStroke(1.dp, if (selected == style) tokens.colors.accent else tokens.colors.borderSubtle),
                color = tokens.colors.surface) {
                Row(Modifier.fillMaxWidth().selectable(selected == style, role = Role.RadioButton,
                    onClick = { InterfaceStyleRepository.select(style) }).heightIn(min = 72.dp).padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    RadioButton(selected == style, onClick = null)
                    Column(Modifier.weight(1f)) {
                        Text(if (style == InterfaceStyle.Modern) "Modern UI" else "Original UI",
                            style = MaterialTheme.typography.titleMedium)
                        Text(if (style == InterfaceStyle.Modern) "Editorial layouts · refined navigation · layered panels"
                            else "The preserved interface from before this redesign",
                            style = MaterialTheme.typography.bodySmall, color = tokens.colors.textMuted)
                    }
                }
            }
        }
        OutlinedButton(onClick = InterfaceStyleRepository::restoreOriginal,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Restore Original UI") }
    }
}
