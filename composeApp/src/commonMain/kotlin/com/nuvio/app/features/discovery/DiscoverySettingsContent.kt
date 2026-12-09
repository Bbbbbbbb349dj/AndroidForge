@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.nuvio.app.features.discovery

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.components.HomePosterCard
import com.nuvio.app.features.settings.SettingsGroup
import com.nuvio.app.features.settings.SettingsSection
import com.nuvio.app.features.settings.SettingsSwitchRow

internal fun LazyListScope.discoverySettingsContent(isTablet: Boolean, onPosterClick: ((MetaPreview) -> Unit)?) {
    item(key = "discovery-preferences") {
        val stored by remember { DiscoveryRepository.ensureLoaded(); DiscoveryRepository.stored }.collectAsStateWithLifecycle()
        SettingsSection(title = "Recommendation preferences", isTablet = isTablet) {
            DiscoveryPreferencesEditor(stored.preferences) { preferences ->
                DiscoveryRepository.dispatch { DiscoveryRepository.setPreferences(preferences) }
            }
        }
    }
    item(key = "discovery-results") {
        val state by DiscoveryRepository.uiState.collectAsStateWithLifecycle()
        val error by DiscoveryRepository.lastError.collectAsStateWithLifecycle()
        var gemsOnly by remember { mutableStateOf(false) }
        var suggestion by remember { mutableStateOf<DiscoveryRecommendation?>(null) }
        SettingsSection(title = "Discover for you", isTablet = isTablet) {
            Text(state.message, style = MaterialTheme.typography.bodyMedium)
            error?.let {
                Text(it, color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { DiscoveryRepository.dispatch { DiscoveryRepository.retryLoad() } }) { Text("Retry loading saved data") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !gemsOnly, onClick = { gemsOnly = false }, label = { Text("For you") })
                FilterChip(selected = gemsOnly, onClick = { gemsOnly = true }, label = { Text("Hidden Gems") })
            }
            val results = if (gemsOnly) state.hiddenGems else state.recommendations
            Button(enabled = results.isNotEmpty(), onClick = {
                val eligible = results.filterNot { DiscoveryRepository.isExcluded(it.item) }
                suggestion = eligible.randomOrNull()
            }) { Text("Surprise Me") }
            // Selection uses the already ranked eligible set; scores themselves are never random.
            suggestion?.takeUnless { DiscoveryRepository.isExcluded(it.item) }?.let { rec ->
                RecommendationRow(rec, onPosterClick)
            }
            if (results.isEmpty()) Text(if (gemsOnly)
                "No verified Hidden Gems match these filters. Hidden Gems need a reported rating and vote count; missing data is not invented."
                else "No loaded titles match. Load a catalogue, adjust filters or manage exclusions below.")
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 600.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                items(results, key = { discoveryKey(it.item.type, it.item.id) }) { RecommendationRow(it, onPosterClick) }
            }
            Text("Mood filters use genre metadata. Runtime filters hide titles without a reported runtime. Hidden Gems are relative to vote counts in loaded catalogues, not a claim of global obscurity.", style = MaterialTheme.typography.bodySmall)
        }
    }
    item(key = "discovery-exclusions") {
        val state by DiscoveryRepository.stored.collectAsStateWithLifecycle()
        SettingsSection(title = "Never recommend again (${state.permanentExclusions.size})", isTablet = isTablet) {
            Text("Permanent exclusions are stored separately from likes and filters. Only Restore removes an exclusion.")
            if (state.permanentExclusions.isEmpty()) Text("No permanently excluded titles.")
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                items(state.permanentExclusions, key = { discoveryKey(it.title.type, it.title.id) }) { ex ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(ex.title.name, Modifier.weight(1f).padding(vertical = 12.dp))
                        TextButton(onClick = { DiscoveryRepository.dispatch { DiscoveryRepository.restoreExcluded(ex.title) } }) { Text("Restore") }
                    }
                }
            }
        }
    }
    item(key = "discovery-feedback") {
        val state by DiscoveryRepository.stored.collectAsStateWithLifecycle()
        SettingsSection(title = "Recommendation feedback", isTablet = isTablet) {
            if (state.feedback.isEmpty()) Text("Long-press a poster to tell Nuvio what you like or dislike.")
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                items(state.feedback.filter { it.feedback != RecommendationFeedback.NEVER_RECOMMEND }, key = { discoveryKey(it.title.type, it.title.id) }) { entry ->
                    Row(Modifier.fillMaxWidth()) {
                        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                            Text(entry.title.name)
                            Text(entry.feedback.label(), style = MaterialTheme.typography.bodySmall)
                        }
                        TextButton(onClick = { DiscoveryRepository.dispatch { DiscoveryRepository.clearFeedback(entry.title) } }) { Text("Remove feedback") }
                    }
                }
            }
        }
    }
}

