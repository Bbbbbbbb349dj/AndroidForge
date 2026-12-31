package com.nuvio.app.features.settings

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.ui.unit.dp
import com.nuvio.app.features.downloads.DownloadConcurrencyLimit
import kotlin.math.roundToInt
import androidx.compose.ui.Modifier
import com.nuvio.app.core.ui.NuvioScreen
import com.nuvio.app.core.ui.NuvioScreenHeader
import com.nuvio.app.core.ui.PlatformBackHandler
import com.nuvio.app.features.downloads.DownloadsSettingsRepository
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.compose_settings_root_downloads_title
import org.jetbrains.compose.resources.stringResource

@Composable
fun DownloadsSettingsScreen(
    onBack: () -> Unit,
) {
    DownloadsSettingsRepository.ensureLoaded()

    PlatformBackHandler(enabled = true, onBack = onBack)

    NuvioScreen(
        modifier = Modifier.fillMaxSize(),
    ) {
        stickyHeader {
            NuvioScreenHeader(
                title = stringResource(Res.string.compose_settings_root_downloads_title),
                onBack = onBack,
            )
        }
        item {
            val settings = DownloadsSettingsRepository
            val limits = settings.concurrencyLimits.collectAsState().value
            val count = limits.getValue(DownloadConcurrencyLimit.TotalDownloads).coerceIn(1, 10)
            val connections = settings.connections.collectAsState().value
            Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                Text("Parallel downloads · $count")
                Slider(value = count.toFloat(), valueRange = 1f..10f, steps = 8,
                    onValueChange = { settings.setConcurrencyLimit(DownloadConcurrencyLimit.TotalDownloads, it.roundToInt()) })
                Text("Connections per download · $connections")
                Slider(value = connections.toFloat(), valueRange = 1f..10f, steps = 8,
                    onValueChange = { settings.setConnections(it.roundToInt()) })
                Text("Up to 20 transfer lanes shared. New downloads also respect the per-show limit of " +
                    limits.getValue(DownloadConcurrencyLimit.EpisodesPerShow).coerceAtMost(10) + ".")
            }
        }
        downloadsSettingsContent(isTablet = false)
    }
}
