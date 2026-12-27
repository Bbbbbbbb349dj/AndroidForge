package com.nuvio.app.features.streams

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier

internal fun StreamItem.reportedAudioLanguages(): Set<String> =
    audioFilterTags

@Composable
internal fun SourceAudioFilter(state: StreamsUiState): StreamsUiState {
    val settings by SmartStreamSettingsRepository.state.collectAsState()
    val selected = settings.sourceLanguage
    val options = remember(state.groups) {
        state.groups.flatMap { group -> group.streams.flatMap { it.reportedAudioLanguages() } }.distinct().sorted()
    }
    if (options.all { it == "?" } && selected.isEmpty()) return state
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        (listOf("") + options + listOf(selected)).distinct().forEach { code ->
            val label = when (code) {
                "" -> "All languages"
                "?" -> "Unknown"
                "multi" -> "Multi-audio"
                else -> code.uppercase()
            }
            TextButton(onClick = { SmartStreamSettingsRepository.update { it.copy(sourceLanguage = code) } }) {
                Text(if (code == selected) "✓ $label" else label)
            }
        }
    }
    return remember(state, selected) {
        if (selected.isEmpty()) state else state.copy(groups = state.groups.map { group ->
            group.copy(streams = group.streams.filter { stream ->
                val languages = stream.reportedAudioLanguages()
                selected in languages
            })
        })
    }
}
