@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

@file:Suppress("DEPRECATION") // LocalClipboardManager is the clipboard API exposed by this Compose dependency.

package com.nuvio.app.features.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.People
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.build.AppFeaturePolicy
import com.nuvio.app.core.build.TrailerPlaybackMode
import com.nuvio.app.core.diagnostics.CrashDiagnostics
import com.nuvio.app.core.diagnostics.Observability
import com.nuvio.app.core.diagnostics.RecordingMode
import com.nuvio.app.core.diagnostics.DiagnosticCategory
import com.nuvio.app.core.diagnostics.InvestigationPreset
import com.nuvio.app.core.diagnostics.InvestigationVerbosity
import com.nuvio.app.core.diagnostics.InvestigationIncident
import com.nuvio.app.features.livetv.LiveTvRepository
import com.nuvio.app.core.sync.ProfileSettingsSync
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.core.ui.nuvioKeyboardFocusIndicator
import com.nuvio.app.features.details.MetaScreenSettingsRepository
import com.nuvio.app.features.details.MetaEpisodeCardStyle
import com.nuvio.app.features.downloads.DownloadsExternalFolderPlatform
import com.nuvio.app.features.home.HomeCatalogSettingsRepository
import com.nuvio.app.features.home.RecommendationPreferencesStore
import com.nuvio.app.features.home.RecommendationFeedback
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.player.AndroidPlaybackEngine
import com.nuvio.app.features.player.PlayerSettingsRepository
import com.nuvio.app.isIos
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.*
import nuvio.composeapp.generated.resources.settings_advanced_doh_description
import nuvio.composeapp.generated.resources.settings_advanced_doh_selected
import nuvio.composeapp.generated.resources.settings_advanced_hero_auto_scroll
import nuvio.composeapp.generated.resources.settings_advanced_hero_auto_scroll_description
import nuvio.composeapp.generated.resources.settings_advanced_hero_motion_preview
import nuvio.composeapp.generated.resources.settings_advanced_hero_motion_preview_description
import nuvio.composeapp.generated.resources.settings_meta_show_episode_ratings
import nuvio.composeapp.generated.resources.settings_meta_show_episode_ratings_description
import nuvio.composeapp.generated.resources.settings_nuvio_enhanced_title
import org.jetbrains.compose.resources.stringResource

internal const val NuvioEnhancedDiscordUrl = "https://discord.gg/at8xffxuRU"

private enum class EnhancedSettingsCategory {
    New,
    All,
    Core,
    Home,
    Player,
    System,
}

internal fun LazyListScope.nuvioEnhancedSettingsContent(
    isTablet: Boolean,
) {
    item {
        NuvioEnhancedSettingsPageContent(isTablet = isTablet)
    }
}

