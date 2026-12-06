package com.nuvio.app.features.autosync

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import com.nuvio.app.features.audiosync.AudioSyncFallback
import com.nuvio.app.features.audiosync.MpvAudioSyncHost
import com.nuvio.app.features.streams.StreamSubtitle
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Creates the AutoSync coordinator for one libmpv source and disposes it with that source.
 * Pass the libmpv controller through [AutoSyncMpvCoordinator.wrap] before `onControllerReady`.
 */
@Composable
internal fun rememberLibmpvAutoSyncCoordinator(
    scope: CoroutineScope,
    sourceUrl: String,
    sourceHeaders: Map<String, String>,
    externalSubtitles: List<StreamSubtitle>,
    preferredSubtitleLanguage: String?,
    getMpvHost: () -> MpvAudioSyncHost?,
    onSubtitleDelayChanged: (Int) -> Unit,
): AutoSyncMpvCoordinator {
    val context = LocalContext.current
    val latestExternalSubtitles = rememberUpdatedState(externalSubtitles)
    val latestPreferredLanguage = rememberUpdatedState(preferredSubtitleLanguage)
    val latestGetMpvHost = rememberUpdatedState(getMpvHost)
    val latestOnSubtitleDelayChanged = rememberUpdatedState(onSubtitleDelayChanged)
    val coordinator = remember(sourceUrl, sourceHeaders, scope) {
        val subtitleHeaders: (String) -> Map<String, String> = { subtitleUrl ->
            latestExternalSubtitles.value
                .firstOrNull { it.url == subtitleUrl }
                ?.headers?.takeIf { it.isNotEmpty() }
                ?: com.nuvio.app.features.player.SubtitleRepository.addonSubtitles.value
                    .firstOrNull { it.url == subtitleUrl }?.headers
                ?: emptyMap()
        }
        AutoSyncMpvCoordinator(
            scope = scope,
            sourceUrl = sourceUrl,
            sourceHeaders = sourceHeaders,
            getSubtitleHeaders = subtitleHeaders,
            getPreferredLanguage = { latestPreferredLanguage.value },
            resolvePlaybackSubtitle = { url ->
                if (url.startsWith("file:") || url.startsWith("content:") || url.startsWith("/")) url
                else {
                    val addon = com.nuvio.app.features.player.SubtitleRepository.addonSubtitles.value.firstOrNull { it.url == url }
                    val stream = latestExternalSubtitles.value.firstOrNull { it.url == url }
                    com.nuvio.app.features.player.prepareInternetSubtitle(addon ?: com.nuvio.app.features.player.AddonSubtitle(
                        id = url,
                        url = url,
                        language = stream?.language?.takeIf { it.isNotBlank() }
                            ?: latestPreferredLanguage.value?.takeIf { it.isNotBlank() } ?: "und",
                        display = stream?.name?.takeIf { it.isNotBlank() }
                            ?: stream?.language?.takeIf { it.isNotBlank() } ?: "Subtitle",
                        headers = subtitleHeaders(url),
                    ))
                }
            },
            platform = AndroidAutoSyncMpvPlatform(context.applicationContext),
            audioFallbackFactory = {
                latestGetMpvHost.value()?.let { host ->
                    AudioSyncFallback.forMpv(
                        context = context.applicationContext,
                        scope = scope,
                        mpvHost = host,
                        sourceUrl = sourceUrl,
                        sourceHeaders = sourceHeaders,
                        getSubtitleHeaders = subtitleHeaders,
                        onSubtitleDelayChanged = { delayMs -> latestOnSubtitleDelayChanged.value(delayMs) },
                    )
                }
            },
        )
    }
    DisposableEffect(coordinator) {
        onDispose { coordinator.dispose() }
    }
    return coordinator
}

private class AndroidAutoSyncMpvPlatform(private val context: Context) : AutoSyncMpvPlatform {
    override suspend fun writeSubtitleFile(fileName: String, stalePrefix: String, content: String): String? =
        withContext(Dispatchers.IO) {
            val cacheDir = File(context.cacheDir, "subtitles").also { it.mkdirs() }
            val file = File(cacheDir, fileName)
            cacheDir.listFiles { candidate -> candidate.name.startsWith(stalePrefix) && candidate != file }
                ?.forEach { it.delete() }
            file.writeText(content, Charsets.UTF_8)
            file.absolutePath
        }
}
