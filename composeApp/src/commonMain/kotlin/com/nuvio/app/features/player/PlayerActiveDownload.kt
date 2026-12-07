package com.nuvio.app.features.player

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.runtime.*
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.features.downloads.*
import com.nuvio.app.features.streams.*

internal val LocalActiveDownloadAction = staticCompositionLocalOf<PlayerControlAction?> { null }

@Composable
internal fun PlayerScreenRuntime.activeDownloadAction(): PlayerControlAction {
    DownloadsRepository.ensureLoaded()
    val downloads by DownloadsRepository.uiState.collectAsState()
    val url = activePlaybackSourceUrl ?: activeSourceUrl
    val local = url.isLocalSubtitleUri()
    val existing = downloads.items.firstOrNull { it.videoId == activeVideoId && it.parentMetaId == parentMetaId && it.sourceUrl == url }
    val label = if (local) "Local file" else when (existing?.status) {
        DownloadStatus.Queued -> "Queued"
        DownloadStatus.Downloading -> "Downloading"
        DownloadStatus.Paused -> "Paused"
        DownloadStatus.Completed -> "Downloaded"
        DownloadStatus.Failed -> "Retry"
        null -> "Download"
    }
    return PlayerControlAction(label, {
        when {
            local -> NuvioToastController.show("This video is already a local file.")
            existing?.status == DownloadStatus.Downloading -> { DownloadsRepository.pauseDownload(existing.id) }
            existing?.status == DownloadStatus.Paused || existing?.status == DownloadStatus.Failed -> { DownloadsRepository.resumeDownload(requireNotNull(existing).id) }
            existing != null -> NuvioToastController.show(if (existing.isPlayable) "Already downloaded. Open Downloads to play offline." else "Already queued in Downloads.")
            else -> {
                val previous = activeStream
                val hints = previous?.behaviorHints ?: StreamBehaviorHints()
                val stream = (previous ?: StreamItem(addonName = activeProviderName, addonId = activeProviderAddonId.orEmpty())).copy(
                    url = url, infoHash = null, externalUrl = null, clientResolve = null,
                    name = activeStreamTitle, description = activeStreamSubtitle, streamType = activeStreamType,
                    addonName = activeProviderName, addonId = activeProviderAddonId.orEmpty(),
                    behaviorHints = hints.copy(subtitleIdentity = internetMediaIdentity(), filename = activeSourceFilename ?: hints.filename,
                        audioUrl = activeSourceAudioUrl,
                        selectedVideoRepresentation = selectedPlayerQualityId?.takeIf { it.startsWith("native:") }?.substringAfterLast(':')?.takeIf { it.isNotBlank() },
                        selectedVideoHeight = playbackSnapshot.videoHeight.takeIf { it > 0 },
                        selectedAudioLanguage = audioTracks.firstOrNull { it.index == selectedAudioIndex }?.language,
                        proxyHeaders = StreamProxyHeaders(request = activeSourceHeaders, response = activeSourceResponseHeaders)),
                    externalSubtitles = (externalSubtitles + listOfNotNull(selectedAddonSubtitle?.let {
                        StreamSubtitle(it.url, it.language, it.label ?: it.display, it.headers, it.addonName ?: "Selected subtitle", subtitleDelayMs)
                    })).distinctBy { it.url to it.headers },
                )
                val result = DownloadsRepository.enqueueFromStream(contentType ?: parentMetaType,
                    activeVideoId ?: parentMetaId, parentMetaId, parentMetaType, title, activeLogo, poster, background,
                    activeSeasonNumber, activeEpisodeNumber, activeEpisodeTitle, activeEpisodeThumbnail, stream,
                    showMeta = metaUiState.meta ?: playerMeta)
                NuvioToastController.show(result.toastMessage())
            }
        }
    }, icon = Icons.Rounded.Download)
}
