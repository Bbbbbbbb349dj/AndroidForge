package com.nuvio.app.features.player

import com.nuvio.app.features.autosync.AutoSyncPlayerController
import com.nuvio.app.features.autosync.AutoSyncPreferencesRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal enum class AddonSubtitleAttachment { Selected, Restored, Preferred, Plain }

/** Shared by manual, restored, preferred, forced, and engine-switch subtitle attachment. */
internal fun PlayerScreenRuntime.attachRuntimeAddonSubtitle(
    subtitle: AddonSubtitle,
    mode: AddonSubtitleAttachment = AddonSubtitleAttachment.Plain,
) {
    val controller = playerController ?: return
    val identity = activePlaybackIdentity
    val source = activeSourceUrl
    val selectionKey = subtitle.selectionKey
    val delayRevision = manualSubtitleDelayRevision
    subtitleAttachmentJob?.cancel()
    subtitleAttachmentJob = scope.launch {
        try {
            val local = if (source.isLocalSubtitleUri() && !subtitle.url.isLocalSubtitleUri()) {
                com.nuvio.app.features.downloads.DownloadSubtitles.cacheSelected(source, subtitle)
            } else prepareInternetSubtitle(subtitle)
            if (activePlaybackIdentity == identity && playerController === controller &&
                selectedAddonSubtitleId == selectionKey) {
                if (manualSubtitleDelayRevision == delayRevision && subtitle.delayMs != null) {
                    subtitleDelayMs = subtitle.delayMs
                    controller.setSubtitleDelayMs(subtitle.delayMs)
                }
                val autoSync = controller as? AutoSyncPlayerController
                val internetSyncAllowed = subtitle.addonName?.contains("OpenSubtitles") != true || com.nuvio.app.features.settings.NuvioEnhancedSettingsRepository.uiState.value.autoInternetSubtitleSync
                val runSync = internetSyncAllowed && manualSubtitleDelayRevision == delayRevision && autoSync != null && mode != AddonSubtitleAttachment.Plain &&
                    (mode == AddonSubtitleAttachment.Selected || AutoSyncPreferencesRepository.claimStartupRun(hashCode(), identity))
                if (runSync && autoSync != null) {
                    when (mode) {
                        AddonSubtitleAttachment.Selected -> autoSync.setSubtitleUriWithSelectedAutoSync(local)
                        AddonSubtitleAttachment.Restored -> autoSync.setSubtitleUriWithRestoredAutoSync(local)
                        else -> autoSync.setSubtitleUriWithAutoSync(local)
                    }
                } else controller.setSubtitleUri(local)
                if (mode == AddonSubtitleAttachment.Selected) persistAddonSubtitlePreference(subtitle)
            }
        } catch (cancelled: CancellationException) { throw cancelled
        } catch (_: Exception) {
            if (activePlaybackIdentity == identity && selectedAddonSubtitleId == selectionKey) {
                controller.clearExternalSubtitle()
                selectedAddonSubtitleId = null
                selectedSubtitleIndex = -1
                useCustomSubtitles = false
                com.nuvio.app.core.ui.NuvioToastController.show("Subtitle could not be downloaded or parsed. Select another result or retry.")
            }
        }
    }
}
