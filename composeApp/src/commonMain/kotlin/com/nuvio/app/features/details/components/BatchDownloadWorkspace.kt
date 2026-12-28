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
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (!posterUrl.isNullOrBlank() && !LocalBatchCompact.current) {
                        AsyncImage(posterUrl, null, Modifier.size(52.dp, 78.dp)
                            .clip(RoundedCornerShape(9.dp)), contentScale = ContentScale.Crop)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(step, style = MaterialTheme.typography.labelMedium, color = tokens.colors.textSecondary)
                        Text(title, style = MaterialTheme.typography.titleLarge, color = tokens.colors.textPrimary,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (!LocalBatchCompact.current && !summary.isNullOrBlank()) {
                            Text(summary, style = MaterialTheme.typography.bodySmall,
                                color = tokens.colors.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    IconButton(onClick = onDismissRequest) { Icon(Icons.Rounded.Close, contentDescription = "Close") }
                }
                HorizontalDivider(color = tokens.colors.borderSubtle)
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
