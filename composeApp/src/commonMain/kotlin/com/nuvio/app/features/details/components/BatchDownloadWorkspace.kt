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
    sourceStep: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    Dialog(onDismissRequest = onDismissRequest, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = tokens.colors.surfaceDialog) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
            CompositionLocalProvider(LocalBatchCompact provides (maxHeight < 510.dp)) {
            Column(
                Modifier.testTag("batch-workspace").fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).imePadding().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val compact = LocalBatchCompact.current
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (!posterUrl.isNullOrBlank() && !compact) {
                        AsyncImage(posterUrl, null, Modifier.size(40.dp, 60.dp)
                            .clip(RoundedCornerShape(6.dp)), contentScale = ContentScale.Crop)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        if (!compact) Text(step, style = MaterialTheme.typography.labelLarge,
                            color = tokens.colors.accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                            color = tokens.colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = onDismissRequest) { Icon(Icons.Rounded.Close, contentDescription = "Close") }
                }
                if (summary != null) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        repeat(2) { part ->
                            Box(Modifier.weight(1f).height(3.dp).clip(RoundedCornerShape(2.dp))
                                .background(if (part == 0 || sourceStep) tokens.colors.accent else tokens.colors.borderSubtle))
                        }
                    }
                } else HorizontalDivider(color = tokens.colors.borderSubtle)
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
    val outstanding = scanning + waiting
    Text(listOfNotNull("$ready ready", "${outstanding} pending".takeIf { outstanding > 0 },
        "$missing need a source".takeIf { missing > 0 }).joinToString("   ·   "),
        style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
        color = tokens.colors.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
}
