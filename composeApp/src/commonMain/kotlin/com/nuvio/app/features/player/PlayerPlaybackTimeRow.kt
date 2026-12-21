package com.nuvio.app.features.player

import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/** One timestamp, above the track. Never part of the bottom action-row surface. */
@Composable
internal fun PlayerPlaybackTimeRow(snapshot: PlayerPlaybackSnapshot, positionMs: Long,
    remaining: Boolean, onToggle: () -> Unit, metrics: PlayerLayoutMetrics) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                if (snapshot.durationMs > 0L) PlayerEndTimeLabel(positionMs, snapshot.durationMs,
                    snapshot.playbackSpeed, snapshot.isPlaying, metrics)
            }
            Text(
                if (snapshot.durationMs > 0L) formatPlaybackRuntime(positionMs.coerceIn(0, snapshot.durationMs), snapshot.durationMs, remaining)
                else "${formatPlaybackTime(positionMs)} / —",
                color = Color.White, style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.background(Color.Black.copy(alpha=.65f),CircleShape).clickable(onClick=onToggle).padding(horizontal=12.dp,vertical=5.dp),
                maxLines = 1,
            )
        }
    }
}
