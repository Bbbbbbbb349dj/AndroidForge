package com.nuvio.app.features.details.components

import com.nuvio.app.core.ui.titleLineLimit

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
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
            BoxWithConstraints(Modifier.testTag("batch-workspace").fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing).imePadding()) {
                val small = maxHeight < 510.dp
                CompositionLocalProvider(LocalBatchCompact provides small) {
                    Column(Modifier.align(Alignment.TopCenter).widthIn(max = 840.dp).fillMaxSize()
                        .padding(horizontal = if (small) 12.dp else 16.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(if (small) 2.dp else 8.dp)) {
                        Box(Modifier.fillMaxWidth().height(if (small) 48.dp else 98.dp)
                            .clip(RoundedCornerShape(20.dp)).background(Color(0xFF152230))) {
                            if (!small && !posterUrl.isNullOrBlank()) AsyncImage(posterUrl, null,
                                Modifier.align(Alignment.CenterEnd).fillMaxWidth(.56f).fillMaxHeight(), contentScale = ContentScale.Crop)
                            Box(Modifier.matchParentSize().background(Brush.horizontalGradient(listOf(
                                Color(0xFF101D28), Color(0xF2101D28), Color(0x66101D28)))))
                            Column(Modifier.align(Alignment.CenterStart).padding(start = 16.dp, end = 56.dp)) {
                                if (!small) Text(step, fontSize = 11.sp, letterSpacing = 1.2.sp,
                                    fontWeight = FontWeight.Bold, color = Color(0xFF97F3D5), maxLines = 1)
                                Text(title, style = MaterialTheme.typography.titleLarge, color = Color.White,
                                    fontWeight = FontWeight.Bold, maxLines = if (small) 1 else 2, overflow = TextOverflow.Ellipsis)
                            }
                            IconButton(onClick = onDismissRequest, modifier = Modifier.align(Alignment.CenterEnd)) {
                                Icon(Icons.Rounded.Close, "Close", tint = Color.White,
                                    modifier = Modifier.background(Color.Black.copy(alpha = .5f), RoundedCornerShape(50)).padding(5.dp))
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
    val colors = MaterialTheme.nuvio.colors
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(Triple("Ready", ready, colors.accent), Triple("Pending", scanning + waiting, colors.textPrimary),
            Triple("Missing", missing, if (missing > 0) colors.danger else colors.textSecondary)).forEach { (label, count, color) ->
            Column(Modifier.weight(1f).background(color.copy(alpha = .09f), RoundedCornerShape(15.dp))
                .padding(horizontal = 12.dp, vertical = 6.dp)) {
                Text(count.toString(), color = color, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(label, style = MaterialTheme.typography.labelMedium, color = colors.textPrimary)
            }
        }
    }
}

@Composable
internal fun BatchAction(text: String, enabled: Boolean, onClick: () -> Unit) {
    Button(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        shape = RoundedCornerShape(16.dp), colors = ButtonDefaults.buttonColors(
            containerColor = Color(0xFF9CF2D2), contentColor = Color(0xFF09281E))) {
        Text(text, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
    }
}
