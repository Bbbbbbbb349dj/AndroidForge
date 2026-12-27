package com.nuvio.app.features.streams

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier

internal fun StreamItem.reportedAudioLanguages(): Set<String> =
    clientResolve?.stream?.raw?.parsed?.languages.orEmpty().map { it.trim().lowercase() }
        .filter { it.isNotEmpty() }.toSet()

@Composable
internal fun SourceAudioFilter(state: StreamsUiState): StreamsUiState {
    var selected by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    val options = remember(state.groups) {
        state.groups.flatMap { group -> group.streams.flatMap { it.reportedAudioLanguages() } }.distinct().sorted()
    }
    if (options.isEmpty() && selected.isEmpty()) return state
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        (listOf("") + options + listOf("?")).forEach { code ->
            val label = when (code) {
                "" -> "All languages"
                "?" -> "Unknown"
                else -> code.uppercase()
            }
            TextButton(onClick = { selected = code }) {
                Text(if (code == selected) "✓ $label" else label)
            }
        }
    }
    return remember(state, selected) {
        if (selected.isEmpty()) state else state.copy(groups = state.groups.map { group ->
            group.copy(streams = group.streams.filter { stream ->
                val languages = stream.reportedAudioLanguages()
                if (selected == "?") languages.isEmpty() else selected in languages
            })
        })
    }
}
