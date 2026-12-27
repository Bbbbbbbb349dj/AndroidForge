package com.nuvio.app.features.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.nuvio.app.features.debrid.DebridSettingsRepository
import com.nuvio.app.features.streams.LocalStreamSizeLabelFormat
import com.nuvio.app.features.streams.PinTarget
import com.nuvio.app.features.streams.PinnedStreamSourcesRepository
import com.nuvio.app.features.streams.StreamSourcePinSheet
import com.nuvio.app.features.streams.rememberPinnedStreamSourceIds
import com.nuvio.app.features.streams.splitPinnedSources
import com.nuvio.app.features.streams.SharedStream
import com.nuvio.app.features.streams.StreamBadgeSettingsRepository
import com.nuvio.app.features.streams.StreamCard
import com.nuvio.app.features.streams.StreamCardSkeleton
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.streams.StreamsUiState
import com.nuvio.app.features.streams.isSelectableForPlayback
import com.nuvio.app.features.streams.rememberStreamSizeLabelFormat
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.compose_player_no_streams_found
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun PlayerStreamList(
    streamsUiState: StreamsUiState,
    onStreamSelected: (StreamItem) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(
        start = 8.dp,
        top = 14.dp,
        end = 8.dp,
        bottom = 8.dp,
    ),
    currentStream: PlayerCurrentStream? = null,
    currentLabel: String? = null,
    sharedStream: SharedStream? = null,
) {
    val debridSettings by remember {
        DebridSettingsRepository.ensureLoaded()
        DebridSettingsRepository.uiState
    }.collectAsStateWithLifecycle()
    val streamBadgeSettings by remember {
        StreamBadgeSettingsRepository.ensureLoaded()
        StreamBadgeSettingsRepository.uiState
    }.collectAsStateWithLifecycle()
    val pins by rememberPinnedStreamSourceIds()
    var pin by remember { mutableStateOf<PinTarget?>(null) }
    StreamSourcePinSheet(target = pin, onDismiss = { pin = null })
    data class PreparedRows(
        val token: String?, val filter: String?, val input: List<com.nuvio.app.features.streams.AddonStreamGroup>,
        val rows: List<StreamItem>, val keys: List<String>,
    )
    var prepared by remember { mutableStateOf<PreparedRows?>(null) }
    LaunchedEffect(streamsUiState.groups, streamsUiState.selectedFilter, streamsUiState.requestToken, pins) {
        val input = streamsUiState.groups
        prepared = withContext(Dispatchers.Default) {
            val groups = streamsUiState.filteredGroups
            val rows = if (pins.isEmpty()) groups.flatMap { it.streams } else {
                val ordered = splitPinnedSources(groups, pins)
                (ordered.pinnedGroups + ordered.remainingGroups).flatMap { it.streams }
            }
            PreparedRows(streamsUiState.requestToken, streamsUiState.selectedFilter, input, rows, rows.stablePlayerKeys())
        }
    }
    val rows = prepared?.takeIf {
        it.filter == streamsUiState.selectedFilter && streamsUiState.groups.isNotEmpty() &&
            (it.input === streamsUiState.groups || (it.token != null && it.token == streamsUiState.requestToken))
    }
    val streams = rows?.rows.orEmpty()
    val streamKeys = rows?.keys.orEmpty()
    val preparingRows = streamsUiState.groups.isNotEmpty() && prepared?.input !== streamsUiState.groups
    val visibleGroups = remember(streamsUiState.groups, streamsUiState.selectedFilter) { streamsUiState.filteredGroups }
    val listState = rememberLazyListState()
    var userScrolledList by remember { mutableStateOf(false) }
    var scrolledToCurrent by remember { mutableStateOf(false) }
    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { interaction ->
            if (interaction is DragInteraction.Start) userScrolledList = true
        }
    }
    // As on TV, picking another addon filter starts at the top of its results.
    var shownFilter by remember { mutableStateOf(streamsUiState.selectedFilter) }
    LaunchedEffect(streamsUiState.selectedFilter) {
        if (streamsUiState.selectedFilter == shownFilter) return@LaunchedEffect
        shownFilter = streamsUiState.selectedFilter
        scrolledToCurrent = true
        listState.scrollToItem(0)
    }

    when {
        streams.isEmpty() && sharedStream == null && (streamsUiState.isAnyLoading || preparingRows) -> {
            Column(
                modifier = modifier.padding(contentPadding),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                repeat(4) {
                    StreamCardSkeleton()
                }
            }
        }

        streams.isEmpty() && sharedStream == null -> {
            val error = visibleGroups.firstOrNull { it.error != null }?.error
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 24.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    text = error ?: stringResource(Res.string.compose_player_no_streams_found),
                    color = Color.White.copy(alpha = if (error == null) 0.7f else 0.85f),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }

        else -> {
            // Keep the current-row indicator available to the LazyColumn, even after
            // user scrolling disables automatic repositioning. Resolve matches off-main.
            var currentStreamIndex by remember(streams, currentStream) { mutableStateOf(-1) }
            LaunchedEffect(streams, currentStream, sharedStream == null) {
                val resolvedIndex = withContext(Dispatchers.Default) {
                    streams.currentPlayerStreamIndex(currentStream)
                }
                currentStreamIndex = resolvedIndex
                if (resolvedIndex < 0 || scrolledToCurrent || userScrolledList) return@LaunchedEffect
                scrolledToCurrent = true
                listState.scrollToItem(resolvedIndex + if (sharedStream == null) 0 else 1)
            }
            val formatStreamSize = rememberStreamSizeLabelFormat()
            CompositionLocalProvider(LocalStreamSizeLabelFormat provides formatStreamSize) {
            LazyColumn(
                state = listState,
                modifier = modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = contentPadding,
            ) {
                sharedStream?.let { shared ->
                    item(key = "shared_stream") {
                        StreamCard(
                            stream = shared.stream,
                            enabled = true,
                            appendInstantServiceToDefaultName = false,
                            showFileSizeBadges = streamBadgeSettings.showFileSizeBadges,
                            showAddonLogo = streamBadgeSettings.showAddonLogo,
                            badgePlacement = streamBadgeSettings.badgePlacement,
                            isCurrent = true,
                            playerLayout = true,
                            currentLabel = shared.label,
                            onClick = { onStreamSelected(shared.stream) },
                        )
                    }
                }
                itemsIndexed(
                    items = streams,
                    key = { index, _ -> streamKeys[index] },
                ) { index, stream ->
                    StreamCard(
                        stream = stream,
                        enabled = stream.isSelectableForPlayback(debridSettings.canResolvePlayableLinks),
                        appendInstantServiceToDefaultName = debridSettings.canResolvePlayableLinks &&
                            !debridSettings.hasCustomStreamFormatting,
                        showFileSizeBadges = streamBadgeSettings.showFileSizeBadges,
                        showAddonLogo = streamBadgeSettings.showAddonLogo,
                        badgePlacement = streamBadgeSettings.badgePlacement,
                        isCurrent = index == currentStreamIndex,
                        playerLayout = true,
                        currentLabel = currentLabel,
                        onClick = { onStreamSelected(stream) },
                        onLongClick = if (stream.addonId.startsWith("debrid:") || stream.addonId == "downloaded") null else ({
                            pin = PinTarget(PinnedStreamSourcesRepository.sourceKeyFor(stream),
                                stream.sourceName?.takeIf { it.isNotBlank() } ?: stream.addonName)
                        }),
                    )
                }
                if (streamsUiState.isAnyLoading) {
                    item {
                        StreamCardSkeleton()
                    }
                }
            }
            }
        }
    }
}
