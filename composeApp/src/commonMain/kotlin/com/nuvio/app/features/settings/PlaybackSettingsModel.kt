package com.nuvio.app.features.settings

import androidx.compose.runtime.collectAsState
import org.jetbrains.compose.resources.stringResource
import com.nuvio.app.features.player.AndroidPlaybackEngine
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.StringResource

internal enum class PlaybackSection(
    val page: SettingsPage,
    val descriptionRes: StringResource,
) {
    Player(SettingsPage.PlaybackPlayer, Res.string.settings_playback_page_player_description),
    StreamSelection(SettingsPage.PlaybackStreamSelection, Res.string.settings_playback_page_stream_selection_description),
    UpNext(SettingsPage.PlaybackUpNext, Res.string.settings_playback_page_up_next_description),
    SkipSegments(SettingsPage.PlaybackSkipSegments, Res.string.settings_playback_page_skip_description),
    Interface(SettingsPage.PlaybackInterface, Res.string.settings_playback_page_interface_description),
    Audio(SettingsPage.PlaybackAudio, Res.string.settings_playback_page_audio_description),
    Subtitles(SettingsPage.PlaybackSubtitles, Res.string.settings_playback_page_subtitles_description),
    Video(SettingsPage.PlaybackVideo, Res.string.settings_playback_page_video_description),
    Buffer(SettingsPage.PlaybackBuffer, Res.string.settings_playback_page_buffer_description),
    P2p(SettingsPage.PlaybackP2p, Res.string.settings_playback_page_p2p_description),
}

internal fun visiblePlaybackSections(
    ios: Boolean,
    engine: AndroidPlaybackEngine,
    p2pVisible: Boolean,
): List<PlaybackSection> = PlaybackSection.entries.filter { section ->
    when (section) {
        PlaybackSection.Buffer -> !ios && engine in setOf(AndroidPlaybackEngine.Auto, AndroidPlaybackEngine.ExoPlayer)
        PlaybackSection.P2p -> p2pVisible
        else -> true
    }
}

/** Route every subsection to its own renderer; the legacy root is not a subsection. */
internal fun androidx.compose.foundation.lazy.LazyListScope.playbackSectionContent(isTablet: Boolean, section: PlaybackSection) {
    item {
        val state = com.nuvio.app.features.player.PlayerSettingsRepository.uiState
        com.nuvio.app.features.player.PlayerSettingsRepository.ensureLoaded()
        val settings = state.collectAsState().value
        when (section) {
            PlaybackSection.Player -> PlaybackPlayerSettings(isTablet, settings)
            PlaybackSection.StreamSelection -> PlaybackStreamSettings(isTablet, settings)
            PlaybackSection.UpNext -> PlaybackUpNextSettings(isTablet, settings)
            PlaybackSection.SkipSegments -> PlaybackSkipSettings(isTablet, settings)
            PlaybackSection.Interface -> PlaybackInterfaceSettings(isTablet, settings)
            PlaybackSection.Audio -> PlaybackAudioSettings(isTablet, settings)
            PlaybackSection.Subtitles -> PlaybackSubtitleSettings(isTablet, settings)
            PlaybackSection.Video -> PlaybackVideoSettings(isTablet, settings)
            PlaybackSection.Buffer -> PlaybackBufferSettings(isTablet, settings)
            PlaybackSection.P2p -> PlaybackP2pSettings(isTablet)
        }
    }
}

internal fun androidx.compose.foundation.lazy.LazyListScope.playbackSettingsOverviewContent(
    isTablet: Boolean,
    onPageClick: (SettingsPage) -> Unit,
) {
    item {
        com.nuvio.app.features.player.PlayerSettingsRepository.ensureLoaded()
        val settings = com.nuvio.app.features.player.PlayerSettingsRepository.uiState.collectAsState().value
        SettingsGroup(isTablet = isTablet) {
            visiblePlaybackSections(com.nuvio.app.isIos, settings.androidPlaybackEngine,
                com.nuvio.app.core.build.AppFeaturePolicy.p2pEnabled).forEachIndexed { index, section ->
                if (index > 0) SettingsGroupDivider(isTablet = isTablet)
                SettingsNavigationRow(
                    title = stringResource(section.page.titleRes),
                    description = stringResource(section.descriptionRes),
                    isTablet = isTablet,
                    onClick = { onPageClick(section.page) },
                )
            }
        }
    }
}

/** Embedded engines only; extension discovery is independent of playback-engine selection. */
internal fun availablePlaybackEngines(): List<AndroidPlaybackEngine> =
    listOf(AndroidPlaybackEngine.Auto, AndroidPlaybackEngine.ExoPlayer, AndroidPlaybackEngine.VLC)
