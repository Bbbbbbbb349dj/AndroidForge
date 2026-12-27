package com.nuvio.app.features.player

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.streams.StreamsUiState
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_close
import nuvio.composeapp.generated.resources.compose_player_episode_code_full
import nuvio.composeapp.generated.resources.compose_player_panel_sources
import nuvio.composeapp.generated.resources.compose_player_playing
import org.jetbrains.compose.resources.stringResource

@Composable
fun PlayerSourcesPanel(
    visible: Boolean,
    streamsUiState: StreamsUiState,
    contentTitle: String,
    currentSeason: Int?,
    currentEpisode: Int?,
    currentEpisodeTitle: String?,
    currentStream: PlayerCurrentStream?,
    onFilterSelected: (String?) -> Unit,
    onStreamSelected: (StreamItem) -> Unit,
    onReload: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = MaterialTheme.nuvio
    val contentLabel = if (currentSeason != null && currentEpisode != null) {
        buildString {
            append(stringResource(Res.string.compose_player_episode_code_full, currentSeason, currentEpisode))
            currentEpisodeTitle?.takeIf { it.isNotBlank() }?.let {
                append(" • ")
                append(it)
            }
        }
    } else {
        contentTitle
    }

    PlayerSidePanel(
        visible = visible,
        useGlass = false,
        onDismiss = onDismiss,
        modifier = modifier,
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact = maxHeight < 500.dp
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(if (compact) 8.dp else 20.dp),
        ) {
            PlayerPanelHeader(
                title = stringResource(Res.string.compose_player_panel_sources),
            ) {
                PlayerDialogButton(
                    label = stringResource(Res.string.action_close),
                    onClick = onDismiss,
                )
            }

            Spacer(Modifier.height(4.dp))
            Text(contentLabel, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleSmall,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!compact) {
            Spacer(Modifier.height(8.dp))

            Spacer(Modifier.height(12.dp))
            if (currentStream != null) {
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text("Now playing", style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface)
                    Text(currentStream.name ?: contentLabel, style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    currentStream.description?.takeIf { it.isNotBlank() }?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2,
                            overflow = TextOverflow.Ellipsis)
                    }
                }
                Spacer(Modifier.height(12.dp))
            }

            Spacer(Modifier.height(8.dp))

            }
            PlayerProviderFilterRow(
                streamsUiState = streamsUiState,
                onFilterSelected = onFilterSelected,
                onRefresh = onReload,
            )

            if (!compact) Spacer(Modifier.height(8.dp))

            val filtered = com.nuvio.app.features.streams.SourceAudioFilter(streamsUiState)
            Text("${filtered.filteredGroups.sumOf { it.streams.size }} sources" +
                if (filtered.isAnyLoading) " · Searching…" else "",
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 4.dp))
            PlayerStreamList(
                streamsUiState = filtered,
                onStreamSelected = onStreamSelected,
                modifier = Modifier.weight(1f),
                currentStream = currentStream,
                currentLabel = stringResource(Res.string.compose_player_playing),
            )
        }
        }
    }
}

internal fun List<StreamItem>.stablePlayerKeys(): List<String> {
    val occurrences = mutableMapOf<String, Int>()
    return map { stream ->
        val base = listOf(
            stream.addonId,
            stream.infoHash ?: stream.clientResolve?.infoHash ?: stream.url ?: stream.externalUrl ?: stream.streamLabel,
            stream.fileIdx ?: stream.clientResolve?.fileIdx ?: -1,
        ).joinToString("::")
        val count = occurrences[base] ?: 0
        occurrences[base] = count + 1
        "$base::$count"
    }
}

data class PlayerCurrentStream(
    val url: String? = null,
    val name: String? = null,
    val description: String? = null,
    val addonId: String? = null,
    val infoHash: String? = null,
    val fileIdx: Int? = null,
    val filename: String? = null,
)

internal fun List<StreamItem>.currentPlayerStreamIndex(current: PlayerCurrentStream?): Int {
    if (current == null) return -1
    val isSameAddon = { stream: StreamItem ->
        current.addonId.isNullOrBlank() || stream.addonId == current.addonId
    }

    if (!current.infoHash.isNullOrBlank()) {
        val hashMatch = indexOfFirst { stream ->
            stream.p2pInfoHash.equals(current.infoHash, ignoreCase = true) &&
                (current.fileIdx == null || stream.p2pFileIdx == current.fileIdx) &&
                isSameAddon(stream)
        }
        if (hashMatch >= 0) return hashMatch
    }

    if (!current.url.isNullOrBlank()) {
        val urlMatch = indexOfFirst { stream -> stream.playableDirectUrl == current.url }
        if (urlMatch >= 0) return urlMatch
    }

    // Addons may issue a new URL per request, so match what identifies the release instead.
    // Filenames and templates can repeat across streams, so only trust a single result.
    if (!current.filename.isNullOrBlank()) {
        val filenameMatches = indices.filter { index ->
            val stream = this[index]
            (stream.behaviorHints.filename ?: stream.clientResolve?.filename) == current.filename &&
                isSameAddon(stream)
        }
        filenameMatches.singleOrNull()?.let { return it }
    }

    if (!current.name.isNullOrBlank()) {
        val nameMatches = indices.filter { index ->
            val stream = this[index]
            stream.streamLabel.equals(current.name, ignoreCase = true) &&
                isSameAddon(stream) &&
                (current.description == null || stream.streamSubtitle == current.description)
        }
        nameMatches.singleOrNull()?.let { return it }
    }

    return -1
}
