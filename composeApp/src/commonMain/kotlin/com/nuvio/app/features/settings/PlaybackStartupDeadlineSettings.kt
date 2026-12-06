package com.nuvio.app.features.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.nuvio.app.features.player.PlaybackDeadlineSettings
import com.nuvio.app.features.player.PlayerSettingsRepository
import com.nuvio.app.features.player.PlayerSettingsUiState

@Composable
internal fun PlaybackStartupDeadlineSettings(isTablet: Boolean, settings: PlayerSettingsUiState) {
    var expanded by remember { mutableStateOf(false) }
    val value = settings.startupDeadlines
    fun update(next: PlaybackDeadlineSettings) = PlayerSettingsRepository.setStartupDeadlines(next)
    SettingsSection(title = "Startup time limits", isTablet = isTablet) {
        SettingsGroup(isTablet = isTablet) {
            SettingsNavigationRow(title = "Stage deadlines", description = "No-progress limits and a ${value.hardCapSeconds}s hard cap",
                isTablet = isTablet, onClick = { expanded = !expanded })
            if (expanded) {
                val rows: List<Triple<String, Int, (Int) -> Unit>> = listOf(
                    Triple("Connect", value.connectSeconds, { update(value.copy(connectSeconds = it)) }),
                    Triple("Media header / validation", value.headerSeconds, { update(value.copy(headerSeconds = it)) }),
                    Triple("Container index", value.indexSeconds, { update(value.copy(indexSeconds = it)) }),
                    Triple("Decoder initialization", value.decoderSeconds, { update(value.copy(decoderSeconds = it)) }),
                    Triple("First frame", value.frameSeconds, { update(value.copy(frameSeconds = it)) }),
                    Triple("Other startup stages", value.otherSeconds, { update(value.copy(otherSeconds = it)) }),
                )
                rows.forEach { (label, seconds, change) ->
                    SettingsGroupDivider(isTablet = isTablet)
                    SettingsSliderRow(title = label, value = seconds, formatValue = { "${it}s" }, valueRange = 5..120,
                        step = 5, isTablet = isTablet, enabled = !settings.externalPlayerEnabled, onValueChange = change)
                }
                SettingsGroupDivider(isTablet = isTablet)
                SettingsSliderRow(title = "Hard startup cap", value = value.hardCapSeconds, formatValue = { "${it}s" },
                    valueRange = 30..300, step = 5, isTablet = isTablet, enabled = !settings.externalPlayerEnabled,
                    onValueChange = { update(value.copy(hardCapSeconds = it)) })
                PlaybackSettingsNote(text = "Real byte/stage progress refreshes idle deadlines, never the hard cap. Applies to the built-in Android engines; external apps own their timeouts.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, isTablet = isTablet)
            }
        }
    }
}
