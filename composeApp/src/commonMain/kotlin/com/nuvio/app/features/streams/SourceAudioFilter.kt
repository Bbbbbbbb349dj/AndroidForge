package com.nuvio.app.features.streams

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.*

internal fun StreamItem.reportedAudioLanguages(): Set<String> =
    audioFilterTags

@Composable
internal fun SourceAudioFilter(state: StreamsUiState): StreamsUiState {
    val settings by SmartStreamSettingsRepository.state.collectAsState()
    val selected = settings.sourceLanguage
    val options = remember(state.groups) {
        state.groups.flatMap { group -> group.streams.flatMap { it.reportedAudioLanguages() } }.distinct().sorted()
    }
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { expanded = true }) {
            Text("Audio · " + sourceLanguageLabel(selected))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            (listOf("") + options + listOf(selected)).distinct().forEach { code ->
                DropdownMenuItem(
                    text = { Text((if (code == selected) "✓ " else "") + sourceLanguageLabel(code)) },
                    onClick = {
                        expanded = false
                        SmartStreamSettingsRepository.update { it.copy(sourceLanguage = code) }
                    },
                )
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