@Composable
private fun NuvioEnhancedSettingsPageContent(
    isTablet: Boolean,
) {
    val settings by remember {
        NuvioEnhancedSettingsRepository.ensureLoaded()
        NuvioEnhancedSettingsRepository.uiState
    }.collectAsStateWithLifecycle()
    val homeSettings by remember {
        HomeCatalogSettingsRepository.snapshot()
        HomeCatalogSettingsRepository.uiState
    }.collectAsStateWithLifecycle()
    val liveTvUiState by remember {
        LiveTvRepository.ensureLoaded()
        LiveTvRepository.uiState
    }.collectAsStateWithLifecycle()
    val detailSettings by remember {
        MetaScreenSettingsRepository.ensureLoaded()
        MetaScreenSettingsRepository.uiState
    }.collectAsStateWithLifecycle()
    val playerSettings by remember {
        PlayerSettingsRepository.ensureLoaded()
        PlayerSettingsRepository.uiState
    }.collectAsStateWithLifecycle()
    val externalFolderState by DownloadsExternalFolderPlatform.state.collectAsStateWithLifecycle()
    val lastCrashReport by remember {
        CrashDiagnostics.lastReport
    }.collectAsStateWithLifecycle()
    val diagnosticMode by Observability.mode.collectAsStateWithLifecycle()
    val diagnosticSession by Observability.sessionActive.collectAsStateWithLifecycle()
    var diagnosticsBusy by remember { mutableStateOf(false) }
    var diagnosticChecks by remember { mutableStateOf<String?>(null) }
    val clipboardManager = LocalClipboardManager.current
    val uriHandler = LocalUriHandler.current
    var backupPayload by remember { mutableStateOf<String?>(null) }
    var showImportDialog by remember { mutableStateOf(false) }
    var importPayload by remember { mutableStateOf("") }
    var importError by remember { mutableStateOf<String?>(null) }
    val appIconScope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        AppIconRepository.ensureLoaded()
    }
    val appIconState by AppIconRepository.state.collectAsStateWithLifecycle()
    var showAppIconPicker by remember { mutableStateOf(false) }
    val hasNewFeatures = settings.isNew(NuvioEnhancedFeature.NextEpisodeButton) ||
        settings.isNew(NuvioEnhancedFeature.PlayerTimeOverlay) ||
        settings.isNew(NuvioEnhancedFeature.PersistentEpisodeShuffle) ||
        settings.isNew(NuvioEnhancedFeature.LiveTvControls) ||
        settings.isNew(NuvioEnhancedFeature.VolumeBoost)
    // Opening settings must show settings, not a transient "New" subset.
    var selectedCategory by rememberSaveable { mutableStateOf(EnhancedSettingsCategory.All) }
    val backupImportedMessage = stringResource(Res.string.nuvio_enhanced_toast_backup_imported)
    val invalidBackupPayloadMessage = stringResource(Res.string.nuvio_enhanced_toast_invalid_backup)
    val backupFileReadyMessage = stringResource(Res.string.nuvio_enhanced_toast_backup_ready)
    val backupExportFailedMessage = stringResource(Res.string.nuvio_enhanced_toast_backup_export_failed)
    val backupImportFailedMessage = stringResource(Res.string.nuvio_enhanced_toast_backup_import_failed)
    val backupCopiedMessage = stringResource(Res.string.nuvio_enhanced_toast_backup_copied)
    val crashCopiedMessage = stringResource(Res.string.nuvio_enhanced_toast_crash_copied)
    val diagnosticsCopiedMessage = stringResource(Res.string.nuvio_enhanced_toast_diagnostics_copied)
    val externalFolderFailedMessage = stringResource(Res.string.nuvio_enhanced_external_folder_failed)
    val homeHeroVideoPreviewSupported = AppFeaturePolicy.heroTrailerPlaybackSupported &&
        AppFeaturePolicy.trailerPlaybackMode == TrailerPlaybackMode.IN_APP
    val heroVisualControlsEnabled = !settings.originalNuvioHeroBannerEnabled
    val detailHeroTrailerPlaybackSupported = AppFeaturePolicy.heroTrailerPlaybackSupported &&
        AppFeaturePolicy.trailerPlaybackMode == TrailerPlaybackMode.IN_APP

    LaunchedEffect(hasNewFeatures, selectedCategory) {
        if (!hasNewFeatures && selectedCategory == EnhancedSettingsCategory.New) {
            selectedCategory = EnhancedSettingsCategory.Player
        }
    }

    fun isNew(feature: NuvioEnhancedFeature): Boolean = settings.isNew(feature)
    fun markSeen(feature: NuvioEnhancedFeature) {
        NuvioEnhancedSettingsRepository.markFeatureSeen(feature)
    }
    fun importBackupPayload(payload: String) {
        ProfileSettingsSync.importBackupJson(payload)
            .onSuccess {
                NuvioToastController.show(backupImportedMessage)
                showImportDialog = false
                importPayload = ""
                importError = null
            }
            .onFailure { error ->
                importError = error.message ?: invalidBackupPayloadMessage
                NuvioToastController.show(importError ?: invalidBackupPayloadMessage)
            }
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.nuvio.spacing.listGap),
    ) {
        SettingsSection(
            title = stringResource(Res.string.settings_nuvio_enhanced_title),
            isTablet = isTablet,
        ) {
            EnhancedIntroCard(
                isTablet = isTablet,
                hasNewFeatures = settings.hasNewFeatures,
                onMarkAllSeen = NuvioEnhancedSettingsRepository::markAllFeaturesSeen,
            )
        }

        EnhancedSettingsCategoryBar(
            selected = selectedCategory,
            hasNewFeatures = hasNewFeatures,
            onSelected = { selectedCategory = it },
        )

        if (selectedCategory == EnhancedSettingsCategory.All ||
            selectedCategory == EnhancedSettingsCategory.Core
        ) {
        SettingsSection(
            title = stringResource(Res.string.nuvio_enhanced_section_nuvio_experience),
            isTablet = isTablet,
        ) {
            SettingsGroup(isTablet = isTablet) {
                SettingsSwitchRow(
                    title = stringResource(Res.string.nuvio_enhanced_home_features_title),
                    description = stringResource(Res.string.nuvio_enhanced_home_features_desc),
                    checked = settings.enhancedHomeFeaturesEnabled,
                    isTablet = isTablet,
                    highlighted = isNew(NuvioEnhancedFeature.HomeExperienceControls),
                    onCheckedChange = {
                        markSeen(NuvioEnhancedFeature.HomeExperienceControls)
                        NuvioEnhancedSettingsRepository.setEnhancedHomeFeaturesEnabled(it)
                    },
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsSwitchRow(
                    title = stringResource(Res.string.nuvio_enhanced_concierge_title),
                    description = stringResource(Res.string.nuvio_enhanced_concierge_desc),
                    checked = settings.nuvioConciergeEnabled,
                    enabled = settings.enhancedHomeFeaturesEnabled,
                    isTablet = isTablet,
                    highlighted = isNew(NuvioEnhancedFeature.HomeExperienceControls),
                    onCheckedChange = {
                        markSeen(NuvioEnhancedFeature.HomeExperienceControls)
                        NuvioEnhancedSettingsRepository.setNuvioConciergeEnabled(it)
                    },
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsSwitchRow(
                    title = stringResource(Res.string.nuvio_enhanced_smart_resume_title),
                    description = stringResource(Res.string.nuvio_enhanced_smart_resume_desc),
                    checked = settings.smartResumeEnabled,
                    enabled = settings.enhancedHomeFeaturesEnabled && settings.nuvioConciergeEnabled,
                    isTablet = isTablet,
                    highlighted = isNew(NuvioEnhancedFeature.SmartResume2),
                    onCheckedChange = {
                        markSeen(NuvioEnhancedFeature.SmartResume2)
                        NuvioEnhancedSettingsRepository.setSmartResumeEnabled(it)
                    },
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsSwitchRow(
                    title = stringResource(Res.string.settings_continue_watching_ready_badge_title),
                    description = stringResource(Res.string.settings_continue_watching_ready_badge_description),
                    checked = settings.showContinueWatchingReadyBadge,
                    isTablet = isTablet,
                    highlighted = isNew(NuvioEnhancedFeature.HomeExperienceControls),
                    onCheckedChange = {
                        markSeen(NuvioEnhancedFeature.HomeExperienceControls)
                        NuvioEnhancedSettingsRepository.setShowContinueWatchingReadyBadge(it)
                    },
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsSwitchRow(
                    title = stringResource(Res.string.nuvio_enhanced_release_signals_title),
                    description = stringResource(Res.string.nuvio_enhanced_release_signals_desc),
                    checked = settings.releaseRadarHomeSignalsEnabled,
                    enabled = settings.enhancedHomeFeaturesEnabled && settings.nuvioConciergeEnabled,
                    isTablet = isTablet,
                    highlighted = isNew(NuvioEnhancedFeature.HomeExperienceControls),
                    onCheckedChange = {
                        markSeen(NuvioEnhancedFeature.HomeExperienceControls)
                        NuvioEnhancedSettingsRepository.setReleaseRadarHomeSignalsEnabled(it)
                    },
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsSwitchRow(
                    title = stringResource(Res.string.nuvio_enhanced_profile_stats_title),
                    description = stringResource(Res.string.nuvio_enhanced_profile_stats_desc),
                    checked = settings.profileStatsEnabled,
                    enabled = settings.enhancedHomeFeaturesEnabled && settings.nuvioConciergeEnabled,
                    isTablet = isTablet,
                    highlighted = isNew(NuvioEnhancedFeature.HomeExperienceControls),
                    onCheckedChange = {
                        markSeen(NuvioEnhancedFeature.HomeExperienceControls)
                        NuvioEnhancedSettingsRepository.setProfileStatsEnabled(it)
                    },
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsSwitchRow(
                    title = "Separate CloudStream catalogs",
                    description = "Open extension catalogs on their own screen from Home instead of appending them to Home.",
                    checked = settings.cloudStreamCatalogSeparateScreen,
                    isTablet = isTablet,
                    onCheckedChange = NuvioEnhancedSettingsRepository::setCloudStreamCatalogSeparateScreen,
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsSwitchRow(
                    title = "CloudStream Columns Grid Layout",
                    description = "Display CloudStream extension discovery catalogs in a multi-column poster grid instead of horizontal rows",
                    checked = settings.cloudStreamHomeLayout == CloudStreamHomeLayout.COLUMNS,
                    isTablet = isTablet,
                    onCheckedChange = { useColumns ->
                        NuvioEnhancedSettingsRepository.setCloudStreamHomeLayout(
                            if (useColumns) CloudStreamHomeLayout.COLUMNS else CloudStreamHomeLayout.ROWS,
                        )
                    },
                )
            }
        }

        SettingsSection(
            title = stringResource(Res.string.nuvio_enhanced_section_premium_labs),
            isTablet = isTablet,
        ) {
            SettingsGroup(isTablet = isTablet) {
                SettingsSwitchRow(
                    title = "Personalized recommendations",
                    description = "Learn from this profile's viewing history and feedback. Show personalized poster rows on Home.",
                    checked = settings.smartShelvesEnabled,
                    enabled = settings.enhancedHomeFeaturesEnabled && !settings.quietHomeModeEnabled,
                    isTablet = isTablet,
                    highlighted = isNew(NuvioEnhancedFeature.SmartShelfComposer),
                    onCheckedChange = {
                        markSeen(NuvioEnhancedFeature.SmartShelfComposer)
                        NuvioEnhancedSettingsRepository.setSmartShelvesEnabled(it)
                    },
                )
                SettingsGroupDivider(isTablet = isTablet)
                RecommendationPreferenceRows(isTablet)
                SettingsGroupDivider(isTablet = isTablet)
                SettingsSwitchRow(
                    title = stringResource(Res.string.nuvio_enhanced_release_digest_title),
                    description = stringResource(Res.string.nuvio_enhanced_release_digest_desc),
                    checked = settings.releaseRadarDigestEnabled,
                    enabled = settings.enhancedHomeFeaturesEnabled,
                    isTablet = isTablet,
                    highlighted = isNew(NuvioEnhancedFeature.ReleaseRadarDigest),
                    onCheckedChange = {
                        markSeen(NuvioEnhancedFeature.ReleaseRadarDigest)
                        NuvioEnhancedSettingsRepository.setReleaseRadarDigestEnabled(it)
                    },
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsSwitchRow(
                    title = stringResource(Res.string.nuvio_enhanced_quiet_home_title),
                    description = stringResource(Res.string.nuvio_enhanced_quiet_home_desc),
                    checked = settings.quietHomeModeEnabled,
                    enabled = settings.enhancedHomeFeaturesEnabled,
                    isTablet = isTablet,
                    highlighted = isNew(NuvioEnhancedFeature.QuietHomeMode),
                    onCheckedChange = {
                        markSeen(NuvioEnhancedFeature.QuietHomeMode)
                        NuvioEnhancedSettingsRepository.setQuietHomeModeEnabled(it)
                    },
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsSwitchRow(
                    title = stringResource(Res.string.nuvio_enhanced_library_health_title),
                    description = stringResource(Res.string.nuvio_enhanced_library_health_desc),
                    checked = settings.libraryHealthEnabled,
                    enabled = settings.enhancedHomeFeaturesEnabled,
                    isTablet = isTablet,
                    highlighted = isNew(NuvioEnhancedFeature.LibraryHealth),
                    onCheckedChange = {
                        markSeen(NuvioEnhancedFeature.LibraryHealth)
                        NuvioEnhancedSettingsRepository.setLibraryHealthEnabled(it)
                    },
                )
            }
        }

        }

        if (selectedCategory == EnhancedSettingsCategory.New ||
            selectedCategory == EnhancedSettingsCategory.All ||
            selectedCategory == EnhancedSettingsCategory.Home
        ) {
        SettingsSection(
            title = stringResource(Res.string.nuvio_enhanced_section_hero_experience),
            isTablet = isTablet,
        ) {
            SettingsGroup(isTablet = isTablet) {
                SettingsSwitchRow(
                    title = stringResource(Res.string.nuvio_enhanced_original_hero_title),
                    description = stringResource(Res.string.nuvio_enhanced_original_hero_desc),
                    checked = settings.originalNuvioHeroBannerEnabled,
                    isTablet = isTablet,
                    highlighted = isNew(NuvioEnhancedFeature.HeroControlsV2),
                    onCheckedChange = {
                        markSeen(NuvioEnhancedFeature.HeroControlsV2)
                        NuvioEnhancedSettingsRepository.setOriginalNuvioHeroBannerEnabled(it)
                    },
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsSwitchRow(
                    title = stringResource(Res.string.nuvio_enhanced_hero_details_button_title),
                    description = stringResource(Res.string.nuvio_enhanced_hero_details_button_desc),
                    checked = settings.showHeroDetailsButton,
                    enabled = heroVisualControlsEnabled,
                    isTablet = isTablet,
                    highlighted = isNew(NuvioEnhancedFeature.HeroControlsV2),
                    onCheckedChange = {
                        markSeen(NuvioEnhancedFeature.HeroControlsV2)
                        NuvioEnhancedSettingsRepository.setShowHeroDetailsButton(it)
                    },
                )
                SettingsGroupDivider(isTablet = isTablet)
                EnhancedChoiceRow(
                    title = stringResource(Res.string.nuvio_enhanced_hero_display_title),
                    description = stringResource(Res.string.nuvio_enhanced_hero_display_desc),
                    selected = settings.heroDisplayMode,
                    options = listOf(
                        EnhancedChoiceOption(
                            NuvioHeroDisplayMode.Cinematic,
                            stringResource(Res.string.nuvio_enhanced_hero_mode_cinematic),
                        ),
                        EnhancedChoiceOption(
                            NuvioHeroDisplayMode.Balanced,
                            stringResource(Res.string.nuvio_enhanced_hero_mode_balanced),
                        ),
                        EnhancedChoiceOption(
                            NuvioHeroDisplayMode.InfoRich,
                            stringResource(Res.string.nuvio_enhanced_hero_mode_info_rich),
                        ),
                    ),
                    isTablet = isTablet,
                    enabled = heroVisualControlsEnabled,
                    highlighted = isNew(NuvioEnhancedFeature.HeroExperienceControls),
                    onSelected = {
                        markSeen(NuvioEnhancedFeature.HeroExperienceControls)
                        NuvioEnhancedSettingsRepository.setHeroDisplayMode(it)
                    },
                )
                SettingsGroupDivider(isTablet = isTablet)
                EnhancedChoiceRow(
                    title = stringResource(Res.string.nuvio_enhanced_hero_artwork_title),
                    description = stringResource(Res.string.nuvio_enhanced_hero_artwork_desc),
                    selected = settings.heroArtworkSource,
                    options = listOf(
                        EnhancedChoiceOption(
                            NuvioHeroArtworkSource.Backdrop,
                            stringResource(Res.string.nuvio_enhanced_hero_artwork_backdrop),
                        ),
                        EnhancedChoiceOption(
                            NuvioHeroArtworkSource.Poster,
                            stringResource(Res.string.nuvio_enhanced_hero_artwork_poster),
                        ),
                    ),
                    isTablet = isTablet,
                    enabled = heroVisualControlsEnabled,
                    highlighted = isNew(NuvioEnhancedFeature.HeroExperienceControls),
                    onSelected = {
                        markSeen(NuvioEnhancedFeature.HeroExperienceControls)
                        NuvioEnhancedSettingsRepository.setHeroArtworkSource(it)
                    },
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsSwitchRow(
                    title = stringResource(Res.string.nuvio_enhanced_poster_hero_title),
                    description = stringResource(Res.string.nuvio_enhanced_poster_hero_desc),
                    checked = settings.posterArtHeroEnabled,
                    enabled = heroVisualControlsEnabled,
                    isTablet = isTablet,
                    highlighted = isNew(NuvioEnhancedFeature.HeroExperienceControls),
                    onCheckedChange = {
                        markSeen(NuvioEnhancedFeature.HeroExperienceControls)
                        NuvioEnhancedSettingsRepository.setPosterArtHeroEnabled(it)
                    },
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsSwitchRow(
                    title = stringResource(Res.string.nuvio_enhanced_showcase_hero_title),
                    description = stringResource(Res.string.nuvio_enhanced_showcase_hero_desc),
                    checked = settings.streamingShowcaseHeroEnabled,
                    enabled = heroVisualControlsEnabled,
                    isTablet = isTablet,
                    highlighted = isNew(NuvioEnhancedFeature.HeroExperienceControls),
                    onCheckedChange = {
                        markSeen(NuvioEnhancedFeature.HeroExperienceControls)
                        NuvioEnhancedSettingsRepository.setStreamingShowcaseHeroEnabled(it)
                    },
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsSwitchRow(
                    title = stringResource(Res.string.nuvio_enhanced_showcase_video_preview_title),
                    description = stringResource(Res.string.nuvio_enhanced_showcase_video_preview_desc),
                    checked = settings.streamingShowcaseVideoPreviewEnabled,
                    enabled = heroVisualControlsEnabled &&
                        settings.streamingShowcaseHeroEnabled && homeHeroVideoPreviewSupported,
                    isTablet = isTablet,
                    highlighted = isNew(NuvioEnhancedFeature.HeroExperienceControls),
                    onCheckedChange = {
                        markSeen(NuvioEnhancedFeature.HeroExperienceControls)
                        NuvioEnhancedSettingsRepository.setStreamingShowcaseVideoPreviewEnabled(it)
                    },
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsSwitchRow(
                    title = stringResource(Res.string.nuvio_enhanced_showcase_video_preview_sound_title),
                    description = stringResource(Res.string.nuvio_enhanced_showcase_video_preview_sound_desc),
                    checked = settings.streamingShowcaseVideoPreviewSoundEnabled,
                    enabled = heroVisualControlsEnabled &&
                        settings.streamingShowcaseHeroEnabled &&
                        settings.streamingShowcaseVideoPreviewEnabled &&
                        homeHeroVideoPreviewSupported,
                    isTablet = isTablet,
                    highlighted = isNew(NuvioEnhancedFeature.HeroExperienceControls),
                    onCheckedChange = {
                        markSeen(NuvioEnhancedFeature.HeroExperienceControls)
                        NuvioEnhancedSettingsRepository.setStreamingShowcaseVideoPreviewSoundEnabled(it)
                    },
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsSwitchRow(
                    title = stringResource(Res.string.nuvio_enhanced_compact_hero_title),
                    description = stringResource(Res.string.nuvio_enhanced_compact_hero_desc),
                    checked = settings.compactHeroMetadata,
                    enabled = heroVisualControlsEnabled,
                    isTablet = isTablet,
                    highlighted = isNew(NuvioEnhancedFeature.HeroExperienceControls),
                    onCheckedChange = {
                        markSeen(NuvioEnhancedFeature.HeroExperienceControls)
                        NuvioEnhancedSettingsRepository.setCompactHeroMetadata(it)
                    },
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsSwitchRow(
                    title = stringResource(Res.string.nuvio_enhanced_hero_ratings_title),
                    description = stringResource(Res.string.nuvio_enhanced_hero_ratings_desc),
                    checked = settings.showHeroRatings,
                    enabled = heroVisualControlsEnabled,
                    isTablet = isTablet,
                    highlighted = isNew(NuvioEnhancedFeature.HeroExperienceControls),
                    onCheckedChange = {
                        markSeen(NuvioEnhancedFeature.HeroExperienceControls)
                        NuvioEnhancedSettingsRepository.setShowHeroRatings(it)
                    },
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsSwitchRow(
                    title = stringResource(Res.string.nuvio_enhanced_ratings_above_metadata_title),
                    description = stringResource(Res.string.nuvio_enhanced_ratings_above_metadata_desc),
                    checked = settings.ratingsAboveMetadata,
                    enabled = heroVisualControlsEnabled && settings.showHeroRatings,
                    isTablet = isTablet,
                    highlighted = isNew(NuvioEnhancedFeature.HeroControlsV2),
                    onCheckedChange = {
                        markSeen(NuvioEnhancedFeature.HeroControlsV2)
                        NuvioEnhancedSettingsRepository.setRatingsAboveMetadata(it)
                    },
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsSwitchRow(
                    title = stringResource(Res.string.nuvio_enhanced_hero_overview_title),
                    description = stringResource(Res.string.nuvio_enhanced_hero_overview_desc),
                    checked = settings.showHeroOverview,
                    enabled = heroVisualControlsEnabled,
                    isTablet = isTablet,
                    highlighted = isNew(NuvioEnhancedFeature.HeroExperienceControls),
                    onCheckedChange = {
                        markSeen(NuvioEnhancedFeature.HeroExperienceControls)
                        NuvioEnhancedSettingsRepository.setShowHeroOverview(it)
                    },
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsSwitchRow(
                    title = stringResource(Res.string.nuvio_enhanced_hero_refresh_haptics_title),
                    description = stringResource(Res.string.nuvio_enhanced_hero_refresh_haptics_desc),
                    checked = settings.heroRefreshHapticsEnabled,
                    isTablet = isTablet,
                    highlighted = isNew(NuvioEnhancedFeature.HeroExperienceControls),
                    onCheckedChange = {
                        markSeen(NuvioEnhancedFeature.HeroExperienceControls)
                        NuvioEnhancedSettingsRepository.setHeroRefreshHapticsEnabled(it)
                    },
                )
            }
        }

        SettingsSection(
            title = stringResource(Res.string.nuvio_enhanced_detail_presentation_title),
                isTablet = isTablet,
            ) {
                SettingsGroup(isTablet = isTablet) {
                    EnhancedChoiceRow(
                        title = stringResource(Res.string.nuvio_enhanced_episode_cards_layout_title),
                        description = stringResource(Res.string.nuvio_enhanced_episode_cards_layout_desc),
                        selected = detailSettings.episodeCardStyle,
                        options = listOf(
                            EnhancedChoiceOption(
                                MetaEpisodeCardStyle.Horizontal,
                                stringResource(Res.string.settings_meta_episode_style_horizontal),
                            ),
                            EnhancedChoiceOption(
                                MetaEpisodeCardStyle.List,
                                stringResource(Res.string.nuvio_enhanced_episode_cards_layout_compact_list),
                            ),
                        ),
                        isTablet = isTablet,
                        highlighted = isNew(NuvioEnhancedFeature.DetailPresentationControlsV2),
                        onSelected = {
                            markSeen(NuvioEnhancedFeature.DetailPresentationControlsV2)
                            MetaScreenSettingsRepository.setEpisodeCardStyle(it)
                        },
                    )
                    SettingsGroupDivider(isTablet = isTablet)
                    SettingsSwitchRow(
                        title = stringResource(Res.string.nuvio_enhanced_show_download_button_title),
                        description = stringResource(Res.string.nuvio_enhanced_show_download_button_desc),
                        checked = detailSettings.showDownloadAction,
                        isTablet = isTablet,
                        highlighted = isNew(NuvioEnhancedFeature.DetailPresentationControlsV2),
                        onCheckedChange = {
                            markSeen(NuvioEnhancedFeature.DetailPresentationControlsV2)
                            MetaScreenSettingsRepository.setShowDownloadAction(it)
                        },
                    )
                }
            }

        SettingsSection(
            title = stringResource(Res.string.nuvio_enhanced_section_release_radar),
            isTablet = isTablet,
        ) {
            SettingsGroup(isTablet = isTablet) {
                SettingsSwitchRow(
                    title = stringResource(Res.string.nuvio_enhanced_library_only_radar_title),
                    description = stringResource(Res.string.nuvio_enhanced_library_only_radar_desc),
                    checked = settings.releaseRadarLibraryOnly,
                    isTablet = isTablet,
                    highlighted = isNew(NuvioEnhancedFeature.ReleaseRadarFilters),
                    onCheckedChange = {
                        markSeen(NuvioEnhancedFeature.ReleaseRadarFilters)
                        NuvioEnhancedSettingsRepository.setReleaseRadarLibraryOnly(it)
                    },
                )
                SettingsGroupDivider(isTablet = isTablet)
                EnhancedChoiceRow(
                    title = stringResource(Res.string.nuvio_enhanced_radar_window_title),
                    description = stringResource(Res.string.nuvio_enhanced_radar_window_desc),
                    selected = settings.releaseRadarWindowDays,
                    options = listOf(
                        EnhancedChoiceOption(7, stringResource(Res.string.nuvio_enhanced_radar_window_7_days)),
                        EnhancedChoiceOption(30, stringResource(Res.string.nuvio_enhanced_radar_window_30_days)),
                    ),
                    isTablet = isTablet,
                    highlighted = isNew(NuvioEnhancedFeature.ReleaseRadarFilters),
                    onSelected = {
                        markSeen(NuvioEnhancedFeature.ReleaseRadarFilters)
                        NuvioEnhancedSettingsRepository.setReleaseRadarWindowDays(it)
                    },
                )
                SettingsGroupDivider(isTablet = isTablet)
                EnhancedChoiceRow(
                    title = stringResource(Res.string.nuvio_enhanced_radar_content_title),
                    description = stringResource(Res.string.nuvio_enhanced_radar_content_desc),
                    selected = settings.releaseRadarContentFilter,
                    options = listOf(
                        EnhancedChoiceOption(
                            NuvioReleaseRadarContentFilter.All,
                            stringResource(Res.string.nuvio_enhanced_filter_all),
                        ),
                        EnhancedChoiceOption(
                            NuvioReleaseRadarContentFilter.Episodes,
                            stringResource(Res.string.nuvio_enhanced_filter_episodes),
                        ),
                        EnhancedChoiceOption(
                            NuvioReleaseRadarContentFilter.Movies,
                            stringResource(Res.string.nuvio_enhanced_filter_movies),
                        ),
                    ),
                    isTablet = isTablet,
                    highlighted = isNew(NuvioEnhancedFeature.ReleaseRadarFilters),
                    onSelected = {
                        markSeen(NuvioEnhancedFeature.ReleaseRadarFilters)
                        NuvioEnhancedSettingsRepository.setReleaseRadarContentFilter(it)
                    },
                )
            }
        }

        SettingsSection(
            title = stringResource(Res.string.nuvio_enhanced_section_details_experience),
            isTablet = isTablet,
        ) {
            SettingsGroup(isTablet = isTablet) {
                if (detailHeroTrailerPlaybackSupported) {
                    SettingsSwitchRow(
                        title = stringResource(Res.string.settings_meta_hero_trailer_playback),
                        description = stringResource(Res.string.settings_meta_hero_trailer_playback_description),
                        checked = detailSettings.heroTrailerPlayback,
                        isTablet = isTablet,
                        highlighted = isNew(NuvioEnhancedFeature.DetailExperienceControls),
                        onCheckedChange = {
                            markSeen(NuvioEnhancedFeature.DetailExperienceControls)
                            MetaScreenSettingsRepository.setHeroTrailerPlayback(it)
                        },
                    )
                    SettingsGroupDivider(isTablet = isTablet)
                }
                SettingsSwitchRow(
                    title = stringResource(Res.string.nuvio_enhanced_nuvio_read_title),
                    description = stringResource(Res.string.nuvio_enhanced_nuvio_read_desc),
                    checked = settings.nuvioReadEnabled,
                    isTablet = isTablet,
                    highlighted = isNew(NuvioEnhancedFeature.NuvioRead),
                    onCheckedChange = {
                        markSeen(NuvioEnhancedFeature.NuvioRead)
                        NuvioEnhancedSettingsRepository.setNuvioReadEnabled(it)
                    },
                )
            }
        }
        }

        if (selectedCategory == EnhancedSettingsCategory.New ||
            selectedCategory == EnhancedSettingsCategory.All ||
            selectedCategory == EnhancedSettingsCategory.Player
        ) {
            SettingsSection(
                title = stringResource(Res.string.nuvio_enhanced_section_player_tools),
                isTablet = isTablet,
            ) {
                SettingsGroup(isTablet = isTablet) {
                    if (selectedCategory != EnhancedSettingsCategory.New) {
                        SettingsSwitchRow(
                            title = stringResource(Res.string.settings_playback_parental_guide),
                            description = stringResource(Res.string.settings_playback_parental_guide_description),
                            checked = playerSettings.showParentalGuide,
                            isTablet = isTablet,
                            highlighted = isNew(NuvioEnhancedFeature.ContentWarnings),
                            onCheckedChange = {
                                markSeen(NuvioEnhancedFeature.ContentWarnings)
                                PlayerSettingsRepository.setShowParentalGuide(it)
                            },
                        )
                        SettingsGroupDivider(isTablet = isTablet)
                        SettingsSwitchRow(
                            title = stringResource(Res.string.nuvio_enhanced_player_status_overlay_title),
                            description = stringResource(Res.string.nuvio_enhanced_player_status_overlay_desc),
                            checked = settings.playerStatusOverlayEnabled,
                            isTablet = isTablet,
                            highlighted = isNew(NuvioEnhancedFeature.PlayerStatusOverlay),
                            onCheckedChange = {
                                markSeen(NuvioEnhancedFeature.PlayerStatusOverlay)
                                NuvioEnhancedSettingsRepository.setPlayerStatusOverlayEnabled(it)
                            },
                        )
                        SettingsGroupDivider(isTablet = isTablet)
                        SettingsSwitchRow(
                            title = stringResource(Res.string.nuvio_enhanced_seek_preview_title),
                            description = stringResource(Res.string.nuvio_enhanced_seek_preview_desc),
                            checked = settings.seekPreviewEnabled,
                            isTablet = isTablet,
                            highlighted = isNew(NuvioEnhancedFeature.SeekPreview),
                            onCheckedChange = {
                                markSeen(NuvioEnhancedFeature.SeekPreview)
                                NuvioEnhancedSettingsRepository.setSeekPreviewEnabled(it)
                            },
                        )
                        SettingsGroupDivider(isTablet = isTablet)
                    }
                    if (selectedCategory != EnhancedSettingsCategory.New || isNew(NuvioEnhancedFeature.PlayerTimeOverlay)) {
                    SettingsSwitchRow(
                        title = stringResource(Res.string.nuvio_enhanced_player_clock_title),
                        description = stringResource(Res.string.nuvio_enhanced_player_clock_desc),
                        checked = settings.playerClockEndTimeEnabled,
                        isTablet = isTablet,
                        highlighted = isNew(NuvioEnhancedFeature.PlayerTimeOverlay),
                        onCheckedChange = {
                            markSeen(NuvioEnhancedFeature.PlayerTimeOverlay)
                            NuvioEnhancedSettingsRepository.setPlayerClockEndTimeEnabled(it)
                        },
                    )
                    SettingsGroupDivider(isTablet = isTablet)
                    }
                    if (selectedCategory != EnhancedSettingsCategory.New || isNew(NuvioEnhancedFeature.PersistentEpisodeShuffle)) {
                    SettingsSwitchRow(
                        title = stringResource(Res.string.settings_playback_random_next_episode),
                        description = stringResource(Res.string.settings_playback_random_next_episode_description),
                        checked = settings.randomNextEpisodeEnabled,
                        isTablet = isTablet,
                        highlighted = isNew(NuvioEnhancedFeature.PersistentEpisodeShuffle),
                        onCheckedChange = {
                            markSeen(NuvioEnhancedFeature.PersistentEpisodeShuffle)
                            NuvioEnhancedSettingsRepository.setRandomNextEpisodeEnabled(it)
                        },
                    )
                    }
                    if (selectedCategory != EnhancedSettingsCategory.New || isNew(NuvioEnhancedFeature.NextEpisodeButton)) {
                        if (selectedCategory != EnhancedSettingsCategory.New || isNew(NuvioEnhancedFeature.PersistentEpisodeShuffle)) {
                            SettingsGroupDivider(isTablet = isTablet)
                        }
                        SettingsSwitchRow(
                            title = stringResource(Res.string.nuvio_enhanced_next_episode_button_title),
                            description = stringResource(Res.string.nuvio_enhanced_next_episode_button_desc),
                            checked = settings.nextEpisodeButtonEnabled,
                            isTablet = isTablet,
                            highlighted = isNew(NuvioEnhancedFeature.NextEpisodeButton),
                            onCheckedChange = {
                                markSeen(NuvioEnhancedFeature.NextEpisodeButton)
                                NuvioEnhancedSettingsRepository.setNextEpisodeButtonEnabled(it)
                            },
                        )
                    }
                    if ((selectedCategory != EnhancedSettingsCategory.New || isNew(NuvioEnhancedFeature.VolumeBoost)) && !isIos) {
                        SettingsGroupDivider(isTablet = isTablet)
                        SettingsSwitchRow(
                            title = stringResource(Res.string.nuvio_enhanced_volume_boost_title),
                            description = stringResource(Res.string.nuvio_enhanced_volume_boost_desc),
                            checked = settings.volumeBoostEnabled,
                            isTablet = isTablet,
                            highlighted = isNew(NuvioEnhancedFeature.VolumeBoost),
                            onCheckedChange = {
                                markSeen(NuvioEnhancedFeature.VolumeBoost)
                                NuvioEnhancedSettingsRepository.setVolumeBoostEnabled(it)
                            },
                        )
                    }
                }
            }

            SettingsSection(
                title = stringResource(Res.string.nuvio_enhanced_hide_player_buttons_title),
                isTablet = isTablet,
            ) {
                SettingsGroup(isTablet = isTablet) {
                    SettingsSwitchRow(
                        title = stringResource(Res.string.nuvio_enhanced_hide_player_cast),
                        description = stringResource(Res.string.nuvio_enhanced_hide_player_cast_desc),
                        checked = settings.hidePlayerCast,
                        isTablet = isTablet,
                        onCheckedChange = NuvioEnhancedSettingsRepository::setHidePlayerCast,
                    )
                    SettingsGroupDivider(isTablet = isTablet)
                    SettingsSwitchRow(
                        title = stringResource(Res.string.nuvio_enhanced_hide_player_pip),
                        description = stringResource(Res.string.nuvio_enhanced_hide_player_pip_desc),
                        checked = settings.hidePlayerPip,
                        isTablet = isTablet,
                        onCheckedChange = NuvioEnhancedSettingsRepository::setHidePlayerPip,
                    )
                    SettingsGroupDivider(isTablet = isTablet)
                    SettingsSwitchRow(
                        title = stringResource(Res.string.nuvio_enhanced_hide_player_external_player),
                        description = stringResource(Res.string.nuvio_enhanced_hide_player_external_player_desc),
                        checked = settings.hidePlayerExternalPlayer,
                        isTablet = isTablet,
                        onCheckedChange = NuvioEnhancedSettingsRepository::setHidePlayerExternalPlayer,
                    )
                    SettingsGroupDivider(isTablet = isTablet)
                    SettingsSwitchRow(
                        title = stringResource(Res.string.nuvio_enhanced_hide_player_watch_party),
                        description = stringResource(Res.string.nuvio_enhanced_hide_player_watch_party_desc),
                        checked = settings.hidePlayerWatchParty,
                        isTablet = isTablet,
                        onCheckedChange = NuvioEnhancedSettingsRepository::setHidePlayerWatchParty,
                    )
                    SettingsGroupDivider(isTablet = isTablet)
                    SettingsSwitchRow(
                        title = stringResource(Res.string.nuvio_enhanced_hide_player_shuffle),
                        description = stringResource(Res.string.nuvio_enhanced_hide_player_shuffle_desc),
                        checked = settings.hidePlayerShuffle,
                        isTablet = isTablet,
                        onCheckedChange = NuvioEnhancedSettingsRepository::setHidePlayerShuffle,
                    )
                    SettingsGroupDivider(isTablet = isTablet)
                    SettingsSwitchRow(
                        title = stringResource(Res.string.nuvio_enhanced_hide_player_rating),
                        description = stringResource(Res.string.nuvio_enhanced_hide_player_rating_desc),
                        checked = settings.hidePlayerRating,
                        isTablet = isTablet,
                        onCheckedChange = NuvioEnhancedSettingsRepository::setHidePlayerRating,
                    )
                    SettingsGroupDivider(isTablet = isTablet)
                    SettingsSwitchRow(
                        title = stringResource(Res.string.nuvio_enhanced_hide_player_submit_intro),
                        description = stringResource(Res.string.nuvio_enhanced_hide_player_submit_intro_desc),
                        checked = settings.hidePlayerSubmitIntro,
                        isTablet = isTablet,
                        onCheckedChange = NuvioEnhancedSettingsRepository::setHidePlayerSubmitIntro,
                    )
                    SettingsGroupDivider(isTablet = isTablet)
                    SettingsSwitchRow(
                        title = stringResource(Res.string.nuvio_enhanced_hide_player_engine_switch),
                        description = stringResource(Res.string.nuvio_enhanced_hide_player_engine_switch_desc),
                        checked = settings.hidePlayerEngineSwitch,
                        isTablet = isTablet,
                        onCheckedChange = NuvioEnhancedSettingsRepository::setHidePlayerEngineSwitch,
                    )
                    SettingsGroupDivider(isTablet = isTablet)
                    SettingsSwitchRow(
                        title = stringResource(Res.string.nuvio_enhanced_hide_player_orientation),
                        description = stringResource(Res.string.nuvio_enhanced_hide_player_orientation_desc),
                        checked = settings.hidePlayerOrientation,
                        isTablet = isTablet,
                        onCheckedChange = NuvioEnhancedSettingsRepository::setHidePlayerOrientation,
                    )
                    SettingsGroupDivider(isTablet = isTablet)
                    SettingsSwitchRow(
                        title = stringResource(Res.string.nuvio_enhanced_hide_player_info),
                        description = stringResource(Res.string.nuvio_enhanced_hide_player_info_desc),
                        checked = settings.hidePlayerInfo,
                        isTablet = isTablet,
                        onCheckedChange = NuvioEnhancedSettingsRepository::setHidePlayerInfo,
                    )
                    SettingsGroupDivider(isTablet = isTablet)
                    SettingsSwitchRow(
                        title = stringResource(Res.string.nuvio_enhanced_hide_player_video_settings),
                        description = stringResource(Res.string.nuvio_enhanced_hide_player_video_settings_desc),
                        checked = settings.hidePlayerVideoSettings,
                        isTablet = isTablet,
                        onCheckedChange = NuvioEnhancedSettingsRepository::setHidePlayerVideoSettings,
                    )
                    SettingsGroupDivider(isTablet = isTablet)
                    SettingsSwitchRow(
                        title = stringResource(Res.string.nuvio_enhanced_hide_player_resize),
                        description = stringResource(Res.string.nuvio_enhanced_hide_player_resize_desc),
                        checked = settings.hidePlayerResizeMode,
                        isTablet = isTablet,
                        onCheckedChange = NuvioEnhancedSettingsRepository::setHidePlayerResizeMode,
                    )
                    SettingsGroupDivider(isTablet = isTablet)
                    SettingsSwitchRow(
                        title = stringResource(Res.string.nuvio_enhanced_hide_player_speed),
                        description = stringResource(Res.string.nuvio_enhanced_hide_player_speed_desc),
                        checked = settings.hidePlayerSpeed,
                        isTablet = isTablet,
                        onCheckedChange = NuvioEnhancedSettingsRepository::setHidePlayerSpeed,
                    )
                    SettingsGroupDivider(isTablet = isTablet)
                    SettingsSwitchRow(
                        title = stringResource(Res.string.nuvio_enhanced_hide_player_lock),
                        description = stringResource(Res.string.nuvio_enhanced_hide_player_lock_desc),
                        checked = settings.hidePlayerLock,
                        isTablet = isTablet,
                        onCheckedChange = NuvioEnhancedSettingsRepository::setHidePlayerLock,
                    )
                }
            }
        }

        if (selectedCategory == EnhancedSettingsCategory.All ||
            selectedCategory == EnhancedSettingsCategory.System
        ) {
            SettingsSection(
                title = stringResource(Res.string.nuvio_enhanced_section_app_experience),
                isTablet = isTablet,
            ) {
                SettingsGroup(isTablet = isTablet) {
                    SettingsSwitchRow(
                        title = stringResource(Res.string.nuvio_enhanced_status_bar_title),
                        description = stringResource(Res.string.nuvio_enhanced_status_bar_desc),
                        checked = settings.statusBarVisible,
                        isTablet = isTablet,
                        highlighted = isNew(NuvioEnhancedFeature.StatusBarVisibility),
                        onCheckedChange = {
                            markSeen(NuvioEnhancedFeature.StatusBarVisibility)
                            NuvioEnhancedSettingsRepository.setStatusBarVisible(it)
                        },
                    )
                    SettingsGroupDivider(isTablet = isTablet)
                    SettingsNavigationRow(
                        title = stringResource(Res.string.settings_appearance_app_icon),
                        description = stringResource(appIconState.selected.labelResource),
                        enabled = appIconState.pending == null,
                        isTablet = isTablet,
                        highlighted = isNew(NuvioEnhancedFeature.AppIconPicker),
                        trailingContent = {
                            AppIconThumbnail(
                                icon = appIconState.selected,
                                modifier = Modifier.size(if (isTablet) 44.dp else 40.dp),
                                cornerRadius = if (isTablet) 11.dp else 10.dp,
                            )
                        },
                        onClick = {
                            markSeen(NuvioEnhancedFeature.AppIconPicker)
                            AppIconRepository.clearFailure()
                            showAppIconPicker = true
                        },
                    )
                }
            }

        SettingsSection(
            title = stringResource(Res.string.nuvio_enhanced_section_backup_import),
            isTablet = isTablet,
        ) {
            SettingsGroup(isTablet = isTablet) {
                SettingsNavigationRow(
                    title = stringResource(Res.string.nuvio_enhanced_backup_download_title),
                    description = stringResource(Res.string.nuvio_enhanced_backup_download_desc),
                    icon = Icons.Rounded.Backup,
                    isTablet = isTablet,
                    highlighted = isNew(NuvioEnhancedFeature.BackupImport),
                    onClick = {
                        markSeen(NuvioEnhancedFeature.BackupImport)
                        val payload = ProfileSettingsSync.exportBackupJson()
                        NuvioEnhancedBackupFileBridge.exportBackup(
                            fileName = "nuvio-backup.json",
                            payload = payload,
                        ) { result ->
                            result
                                .onSuccess { NuvioToastController.show(backupFileReadyMessage) }
                                .onFailure { error -> NuvioToastController.show(error.message ?: backupExportFailedMessage) }
                        }
                    },
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsNavigationRow(
                    title = stringResource(Res.string.nuvio_enhanced_backup_import_file_title),
                    description = stringResource(Res.string.nuvio_enhanced_backup_import_file_desc),
                    icon = Icons.Rounded.Restore,
                    isTablet = isTablet,
                    highlighted = isNew(NuvioEnhancedFeature.BackupImport),
                    onClick = {
                        markSeen(NuvioEnhancedFeature.BackupImport)
                        importError = null
                        NuvioEnhancedBackupFileBridge.importBackup { result ->
                            result
                                .onSuccess(::importBackupPayload)
                                .onFailure { error -> NuvioToastController.show(error.message ?: backupImportFailedMessage) }
                        }
                    },
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsNavigationRow(
                    title = stringResource(Res.string.nuvio_enhanced_backup_copy_title),
                    description = stringResource(Res.string.nuvio_enhanced_backup_copy_desc),
                    icon = Icons.Rounded.ContentCopy,
                    isTablet = isTablet,
                    highlighted = isNew(NuvioEnhancedFeature.BackupImport),
                    onClick = {
                        markSeen(NuvioEnhancedFeature.BackupImport)
                        val payload = ProfileSettingsSync.exportBackupJson()
                        backupPayload = payload
                        clipboardManager.setText(AnnotatedString(payload))
                        NuvioToastController.show(backupCopiedMessage)
                    },
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsNavigationRow(
                    title = stringResource(Res.string.nuvio_enhanced_backup_paste_title),
                    description = stringResource(Res.string.nuvio_enhanced_backup_paste_desc),
                    icon = Icons.Rounded.Download,
                    isTablet = isTablet,
                    highlighted = isNew(NuvioEnhancedFeature.BackupImport),
                    onClick = {
                        markSeen(NuvioEnhancedFeature.BackupImport)
                        importError = null
                        showImportDialog = true
                    },
                )
            }
        }

        if (!isIos) {
            SettingsSection(
                title = stringResource(Res.string.nuvio_enhanced_section_downloads),
                isTablet = isTablet,
            ) {
                SettingsGroup(isTablet = isTablet) {
                    SettingsNavigationRow(
                        title = stringResource(
                            if (externalFolderState.uri.isNullOrBlank()) {
                                Res.string.nuvio_enhanced_external_folder_choose_title
                            } else {
                                Res.string.nuvio_enhanced_external_folder_change_title
                            },
                        ),
                        description = when {
                            externalFolderState.unavailable -> stringResource(
                                Res.string.nuvio_enhanced_external_folder_unavailable_description,
                            )
                            !externalFolderState.displayName.isNullOrBlank() -> externalFolderState.displayName.orEmpty()
                            else -> stringResource(Res.string.nuvio_enhanced_external_folder_description)
                        },
                        icon = Icons.Rounded.Folder,
                        isTablet = isTablet,
                        onClick = {
                            DownloadsExternalFolderPlatform.chooseFolder { result ->
                                result.onFailure { error ->
                                    NuvioToastController.show(error.message ?: externalFolderFailedMessage)
                                }
                            }
                        },
                    )
                    if (!externalFolderState.uri.isNullOrBlank()) {
                        SettingsGroupDivider(isTablet = isTablet)
                        SettingsNavigationRow(
                            title = stringResource(Res.string.nuvio_enhanced_external_folder_remove_title),
                            description = stringResource(Res.string.nuvio_enhanced_external_folder_remove_description),
                            icon = Icons.Rounded.Delete,
                            isTablet = isTablet,
                            onClick = DownloadsExternalFolderPlatform::clearFolder,
                        )
                    }
                }
            }
        }

        SettingsSection(
            title = stringResource(Res.string.nuvio_enhanced_section_discovery),
            isTablet = isTablet,
        ) {
            SettingsGroup(isTablet = isTablet) {
                SettingsSwitchRow(
                    title = stringResource(Res.string.nuvio_enhanced_highlight_title),
                    description = stringResource(Res.string.nuvio_enhanced_highlight_desc),
                    checked = settings.featureHighlightsEnabled,
                    isTablet = isTablet,
                    highlighted = isNew(NuvioEnhancedFeature.FeatureHighlights),
                    onCheckedChange = {
                        markSeen(NuvioEnhancedFeature.FeatureHighlights)
                        NuvioEnhancedSettingsRepository.setFeatureHighlightsEnabled(it)
                    },
                )
            }
        }

        }
        // Diagnostics shows only in the System section (and in All, which
        // aggregates the System sections) - not in Core/Player/Home/New.
        if ((selectedCategory == EnhancedSettingsCategory.All ||
            selectedCategory == EnhancedSettingsCategory.System) &&
            CrashDiagnostics.reportsSupported
        ) {
            SettingsSection(
                title = stringResource(Res.string.nuvio_enhanced_section_diagnostics),
                isTablet = isTablet,
            ) {
                SettingsGroup(isTablet = isTablet) {
                    if (Observability.supported) {
                        val diagnosticLiveSample by Observability.liveSample.collectAsStateWithLifecycle()
                        val diagnosticOverlayEnabled by Observability.overlayEnabled.collectAsStateWithLifecycle()
                        SettingsNavigationRow(
                            title = if (diagnosticOverlayEnabled) "Hide live performance overlay" else "Show live performance overlay",
                            description = "Optional in-app window frame and memory monitor.",
                            icon = Icons.Rounded.CheckCircle,
                            isTablet = isTablet,
                            onClick = { Observability.setOverlayEnabled(!diagnosticOverlayEnabled) },
                        )
                        SettingsGroupDivider(isTablet = isTablet)
                        diagnosticLiveSample?.let { sample ->
                            Text(
                                text = "Last sample: ${sample.frames} window frames · ${sample.jankyFrames} janky · ${sample.frozenFrames} frozen\nHeap ${sample.heapMb} MB · main heartbeat ${sample.heartbeatAgeMs} ms",
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                style = MaterialTheme.typography.bodySmall,
                            )
                            SettingsGroupDivider(isTablet = isTablet)
                        }
                        SettingsNavigationRow(
                            title = "Recording mode: ${diagnosticMode.name}",
                            description = "Standard, Debug, Deep profiling or Automated QA. Tap to cycle.",
                            icon = Icons.Rounded.CheckCircle,
                            isTablet = isTablet,
                            onClick = { Observability.setMode(RecordingMode.entries[(diagnosticMode.ordinal + 1) % RecordingMode.entries.size]) },
                        )
                        SettingsGroupDivider(isTablet = isTablet)
                        val investigation by Observability.investigation.collectAsStateWithLifecycle()
                        var presetDialog by remember { mutableStateOf(false) }
                        var categoryDialog by remember { mutableStateOf(false) }
                        var markerDialog by remember { mutableStateOf(false) }
                        var clearDialog by remember { mutableStateOf(false) }
                        SettingsNavigationRow(
                            title = "Diagnostics Center · " + when {
                                investigation.paused -> "Paused"
                                investigation.active -> "Recording"
                                else -> "Ready"
                            },
                            description = "Local investigation · max 30 minutes · rolling journal. No automatic upload.",
                            icon = Icons.Rounded.CheckCircle, isTablet = isTablet,
                            onClick = { presetDialog = true },
                        )
                        SettingsGroupDivider(isTablet = isTablet)
                        SettingsNavigationRow(
                            title = "Preset: ${investigation.preset.label}",
                            description = "${investigation.categories.size} enabled categories · choose the issue you want to reproduce.",
                            icon = Icons.Rounded.CheckCircle, isTablet = isTablet,
                            onClick = { presetDialog = true },
                        )
                        SettingsGroupDivider(isTablet = isTablet)
                        SettingsNavigationRow(
                            title = "Customize categories",
                            description = investigation.categories.joinToString(" · ") { it.label },
                            icon = Icons.Rounded.CheckCircle, isTablet = isTablet,
                            onClick = { categoryDialog = true },
                        )
                        SettingsGroupDivider(isTablet = isTablet)
                        SettingsNavigationRow(
                            title = "Verbosity: ${investigation.verbosity.label}",
                            description = "Tap to cycle. Trace recording remains bounded and rate-limited.",
                            icon = Icons.Rounded.CheckCircle, isTablet = isTablet,
                            onClick = { Observability.setVerbosity(InvestigationVerbosity.entries[(investigation.verbosity.ordinal + 1) % InvestigationVerbosity.entries.size]) },
                        )
                        SettingsGroupDivider(isTablet = isTablet)
                        val elapsed = if (investigation.startedAtMs > 0) ((if (investigation.endedAtMs > 0) investigation.endedAtMs else com.nuvio.app.features.downloads.DownloadsClock.nowEpochMs()) - investigation.startedAtMs).coerceAtLeast(0) / 1000 else 0
                        Text(
                            "Session: ${investigation.id.take(8).ifBlank { "Not started" }} · ${elapsed / 60}m ${elapsed % 60}s\n" +
                                "Recorded (this process): ${investigation.events} · dropped: ${investigation.dropped}\n" +
                                "Current local journal: ${investigation.bytes / 1024} KiB" + if (investigation.recovered) "\nSession recovered after process exit" else "",
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp), style = MaterialTheme.typography.bodySmall,
                        )
                        SettingsGroupDivider(isTablet = isTablet)
                        SettingsNavigationRow(
                            title = if (investigation.active) "Stop diagnostic session" else "Start diagnostic session",
                            description = "Start a uniquely identified investigation, then reproduce the real issue.",
                            icon = Icons.Rounded.CheckCircle, isTablet = isTablet, enabled = !diagnosticsBusy,
                            onClick = { if (investigation.active) Observability.stopSession() else Observability.startSession() },
                        )
                        if (investigation.active) {
                            SettingsGroupDivider(isTablet = isTablet)
                            SettingsNavigationRow(title = if (investigation.paused) "Resume recording" else "Pause recording",
                                description = "Critical incidents remain recorded.", icon = Icons.Rounded.CheckCircle, isTablet = isTablet,
                                onClick = { Observability.pauseSession(!investigation.paused) })
                        }
                        SettingsGroupDivider(isTablet = isTablet)
                        SettingsNavigationRow(title = "Add incident marker",
                            description = "Preserve the relevant recent evidence and a main-thread snapshot.",
                            icon = Icons.Rounded.CheckCircle, isTablet = isTablet, onClick = { markerDialog = true })
                        if (investigation.hasPrevious) {
                            SettingsGroupDivider(isTablet = isTablet)
                            SettingsNavigationRow(title = "Export previous session", description = "Share the previous retained session separately.",
                                icon = Icons.Rounded.Download, enabled = !diagnosticsBusy, isTablet = isTablet,
                                onClick = {
                                    diagnosticsBusy = true
                                    appIconScope.launch {
                                        try { if (!Observability.exportAndShare(previous = true)) NuvioToastController.show("Could not export previous session") }
                                        finally { diagnosticsBusy = false }
                                    }
                                })
                        }
                        SettingsGroupDivider(isTablet = isTablet)
                        SettingsNavigationRow(title = "Restore diagnostic defaults", description = "Download preset, detailed logging. Your media and settings are unchanged.",
                            icon = Icons.Rounded.Restore, isTablet = isTablet, onClick = { Observability.resetInvestigation() })
                        SettingsGroupDivider(isTablet = isTablet)
                        SettingsNavigationRow(title = "Clear diagnostic data", description = "Only diagnostic files and exports. Stop recording before clearing.",
                            icon = Icons.Rounded.Delete, isTablet = isTablet, enabled = !investigation.active && !diagnosticsBusy,
                            onClick = { clearDialog = true })
                        SettingsGroupDivider(isTablet = isTablet)
                        if (presetDialog) AlertDialog(onDismissRequest = { presetDialog = false }, title = { Text("Investigation preset") },
                            text = { Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                                InvestigationPreset.entries.forEach { preset ->
                                    TextButton(onClick = { Observability.setPreset(preset); presetDialog = false }) {
                                        Text(preset.label + if (investigation.preset == preset) " ✓" else "")
                                    }
                                }
                            } }, confirmButton = { TextButton(onClick = { presetDialog = false }) { Text("Close") } })
                        if (categoryDialog) AlertDialog(onDismissRequest = { categoryDialog = false }, title = { Text("Diagnostic categories") },
                            text = { Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                                DiagnosticCategory.entries.forEach { category ->
                                    Row(Modifier.fillMaxWidth().clickable { Observability.setCategory(category, category !in investigation.categories) }.padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                                        androidx.compose.material3.Checkbox(checked = category in investigation.categories,
                                            onCheckedChange = { Observability.setCategory(category, it) })
                                        Text(category.label)
                                    }
                                }
                            } }, confirmButton = { TextButton(onClick = { categoryDialog = false }) { Text("Done") } })
                        if (markerDialog) AlertDialog(onDismissRequest = { markerDialog = false }, title = { Text("What happened?") },
                            text = { Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                                InvestigationIncident.entries.forEach { marker -> TextButton(onClick = {
                                    Observability.markIncident(marker); markerDialog = false; NuvioToastController.show("Incident marker recorded")
                                }) { Text(marker.label) } }
                            } }, confirmButton = { TextButton(onClick = { markerDialog = false }) { Text("Cancel") } })
                        if (clearDialog) AlertDialog(onDismissRequest = { clearDialog = false }, title = { Text("Clear diagnostic history?") },
                            text = { Text("This removes diagnostic history and cached ZIP exports only. Downloads and other user data are not changed.") },
                            confirmButton = { TextButton(onClick = {
                                clearDialog = false; diagnosticsBusy = true
                                appIconScope.launch {
                                    try { if (!Observability.clearInvestigation()) NuvioToastController.show("Could not clear diagnostics") }
                                    finally { diagnosticsBusy = false }
                                }
                            }) { Text("Clear diagnostics") } },
                            dismissButton = { TextButton(onClick = { clearDialog = false }) { Text("Cancel") } })
                        SettingsNavigationRow(
                            title = "Run diagnostic self-checks",
                            description = diagnosticChecks ?: "Check local storage and diagnostic privacy; device QA is separate.",
                            icon = Icons.Rounded.CheckCircle,
                            enabled = !diagnosticsBusy,
                            isTablet = isTablet,
                            onClick = {
                                diagnosticsBusy = true
                                appIconScope.launch {
                                    try { diagnosticChecks = Observability.runSelfChecks() }
                                    finally { diagnosticsBusy = false }
                                }
                            },
                        )
                        SettingsGroupDivider(isTablet = isTablet)
                        SettingsNavigationRow(
                            title = "Export current / crash diagnostic ZIP",
                            description = "Share current journal, incident and crash records locally. Media titles, credentials and URLs excluded.",
                            icon = Icons.Rounded.Download,
                            enabled = !diagnosticsBusy,
                            isTablet = isTablet,
                            onClick = {
                                diagnosticsBusy = true
                                appIconScope.launch {
                                    try {
                                        if (!Observability.exportAndShare()) NuvioToastController.show("Could not export diagnostics")
                                    } finally { diagnosticsBusy = false }
                                }
                            },
                        )
                        SettingsGroupDivider(isTablet = isTablet)
                    }
                    SettingsNavigationRow(
                        title = stringResource(Res.string.nuvio_enhanced_copy_diagnostics_title),
                        description = stringResource(Res.string.nuvio_enhanced_copy_diagnostics_desc),
                        icon = Icons.Rounded.ContentCopy,
                        isTablet = isTablet,
                        onClick = {
                            clipboardManager.setText(AnnotatedString(CrashDiagnostics.currentReport()))
                            NuvioToastController.show(diagnosticsCopiedMessage)
                        },
                    )
                    SettingsGroupDivider(isTablet = isTablet)
                    SettingsNavigationRow(
                        title = stringResource(Res.string.nuvio_enhanced_copy_last_crash_title),
                        description = lastCrashReport?.let { report ->
                            listOf(report.contextSummary, report.summary)
                                .filter(String::isNotBlank)
                                .joinToString("\n")
                        } ?: stringResource(Res.string.nuvio_enhanced_copy_last_crash_empty_desc),
                        icon = Icons.Rounded.ContentCopy,
                        enabled = lastCrashReport != null,
                        isTablet = isTablet,
                        onClick = {
                            val report = lastCrashReport ?: return@SettingsNavigationRow
                            clipboardManager.setText(AnnotatedString(report.details))
                            NuvioToastController.show(crashCopiedMessage)
                        },
                    )
                }
            }
        }

    }

    backupPayload?.let { payload ->
        BackupPayloadDialog(
            payload = payload,
            onDismiss = { backupPayload = null },
            onCopy = {
                clipboardManager.setText(AnnotatedString(payload))
                NuvioToastController.show(backupCopiedMessage)
            },
        )
    }

    if (showImportDialog) {
        ImportBackupDialog(
            payload = importPayload,
            error = importError,
            onPayloadChange = {
                importPayload = it
                importError = null
            },
            onDismiss = {
                showImportDialog = false
                importPayload = ""
                importError = null
            },
            onImport = {
                importBackupPayload(importPayload)
            },
        )
    }

    if (showAppIconPicker) {
        AppIconPicker(
            isTablet = isTablet,
            state = appIconState,
            onSelected = { icon ->
                appIconScope.launch {
                    AppIconRepository.select(icon)
                }
            },
            onDismiss = {
                AppIconRepository.clearFailure()
                showAppIconPicker = false
            },
        )
    }
}



private data class EnhancedChoiceOption<T>(
    val value: T,
    val label: String,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> EnhancedChoiceRow(
    title: String,
    description: String,
    selected: T,
    options: List<EnhancedChoiceOption<T>>,
    isTablet: Boolean,
    enabled: Boolean = true,
    highlighted: Boolean,
    onSelected: (T) -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    val horizontalPadding = if (isTablet) 20.dp else 16.dp
    val verticalPadding = if (isTablet) 16.dp else 14.dp
    val highlightShape = RoundedCornerShape(if (isTablet) NuvioTokens.Radius.lg else NuvioTokens.Radius.md)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (highlighted) {
                    Modifier
                        .background(tokens.colors.accent.copy(alpha = 0.08f), highlightShape)
                        .border(tokens.borders.hairline, tokens.colors.accent.copy(alpha = 0.72f), highlightShape)
                } else {
                    Modifier
                },
            )
            .padding(horizontal = horizontalPadding, vertical = verticalPadding),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (enabled) tokens.colors.textPrimary else tokens.colors.textMuted,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                if (highlighted) {
                    EnhancedNewBadge()
                }
            }
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = tokens.colors.textMuted.copy(alpha = if (enabled) 1f else 0.6f),
            )
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            options.forEach { option ->
                val isSelected = option.value == selected
                Surface(
                    modifier = Modifier
                        .nuvioKeyboardFocusIndicator(RoundedCornerShape(999.dp), enabled)
                        .clickable(enabled = enabled) { onSelected(option.value) },
                    color = if (isSelected) {
                        tokens.colors.accent.copy(alpha = if (enabled) 1f else 0.45f)
                    } else {
                        tokens.colors.surfaceCard.copy(alpha = if (enabled) 0.72f else 0.42f)
                    },
                    contentColor = if (isSelected) {
                        tokens.colors.onAccent
                    } else {
                        tokens.colors.textPrimary
                    },
                    shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(
                        tokens.borders.hairline,
                        if (isSelected) {
                            tokens.colors.accent.copy(alpha = 0.86f)
                        } else {
                            tokens.colors.borderSubtle
                        },
                    ),
                ) {
                    Text(
                        text = option.label,
                        modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = if (isSelected) tokens.colors.onAccent else tokens.colors.textPrimary.copy(alpha = if (enabled) 1f else 0.52f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun EnhancedNewBadge() {
    val tokens = MaterialTheme.nuvio
    Surface(
        color = tokens.colors.accent.copy(alpha = 0.16f),
        contentColor = tokens.colors.accent,
        shape = RoundedCornerShape(999.dp),
        border = BorderStroke(tokens.borders.hairline, tokens.colors.accent.copy(alpha = 0.42f)),
    ) {
        Text(
            text = stringResource(Res.string.settings_new_feature_badge),
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Black,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EnhancedSettingsCategoryBar(
    selected: EnhancedSettingsCategory,
    hasNewFeatures: Boolean,
    onSelected: (EnhancedSettingsCategory) -> Unit,
) {
    OriginalEnhancedSettingsCategoryBar(selected = selected, hasNewFeatures = hasNewFeatures, onSelected = onSelected)
}

@Composable
private fun OriginalEnhancedSettingsCategoryBar(
    selected: EnhancedSettingsCategory,
    hasNewFeatures: Boolean,
    onSelected: (EnhancedSettingsCategory) -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    val categories = buildList {
        if (hasNewFeatures) {
            add(EnhancedSettingsCategory.New to stringResource(Res.string.nuvio_enhanced_category_new))
        }
        add(EnhancedSettingsCategory.All to stringResource(Res.string.nuvio_enhanced_category_all))
        add(EnhancedSettingsCategory.Core to stringResource(Res.string.nuvio_enhanced_category_core))
        add(EnhancedSettingsCategory.Home to stringResource(Res.string.nuvio_enhanced_category_home))
        add(EnhancedSettingsCategory.Player to stringResource(Res.string.nuvio_enhanced_category_player))
        add(EnhancedSettingsCategory.System to stringResource(Res.string.nuvio_enhanced_category_system))
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = tokens.colors.surface,
        shape = tokens.shapes.compactCard,
        border = BorderStroke(tokens.borders.hairline, tokens.colors.borderSubtle),
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            categories.forEach { (category, label) ->
                val isSelected = selected == category
                Surface(
                    modifier = Modifier.clickable { onSelected(category) },
                    color = if (isSelected) {
                        tokens.colors.accent.copy(alpha = 0.16f)
                    } else {
                        Color.Transparent
                    },
                    shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(
                        tokens.borders.hairline,
                        if (isSelected) tokens.colors.accent else tokens.colors.borderSubtle,
                    ),
                ) {
                    Text(
                        text = label,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.labelLarge,
                        color = com.nuvio.app.core.ui.neutralAndroidTextColor(if (isSelected) tokens.colors.accent else tokens.colors.textMuted),
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun EnhancedIntroCard(
    isTablet: Boolean,
    hasNewFeatures: Boolean,
    onMarkAllSeen: () -> Unit,
) {
    OriginalEnhancedIntroCard(isTablet = isTablet, hasNewFeatures = hasNewFeatures, onMarkAllSeen = onMarkAllSeen)
}

@Composable
private fun OriginalEnhancedIntroCard(
    isTablet: Boolean,
    hasNewFeatures: Boolean,
    onMarkAllSeen: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = tokens.colors.surface,
        shape = if (isTablet) RoundedCornerShape(NuvioTokens.Radius.xl) else tokens.shapes.compactCard,
        border = BorderStroke(tokens.borders.hairline, tokens.colors.borderSubtle),
    ) {
        Column(
            modifier = Modifier.padding(if (isTablet) 20.dp else 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    tint = tokens.colors.accent,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(Res.string.nuvio_enhanced_intro_title),
                        style = MaterialTheme.typography.titleLarge,
                        color = tokens.colors.textPrimary,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = stringResource(Res.string.nuvio_enhanced_intro_desc),
                        style = MaterialTheme.typography.bodyMedium,
                        color = tokens.colors.textMuted,
                    )
                }
            }
            if (hasNewFeatures) {
                OutlinedButton(onClick = onMarkAllSeen) {
                    Text(stringResource(Res.string.nuvio_enhanced_mark_all_seen))
                }
            }
        }
    }
}

@Composable
private fun BackupPayloadDialog(
    payload: String,
    onDismiss: () -> Unit,
    onCopy: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.nuvio_enhanced_backup_ready_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(stringResource(Res.string.nuvio_enhanced_backup_ready_desc))
                OutlinedTextField(
                    value = payload,
                    onValueChange = {},
                    readOnly = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 160.dp),
                    maxLines = 8,
                )
            }
        },
        confirmButton = {
            Button(onClick = onCopy) {
                Icon(Icons.Rounded.ContentCopy, contentDescription = null)
                Spacer(modifier = Modifier.padding(horizontal = 4.dp))
                Text(stringResource(Res.string.nuvio_enhanced_backup_copy_again))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(Res.string.nuvio_enhanced_close))
            }
        },
    )
}

@Composable
private fun ImportBackupDialog(
    payload: String,
    error: String?,
    onPayloadChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onImport: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.nuvio_enhanced_import_title)) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(stringResource(Res.string.nuvio_enhanced_import_desc))
                OutlinedTextField(
                    value = payload,
                    onValueChange = onPayloadChange,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 180.dp),
                    placeholder = { Text(stringResource(Res.string.nuvio_enhanced_import_placeholder)) },
                    maxLines = 10,
                )
                if (!error.isNullOrBlank()) {
                    Text(
                        text = error,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onImport,
                enabled = payload.isNotBlank(),
            ) {
                Icon(Icons.Rounded.Download, contentDescription = null)
                Spacer(modifier = Modifier.padding(horizontal = 4.dp))
                Text(stringResource(Res.string.nuvio_enhanced_import_action))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(Res.string.nuvio_enhanced_cancel))
            }
        },
    )
}

@Composable
private fun RecommendationPreferenceRows(isTablet: Boolean) {
    val profileState by ProfileRepository.state.collectAsStateWithLifecycle()
    val profileId = profileState.activeProfile?.profileIndex ?: ProfileRepository.activeProfileId
    val preferences by remember(profileId) { RecommendationPreferencesStore.observe(profileId) }.collectAsStateWithLifecycle()
    var open by remember(profileId) { mutableStateOf(false) }
    val excluded = preferences.reactions.filterValues {
        it.feedback == RecommendationFeedback.Hidden || it.feedback == RecommendationFeedback.Watched
    }
    SettingsSwitchRow(
        title = "Personalize this profile",
        description = "Learn from this profile's activity when recommendations are enabled.",
        checked = preferences.enabled, isTablet = isTablet,
        onCheckedChange = { RecommendationPreferencesStore.save(profileId, preferences.copy(enabled = it)) },
    )
    SettingsGroupDivider(isTablet = isTablet)
    SettingsNavigationRow(
        title = "Manage recommendation feedback",
        description = "${excluded.size} manually excluded · ${preferences.reactions.size} feedback entries",
        isTablet = isTablet, onClick = { open = true },
    )
    if (open) AlertDialog(
        onDismissRequest = { open = false },
        title = { Text("Recommendation feedback") },
        text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val minutes = preferences.viewing.values.sumOf { it.watchedMs } / 60_000
                Text("Recorded viewing: ${minutes / 60}h ${minutes % 60}m",
                    style = MaterialTheme.typography.bodyMedium)
                if (preferences.reactions.isEmpty()) Text("Long-press a recommended poster to give feedback.")
                if (preferences.viewing.isNotEmpty()) TextButton(onClick = {
                    RecommendationPreferencesStore.save(profileId, preferences.copy(viewing = emptyMap()))
                }) { Text("Clear recorded viewing activity") }
                preferences.reactions.entries.sortedBy { it.value.name.lowercase() }.forEach { (key, reaction) ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(reaction.name, style = MaterialTheme.typography.bodyMedium)
                            Text(when (reaction.feedback) {
                                RecommendationFeedback.More -> "More like this"
                                RecommendationFeedback.Less -> "Less like this"
                                RecommendationFeedback.Hidden -> "Not interested"
                                RecommendationFeedback.Watched -> "Already watched"
                            }, style = MaterialTheme.typography.bodySmall)
                        }
                        TextButton(onClick = {
                            RecommendationPreferencesStore.save(profileId,
                                preferences.copy(reactions = preferences.reactions - key))
                        }) { Text("Undo") }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { open = false }) { Text("Done") } },
    )
}
