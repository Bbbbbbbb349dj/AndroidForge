package com.nuvio.app.features.player

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.nuvioTypeScale
import kotlinx.coroutines.delay
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.player_clock_ends_tomorrow
import nuvio.composeapp.generated.resources.player_clock_ends_on
import nuvio.composeapp.generated.resources.compose_player_ends_at
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun PlayerEndTimeLabel(
    positionMs: Long,
    durationMs: Long,
    playbackSpeed: Float,
    isPlaying: Boolean,
    metrics: PlayerLayoutMetrics,
    modifier: Modifier = Modifier,
) {
    val playerSettings by PlayerSettingsRepository.uiState.collectAsState()
    if (!playerSettings.showEndTime || durationMs <= 0L) return
    val remainingMs = remainingPlaybackWallTimeMs(durationMs, positionMs, playbackSpeed) ?: return
    // Tick while controls are visible, including paused/buffering states. Seeking,
    // source duration and speed changes restart this small effect immediately.
    val clock by produceState(PlayerWallClock.snapshotForRemaining(remainingMs), remainingMs) {
        while (true) {
            value = PlayerWallClock.snapshotForRemaining(remainingMs)
            delay(1_000)
        }
    }
    Text(
        text = playbackEndTimeLabel(clock),
        style = MaterialTheme.nuvioTypeScale.labelSm.copy(
            fontSize = metrics.metadataSize,
            fontWeight = FontWeight.Medium,
        ),
        color = Color.White.copy(alpha = 0.9f),
        maxLines = 1,
        modifier = modifier.padding(horizontal = PlayerTimelineContentInset, vertical = 2.dp),
    )
}

@Composable
internal fun playbackEndTimeLabel(clock: PlayerWallClockSnapshot): String = when (clock.endDayOffset) {
    0 -> stringResource(Res.string.compose_player_ends_at, clock.endTime)
    1 -> stringResource(Res.string.player_clock_ends_tomorrow, clock.endTime)
    else -> stringResource(Res.string.player_clock_ends_on, clock.endDate, clock.endTime)
}