@Composable
internal fun DiscoveryPreferencesEditor(preferences: DiscoveryPreferences, onSave: (DiscoveryPreferences) -> Unit) {
    var genres by remember(preferences.genres) { mutableStateOf(preferences.genres.joinToString(", ")) }
    var languages by remember(preferences.languages) { mutableStateOf(preferences.languages.joinToString(", ")) }
    var actors by remember(preferences.actors) { mutableStateOf(preferences.actors.joinToString(", ")) }
    var directors by remember(preferences.directors) { mutableStateOf(preferences.directors.joinToString(", ")) }
    var minutes by remember(preferences.availableMinutes) { mutableStateOf(preferences.availableMinutes?.toString().orEmpty()) }
    var mood by remember(preferences.mood) { mutableStateOf(preferences.mood) }
    fun tokens(value: String) = value.split(',').map(String::trim).filter(String::isNotBlank).toSet()
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Preferences are local to this profile. Language values must match available metadata (for example en or hi). No cloud service or random match percentages.")
        OutlinedTextField(genres, { genres = it }, label = { Text("Genres, comma-separated") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(languages, { languages = it }, label = { Text("Languages, comma-separated") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(actors, { actors = it }, label = { Text("Favourite actors, comma-separated") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(directors, { directors = it }, label = { Text("Favourite directors, comma-separated") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(minutes, { minutes = it.filter(Char::isDigit).take(5) }, label = { Text("Available minutes (blank = any)") },
            isError = minutes.isNotBlank() && minutes.toIntOrNull()?.let { it in 1..10080 } != true, modifier = Modifier.fillMaxWidth())
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            DiscoveryMood.entries.forEach { choice -> FilterChip(mood == choice, onClick = { mood = choice }, label = { Text(choice.label) }) }
        }
        Button(enabled = minutes.isBlank() || minutes.toIntOrNull()?.let { it in 1..10080 } == true, onClick = {
            onSave(preferences.copy(genres = tokens(genres), languages = tokens(languages), actors = tokens(actors), directors = tokens(directors),
                availableMinutes = minutes.toIntOrNull(), mood = mood))
        }) { Text("Save preferences") }
        SettingsSwitchRow(title = "Include rewatch suggestions", description = "Allow completed titles in personalised discovery", checked = preferences.includeRewatches,
            isTablet = false, onCheckedChange = { onSave(preferences.copy(includeRewatches = it)) })
        SettingsSwitchRow(title = "Add recommendations to Home", description = "Add For You and Hidden Gems without changing existing rows", checked = preferences.showOnHome,
            isTablet = false, onCheckedChange = { onSave(preferences.copy(showOnHome = it)) })
    }
}

@Composable
internal fun DiscoveryFeedbackActions(item: MetaPreview) {
    val state by DiscoveryRepository.stored.collectAsStateWithLifecycle()
    val error by DiscoveryRepository.lastError.collectAsStateWithLifecycle()
    val entry = state.feedback.lastOrNull { it.title.id == item.id && it.title.type == item.type }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        RecommendationFeedback.entries.forEach { kind ->
            FilterChip(selected = entry?.feedback == kind, onClick = {
                DiscoveryRepository.dispatch { DiscoveryRepository.giveFeedback(item, kind) }
            }, label = { Text(kind.label()) })
        }
    }
    if (DiscoveryRepository.isExcluded(item)) Text("This title is excluded. Restore it explicitly in Recommendation preferences.", style = MaterialTheme.typography.bodySmall)
    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
}

internal fun RecommendationFeedback.label(): String = when (this) {
    RecommendationFeedback.MORE_LIKE_THIS -> "More like this"
    RecommendationFeedback.LESS_LIKE_THIS -> "Less like this"
    RecommendationFeedback.NOT_INTERESTED -> "Not interested"
    RecommendationFeedback.NEVER_RECOMMEND -> "Never recommend again"
}

@Composable
private fun RecommendationRow(rec: DiscoveryRecommendation, onPosterClick: ((MetaPreview) -> Unit)?) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.width(96.dp)) {
            HomePosterCard(rec.item, onClick = onPosterClick?.let { { it(rec.item) } })
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(rec.item.name, style = MaterialTheme.typography.titleMedium)
            rec.reasons.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (rec.sourceVariants.size > 1) Text("${rec.sourceVariants.size} explicitly matched catalogue identities; original sources retained", style = MaterialTheme.typography.labelSmall)
            TextButton(onClick = { DiscoveryRepository.dispatch { DiscoveryRepository.giveFeedback(rec.item, RecommendationFeedback.NOT_INTERESTED) } }) { Text("Not interested") }
        }
    }
}
