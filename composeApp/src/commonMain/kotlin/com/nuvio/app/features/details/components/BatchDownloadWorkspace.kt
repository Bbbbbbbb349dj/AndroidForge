package com.nuvio.app.features.details.components

import com.nuvio.app.core.ui.titleLineLimit

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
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
    posterUrl: String? = null,
    summary: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    Dialog(onDismissRequest = onDismissRequest, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = tokens.colors.surfaceDialog) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
            CompositionLocalProvider(LocalBatchCompact provides (maxHeight < 500.dp)) {
            Column(
                Modifier.testTag("batch-workspace").fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).imePadding().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(step.uppercase(), style = MaterialTheme.typography.labelSmall, color = com.nuvio.app.core.ui.neutralAndroidTextColor(tokens.colors.accent), fontWeight = FontWeight.Bold)
                        Text(title, style = MaterialTheme.typography.titleLarge, color = tokens.colors.textPrimary, maxLines = titleLineLimit(), overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = onDismissRequest) { Icon(Icons.Rounded.Close, contentDescription = "Close batch downloads") }
                }
                if (!LocalBatchCompact.current && (!posterUrl.isNullOrBlank() || !summary.isNullOrBlank())) {
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant).padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (!posterUrl.isNullOrBlank()) AsyncImage(posterUrl, "Title poster",
                            Modifier.size(56.dp, 84.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop)
                        if (!summary.isNullOrBlank()) Text(summary, Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall, color = tokens.colors.textPrimary,
                            maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (step.contains("1 /2") || step.contains("2 /2")) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        repeat(2) { index ->
                            Box(Modifier.weight(1f).height(4.dp).clip(RoundedCornerShape(4.dp))
                                .background(if (index == 0 || step.contains("2 /2")) tokens.colors.textPrimary else tokens.colors.borderSubtle))
                        }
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
    Text("$ready ready  ·  $scanning scanning  ·  $waiting waiting  ·  $missing missing",
        style=MaterialTheme.typography.bodyMedium,color=tokens.colors.textPrimary)
}
