package com.nuvio.app.features.streams

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext

internal fun StreamItem.reportedAudioLanguages(): Set<String> =
    audioFilterTags

@Composable
internal fun SourceAudioFilter(state: StreamsUiState): StreamsUiState {
    val settings by SmartStreamSettingsRepository.state.collectAsState()
    val selected = settings.sourceLanguage
    // Provider responses may contain thousands of streams. Keep tag scans and
    // filtering off the composition thread, and never show another title's
    // previous results while the new results are being calculated.
    data class FilterResult(
        val input: List<AddonStreamGroup>,
        val selection: String,
        val options: List<String>,
        val filtered: List<AddonStreamGroup>,
    )
    var result by remember { mutableStateOf<FilterResult?>(null) }
    var expanded by remember { mutableStateOf(false) }
    LaunchedEffect(state.groups, selected, expanded) {
        if (selected.isEmpty() && !expanded) return@LaunchedEffect
        if (result?.let { it.input == state.groups && it.selection == selected } == true) return@LaunchedEffect
        val input = state.groups
        result = withContext(Dispatchers.Default) {
            val tags = linkedSetOf<String>()
            val context = currentCoroutineContext()
            val filtered = input.map { group ->
                context.ensureActive()
                val matching = group.streams.filter { stream ->
                    context.ensureActive()
                    val languages = stream.reportedAudioLanguages()
                    tags.addAll(languages)
                    selected.isEmpty() || selected in languages
                }
                group.copy(streams = matching)
            }
            FilterResult(input, selected, tags.sorted(), filtered)
        }
    }
    val current = result?.takeIf { it.input == state.groups && it.selection == selected }
    val options = current?.options.orEmpty()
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
    return if (selected.isEmpty()) state else state.copy(
        groups = current?.filtered ?: emptyList(),
        isAnyLoading = state.isAnyLoading || current == null,
    )
}
