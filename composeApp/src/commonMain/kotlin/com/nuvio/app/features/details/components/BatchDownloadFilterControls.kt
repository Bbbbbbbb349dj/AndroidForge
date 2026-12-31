package com.nuvio.app.features.details.components

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nuvio.app.features.downloads.*
import com.nuvio.app.features.streams.StreamItem

@Composable
internal fun BatchDownloadFilterControls(
    filters: BatchDownloadFilters,
    streams: List<StreamItem>,
    onChange: (BatchDownloadFilters) -> Unit,
) {
    val sources = remember(streams) {
        streams.distinctBy { it.batchFilterSourceKey() }
            .map { it.batchFilterSourceKey() to it.batchFilterSourceLabel() }.sortedBy { it.second }
    }
    val languages = remember(streams) { streams.flatMap { it.batchFilterLanguages() }.distinct().sorted() }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) {
                BatchFilterMenu("Source", filters.sourceKey, listOf(null to "All sources") + sources) {
                    onChange(filters.copy(sourceKey = it))
                }
            }
            Box(Modifier.weight(1f)) {
                BatchFilterMenu("Language", filters.languageCode,
                    listOf(null to "All languages") + (languages + listOf("en", "hi", "ja", "gu")).distinct().map { it to batchLanguageName(it) }) {
                    onChange(filters.copy(languageCode = it))
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) {
                BatchFilterMenu("Quality", filters.quality, listOf(null to "Any quality") +
                    listOf("480p", "720p", "1080p", "2160p").map { it to it }) { onChange(filters.copy(quality = it)) }
            }
            Box(Modifier.weight(1f)) {
                BatchFilterMenu("Edition", filters.audioVariant, listOf(null to "Any edition", "SUB" to "Subbed", "DUB" to "Dubbed", "DUAL" to "Dual audio")) {
                    onChange(filters.copy(audioVariant = it))
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) {
                BatchFilterMenu("Codec", filters.codec, listOf(null to "Any", "H264" to "H.264", "HEVC" to "HEVC", "AV1" to "AV1")) {
                    onChange(filters.copy(codec = it))
                }
            }
            Box(Modifier.weight(1f)) {
                BatchFilterMenu("Max size", filters.maximumSizeMb?.toString(), listOf(null to "Any") +
                    listOf(500L, 1000L, 2000L, 5000L).map { it.toString() to "$it MB" }) {
                    onChange(filters.copy(maximumSizeMb = it?.toLongOrNull()))
                }
            }
        }
        BatchFilterMenu("Prioritize", filters.priority, listOf("Best match", "Smallest size", "Highest quality").map { it to it }) {
            onChange(filters.copy(priority = it ?: "Best match"))
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Switch(filters.allowHigherQuality, { onChange(filters.copy(allowHigherQuality = it)) })
            Text("Allow higher quality", Modifier.padding(start = 12.dp))
        }
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        Text("Available offline", style = MaterialTheme.typography.titleMedium)
        Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Switch(filters.saveSubtitles, { onChange(filters.copy(saveSubtitles = it)) })
            Text("Subtitles", Modifier.padding(start = 12.dp))
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Switch(filters.saveSkipMarkers, { onChange(filters.copy(saveSkipMarkers = it)) })
            Text("Intro and credit markers", Modifier.padding(start = 12.dp))
        }
        FilterChip(selected = filters.deviceSuitableOnly,
            onClick = { onChange(filters.copy(deviceSuitableOnly = !filters.deviceSuitableOnly)) },
            label = { Text("Suitable for this device") })
        if (filters.deviceSuitableOnly || filters.languageCode != null) {
            Text("Based on reported codec, HDR and language metadata. Unknown device formats stay visible; unknown languages do not match a selected language.",
                style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun BatchFilterMenu(label: String, value: String?, options: List<Pair<String?, String>>, onSelect: (String?) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val selected = options.firstOrNull { it.first == value }?.second ?: value ?: "All"
    Box {
        Surface(onClick = { expanded = true }, shape = RoundedCornerShape(15.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .55f),
            modifier = Modifier.fillMaxWidth().heightIn(min = 62.dp)) {
            Row(Modifier.padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(selected, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Text("▾", modifier = Modifier.padding(start = 4.dp))
            }
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }, modifier = Modifier.heightIn(max = 320.dp)) {
            options.forEach { (key, title) ->
                DropdownMenuItem(text = { Text(title) }, onClick = { onSelect(key); expanded = false })
            }
        }
    }
}

private fun batchLanguageName(code: String): String = com.nuvio.app.features.streams.sourceLanguageLabel(code)
