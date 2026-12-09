package com.nuvio.app.core.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** Cheap, cached-by-Compose surface layering. No image capture, blur or full-screen animation. */
@Composable
internal fun modernCanvasBrush(): Brush {
    val c = MaterialTheme.nuvio.colors
    return Brush.verticalGradient(listOf(Color.Transparent, Color.Transparent))
}

@Composable
internal fun ModernSectionHeading(title: String, modifier: Modifier = Modifier,
    supporting: String? = null, actions: @Composable RowScope.() -> Unit = {}) {
    val c = MaterialTheme.nuvio.colors
    Column(modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(3.dp, 22.dp).clip(RoundedCornerShape(2.dp)).background(c.accent))
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis, color = c.textPrimary)
            actions()
        }
        if (!supporting.isNullOrBlank()) Text(supporting, style = MaterialTheme.typography.bodyMedium, color = c.textMuted)
    }
}

@Composable
internal fun ModernChoiceRow(title: String, detail: String? = null, selected: Boolean = false,
    enabled: Boolean = true, onClick: () -> Unit, modifier: Modifier = Modifier,
    leading: @Composable () -> Unit = {}, trailing: @Composable RowScope.() -> Unit = {}) {
    val c = MaterialTheme.nuvio.colors
    Surface(onClick = onClick, enabled = enabled,
        modifier = modifier.fillMaxWidth().heightIn(min = 60.dp), shape = RoundedCornerShape(ModernDesign.cardRadius),
        color = if (selected) c.accent.copy(alpha = .10f) else c.surfaceCard,
        border = BorderStroke(1.dp, if (selected) c.accent.copy(alpha = .55f) else c.borderSubtle)) {
        Row(Modifier.padding(if (isCinematicInterface) 20.dp else 14.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            leading()
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = if (enabled) c.textPrimary else c.textDisabled)
                if (!detail.isNullOrBlank()) Text(detail, style = MaterialTheme.typography.bodySmall,
                    color = if (enabled) c.textMuted else c.textDisabled)
            }
            trailing()
        }
    }
}

@Composable
internal fun ModernControlGroup(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val c = MaterialTheme.nuvio.colors
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp), color = c.surfaceCard,
        border = BorderStroke(1.dp, c.borderSubtle)) {
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp), content = content)
    }
}

@Composable
internal fun ModernCompactHeader(title: String, subtitle: String? = null, modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {}) {
    Column(modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.nuvio.colors.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            actions()
        }
        if (!subtitle.isNullOrBlank()) Text(subtitle, style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.nuvio.colors.textMuted)
    }
}

@Composable
internal fun ModernTag(label: String, selected: Boolean, onClick: () -> Unit,
    modifier: Modifier = Modifier, enabled: Boolean = true) {
    val c = MaterialTheme.nuvio.colors
    Surface(onClick = onClick, enabled = enabled, modifier = modifier.heightIn(min = 44.dp),
        shape = RoundedCornerShape(14.dp),
        color = if (selected) c.accent.copy(alpha = .12f) else c.surfaceElevated,
        border = BorderStroke(1.dp, if (selected) c.accent.copy(alpha = .6f) else c.borderSubtle)) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (selected) Box(Modifier.size(5.dp).clip(RoundedCornerShape(3.dp)).background(c.accent))
            Text(label, style = MaterialTheme.typography.labelLarge,
                color = if (!enabled) c.textDisabled else if (selected) c.accent else c.textSecondary,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
