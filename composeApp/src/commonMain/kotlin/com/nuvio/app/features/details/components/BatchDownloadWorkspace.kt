package com.nuvio.app.features.details.components

import androidx.compose.foundation.background

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.nuvio.app.core.ui.nuvio

internal val LocalBatchCompact = staticCompositionLocalOf { false }

/** A bounded full-height workspace: the episode list scrolls, actions never scroll out of reach. */
@Composable
internal fun BatchDownloadWorkspace(
    title: String,
    step: String,
    onDismissRequest: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    Dialog(onDismissRequest = onDismissRequest, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = tokens.colors.surfaceDialog, contentColor=tokens.colors.textPrimary) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
            CompositionLocalProvider(LocalBatchCompact provides (maxHeight < 500.dp)) {
            Column(
                Modifier.testTag("batch-workspace").fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).imePadding().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(if(LocalBatchCompact.current) 4.dp else 12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(step.uppercase(), style = MaterialTheme.typography.labelMedium, color = tokens.colors.accent, fontWeight = FontWeight.Bold)
                        Text(title, style = MaterialTheme.typography.titleLarge, color = tokens.colors.textPrimary, maxLines = if(LocalBatchCompact.current) 1 else 2, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(modifier=Modifier.background(tokens.colors.surfaceCard, RoundedCornerShape(50)),onClick = onDismissRequest) { Icon(Icons.Rounded.Close, contentDescription = "Close batch downloads") }
                }
                if (step.contains("/")) Row(Modifier.fillMaxWidth(), horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    repeat(2) { i ->
                        Box(Modifier.weight(1f).height(4.dp).background(tokens.colors.accent.copy(alpha=if (i==0 || step.replace(" ","").contains("2/2")) 1f else .18f),RoundedCornerShape(4.dp)))
                    }
                }
                content()
            }
            }
            }
        }
    }
}

@Composable
internal fun BatchWorkspaceCounts(ready: Int, scanning: Int, waiting: Int, missing: Int) {
    val tokens = MaterialTheme.nuvio
    Row(Modifier.fillMaxWidth().background(tokens.colors.surfaceCard, RoundedCornerShape(18.dp)).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        listOf("Ready" to ready, "Scanning" to scanning, "Waiting" to waiting, "Missing" to missing).forEach { (label, count) ->
            Surface(Modifier.weight(1f), shape = RoundedCornerShape(14.dp), color = if (count > 0) tokens.colors.accent.copy(alpha=.1f) else tokens.colors.surfaceCard,
                border = BorderStroke(1.dp, tokens.colors.borderSubtle)) {
                Column(Modifier.padding(horizontal = 2.dp, vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(count.toString(), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                        color = if (label == "Missing" && count > 0) tokens.colors.danger else tokens.colors.accent)
                    Text(label, style = MaterialTheme.typography.labelSmall, color = tokens.colors.textSecondary, maxLines = 1)
                }
            }
        }
    }
}
