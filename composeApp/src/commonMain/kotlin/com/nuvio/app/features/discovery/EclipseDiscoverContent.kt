package com.nuvio.app.features.discovery

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.components.PosterGridRow

@Composable
internal fun EclipseDiscoverTabs(selected: String, onSelect: (String) -> Unit) {
    Surface(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf("For You", "Hidden Gems", "Catalogues", "Preferences").forEach { tab ->
                FilterChip(tab == selected, { onSelect(tab) }, label = { Text(tab) }, modifier = Modifier.heightIn(min = 48.dp))
            }
        }
    }
}

internal fun LazyListScope.eclipseDiscoverContent(
    mode: String, state: DiscoveryUiState, stored: DiscoveryStoredState, columns: Int,
    onPosterClick: ((MetaPreview) -> Unit)?, onPosterLongClick: ((MetaPreview) -> Unit)?,
) {
    if (mode == "Preferences") {
        item(key = "eclipse-preferences") {
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("Make discovery more personal.", style = MaterialTheme.typography.titleLarge)
                DiscoveryPreferencesEditor(stored.preferences) { preferences -> DiscoveryRepository.dispatch { DiscoveryRepository.setPreferences(preferences) } }
                Text("Never recommend again", style = MaterialTheme.typography.titleLarge)
                Text("Only an explicit Restore removes permanent exclusions. Titles remain accessible through search and Library.")
                if (stored.permanentExclusions.isEmpty()) Text("No permanently excluded titles.")
            }
        }
        items(stored.permanentExclusions, key = { "excluded:${discoveryKey(it.title.type, it.title.id)}" }) { ex ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                Text(ex.title.name, Modifier.weight(1f).padding(vertical = 16.dp))
                TextButton(onClick = { DiscoveryRepository.dispatch { DiscoveryRepository.restoreExcluded(ex.title) } }) { Text("Restore") }
            }
        }
        item { Text("Recommendation feedback", Modifier.padding(16.dp), style = MaterialTheme.typography.titleLarge) }
        items(stored.feedback.filter { it.feedback != RecommendationFeedback.NEVER_RECOMMEND }, key = { "feedback:${discoveryKey(it.title.type, it.title.id)}" }) { entry ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                Column(Modifier.weight(1f)) { Text(entry.title.name); Text(entry.feedback.label(), style = MaterialTheme.typography.bodySmall) }
                TextButton(onClick = { DiscoveryRepository.dispatch { DiscoveryRepository.clearFeedback(entry.title) } }) { Text("Undo") }
            }
        }
        return
    }
    val gems = mode == "Hidden Gems"
    val results = if (gems) state.hiddenGems else state.recommendations
    item(key = "eclipse-discover-intro") {
        Surface(Modifier.fillMaxWidth().padding(horizontal = 16.dp), shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.primaryContainer) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(if (gems) "Less mainstream.\nMore your taste." else "What are you in the mood for?", style = MaterialTheme.typography.headlineLarge)
                Text(if (gems) "Lesser-known stories ranked using your available taste signals. Lower vote counts are relative to loaded catalogues, not global obscurity." else state.message)
                var surprise by remember { mutableStateOf<DiscoveryRecommendation?>(null) }
                Button(enabled = results.isNotEmpty(), onClick = {
                    surprise = results.filterNot { DiscoveryRepository.isExcluded(it.item) }.randomOrNull()
                }) { Text("Surprise Me") }
                surprise?.takeIf { chosen -> results.any { it.item.id == chosen.item.id && it.item.type == chosen.item.type } }?.let { rec ->
                    TextButton(onClick = { onPosterClick?.invoke(rec.item) }) { Text("Open ${rec.item.name}") }
                    Text(rec.reasons.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
    item {
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DiscoveryMood.entries.forEach { mood ->
                    FilterChip(stored.preferences.mood == mood, {
                        DiscoveryRepository.dispatch { DiscoveryRepository.setPreferences(DiscoveryRepository.stored.value.preferences.copy(mood = mood)) }
                    }, label = { Text(mood.label) }, modifier = Modifier.heightIn(min = 48.dp))
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf<Int?>(null, 30, 60, 90, 120).forEach { minutes ->
                    FilterChip(stored.preferences.availableMinutes == minutes, {
                        DiscoveryRepository.dispatch { DiscoveryRepository.setPreferences(DiscoveryRepository.stored.value.preferences.copy(availableMinutes = minutes)) }
                    }, label = { Text(minutes?.let { "≤ $it min" } ?: "Any duration") }, modifier = Modifier.heightIn(min = 48.dp))
                }
            }
            Text(if (gems) "Hidden Gems for you" else "Recommended for you", style = MaterialTheme.typography.titleLarge)
            Text("${state.availableCandidateCount} loaded candidates · ${if (state.isPersonalised) "Available taste signals" else "Limited personalisation"}", style = MaterialTheme.typography.bodySmall)
            if (results.isEmpty()) Text(if (gems) "No vote-confident Hidden Gems match these filters. Missing votes or ratings are not invented." else "No eligible loaded titles. Open Catalogues, adjust preferences or restore exclusions.")
        }
    }
    items(results.chunked(columns), key = { "eclipse-recs:${discoveryKey(it.first().item.type, it.first().item.id)}" }) { row ->
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            PosterGridRow(items = row.map { it.item }, columns = columns, onPosterClick = onPosterClick, onPosterLongClick = onPosterLongClick)
            row.forEach { rec -> Text("${rec.item.name} · ${rec.reasons.take(2).joinToString(" · ")}", style = MaterialTheme.typography.bodySmall) }
        }
    }
}
