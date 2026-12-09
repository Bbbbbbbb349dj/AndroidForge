package com.nuvio.app.features.queue

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.nuvio.app.features.discovery.DiscoveryRepository
import com.nuvio.app.core.ui.LocalInterfaceStyle
import com.nuvio.app.core.ui.layout

@Composable
internal fun WatchNextOverlay() {
    val visible by WatchNextController.visible.collectAsStateWithLifecycle()
    if (!visible) return
    val state by DiscoveryRepository.stored.collectAsStateWithLifecycle()
    val error by DiscoveryRepository.lastError.collectAsStateWithLifecycle()
    Dialog(onDismissRequest = WatchNextController::close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            LazyColumn(Modifier.fillMaxSize().safeDrawingPadding(), contentPadding = PaddingValues(LocalInterfaceStyle.current.layout().pageInset.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Watch Next", Modifier.weight(1f), style = MaterialTheme.typography.headlineLarge)
                        TextButton(onClick = WatchNextController::close) { Text("Back") }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Advance automatically", Modifier.weight(1f))
                        Switch(state.queueAutoAdvance, { value -> DiscoveryRepository.dispatch { DiscoveryRepository.setQueueAutoAdvance(value) } })
                    }
                    Text("Sources are resolved when you play. Unavailable entries stay queued; choose another source or remove them.", style = MaterialTheme.typography.bodySmall)
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    if (state.watchNext.isEmpty()) Text("Your queue is empty. Long-press a movie or episode and choose Watch Next.", Modifier.padding(vertical = 24.dp))
                    else TextButton(onClick = { DiscoveryRepository.dispatch { DiscoveryRepository.clearWatchNext() } }) { Text("Clear queue") }
                }
                itemsIndexed(state.watchNext, key = { _, entry -> entry.key }) { index, entry ->
                    Surface(shape = RoundedCornerShape(LocalInterfaceStyle.current.layout().cardRadius.dp), color = MaterialTheme.colorScheme.surface) {
                        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                AsyncImage(entry.thumbnail ?: entry.poster, entry.name, Modifier.width(56.dp).aspectRatio(2f / 3f), contentScale = ContentScale.Crop)
                                Column(Modifier.weight(1f)) {
                                    Text(entry.name, style = MaterialTheme.typography.titleMedium)
                                    Text("Position ${index + 1}" + (entry.season?.let { " · S$it E${entry.episode}" } ?: ""), style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                TextButton(onClick = { WatchNextController.play(entry) }) { Text("Play") }
                                TextButton(enabled = index > 0, onClick = { DiscoveryRepository.dispatch { DiscoveryRepository.moveWatchNext(entry.key, -1) } }) { Text("Up") }
                                TextButton(enabled = index < state.watchNext.lastIndex, onClick = { DiscoveryRepository.dispatch { DiscoveryRepository.moveWatchNext(entry.key, 1) } }) { Text("Down") }
                                TextButton(onClick = { DiscoveryRepository.dispatch { DiscoveryRepository.removeWatchNext(entry.key) } }) { Text("Remove") }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun WatchNextProfileCard() {
    val state by DiscoveryRepository.stored.collectAsStateWithLifecycle()
    TextButton(onClick = WatchNextController::open, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Watch Next · ${state.watchNext.size} queued") }
}
