@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.nuvio.app.features.player

import kotlinx.coroutines.launch

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import com.nuvio.app.features.autosync.AutoSyncStatusIndicator
import com.nuvio.app.features.autosync.AutoSyncedChip
import androidx.compose.runtime.collectAsState
import androidx.compose.material3.TextButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.IconButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Close
import androidx.compose.foundation.layout.fillMaxHeight
import nuvio.composeapp.generated.resources.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.core.ui.withDuplicateSafeLazyKeys
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.addon_title
import nuvio.composeapp.generated.resources.compose_player_built_in
import nuvio.composeapp.generated.resources.compose_player_fetch_subtitles
import nuvio.composeapp.generated.resources.compose_player_languages
import nuvio.composeapp.generated.resources.compose_player_none
import nuvio.composeapp.generated.resources.compose_player_style
import nuvio.composeapp.generated.resources.compose_player_subtitles
import nuvio.composeapp.generated.resources.settings_playback_option_forced
import nuvio.composeapp.generated.resources.subtitle_language_unknown
import org.jetbrains.compose.resources.stringResource

@Composable
fun SubtitleModal(
    visible: Boolean,
    subtitleTracks: List<SubtitleTrack>,
    selectedSubtitleIndex: Int,
    addonSubtitles: List<AddonSubtitle>,
    selectedAddonSubtitleId: String?,
    isLoadingAddonSubtitles: Boolean,
    preferredSubtitleLanguage: String,
    secondaryPreferredSubtitleLanguage: String?,
    subtitleStyle: SubtitleStyleState,
    subtitleDelayMs: Int,
    selectedAddonSubtitle: AddonSubtitle?,
    subtitleAutoSyncState: SubtitleAutoSyncUiState,
    onBuiltInTrackSelected: (Int) -> Unit,
    onAddonSubtitleSelected: (AddonSubtitle) -> Unit,
    onFetchAddonSubtitles: () -> Unit,
    onStyleChanged: (SubtitleStyleState) -> Unit,
    onSubtitleDelayChanged: (Int) -> Unit,
    onSubtitleDelayReset: () -> Unit,
    onSyncByEarClick: () -> Unit,
    onAutoSyncCapture: () -> Unit,
    onAutoSyncCueSelected: (SubtitleSyncCue) -> Unit,
    onAutoSyncReload: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    searchTitle: String = "",
    supportsAssStyleCustomization: Boolean = false,
) {
    val internetStatus = LocalInternetSubtitleStatus.current
    val suggestions = LocalInternetSubtitleSuggestions.current
    val currentIdentity = LocalInternetSubtitleIdentity.current
    var currentSearchResults by remember(currentIdentity?.cacheIdentity, visible) { mutableStateOf<List<InternetSubtitleCandidate>>(emptyList()) }
    var currentSearchMessage by remember(currentIdentity?.cacheIdentity, visible) { mutableStateOf<String?>(null) }
    var currentSearching by remember(currentIdentity?.cacheIdentity, visible) { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val availableTracks = subtitleTracks
    val availableAddons = addonSubtitles

    val effectiveSelectedAddonSubtitle = selectedAddonSubtitle
        ?: availableAddons.findSelectedAddon(selectedAddonSubtitleId)
    val playbackLanguageKey = selectedSubtitleLanguageKey(
        subtitleTracks = availableTracks,
        selectedSubtitleIndex = selectedSubtitleIndex,
        selectedAddonSubtitle = effectiveSelectedAddonSubtitle,
    )
    val playbackOptionId = selectedSubtitleOptionId(
        subtitleTracks = availableTracks,
        selectedSubtitleIndex = selectedSubtitleIndex,
        selectedAddonSubtitle = effectiveSelectedAddonSubtitle,
    )
    val subtitleStructureKey = remember(availableTracks) { subtitleTracksStructureKey(availableTracks) }
    val addonStructureKey = remember(availableAddons) { addonSubtitlesStructureKey(availableAddons) }
    val languageItems = remember(
        subtitleStructureKey,
        addonStructureKey,
        preferredSubtitleLanguage,
        secondaryPreferredSubtitleLanguage,
        subtitleStyle.showOnlyPreferredLanguages,
        playbackLanguageKey,
    ) {
        buildSubtitleLanguageItems(
            subtitleTracks = availableTracks,
            addonSubtitles = availableAddons,
            preferredLanguage = preferredSubtitleLanguage,
            secondaryPreferredLanguage = secondaryPreferredSubtitleLanguage,
            showOnlyPreferredLanguages = subtitleStyle.showOnlyPreferredLanguages,
            selectedLanguageKey = playbackLanguageKey,
        )
    }
    var activeLanguageKey by remember(visible) {
        mutableStateOf(
            playbackLanguageKey.takeIf { key -> key != SubtitleOffLanguageKey && languageItems.any { it.key == key } }
                ?: languageItems.firstOrNull { it.key != SubtitleOffLanguageKey }?.key
                ?: SubtitleOffLanguageKey,
        )
    }
    var pendingOptionId by remember(visible) { mutableStateOf<String?>(playbackOptionId) }
    var trackKind by remember(visible) { mutableStateOf(SubtitleTrackKind.All) }
    val subtitleError by SubtitleRepository.error.collectAsState()
    val options = remember(activeLanguageKey, subtitleStructureKey, addonStructureKey, trackKind) {
        buildSubtitleSelectionOptions(activeLanguageKey, availableTracks, availableAddons)
            .filter { it.matchesKind(trackKind) }
    }
    val keyedOptions = remember(options) { options.withDuplicateSafeLazyKeys { it.id } }
    val selectedOptionId = playbackOptionId
    val languageListState = rememberLazyListState()
    val optionsListState = rememberLazyListState()
    
    val applyPlaybackStyle = LocalApplyPlaybackSubtitleStyle.current
    val playerSettings by PlayerSettingsRepository.uiState.collectAsState()
    LaunchedEffect(Unit) { PlayerSettingsRepository.ensureLoaded() }
    var page by remember(visible) { mutableStateOf("tracks") }
    var appearanceSection by remember(visible) { mutableStateOf("Font") }
    var languageQuery by remember(visible) { mutableStateOf("") }
    var choosingLanguage by remember(visible) { mutableStateOf(false) }
    fun selectLanguage(item: SubtitleLanguageItem) {
        activeLanguageKey = item.key
        choosingLanguage = false
        trackKind = SubtitleTrackKind.All
        pendingOptionId = playbackOptionId?.takeIf { id ->
            buildSubtitleSelectionOptions(item.key, availableTracks, availableAddons).any { it.id == id }
        }
        if (item.key == SubtitleOffLanguageKey) {
            pendingOptionId = null
            onBuiltInTrackSelected(-1)
        }
    }
    LaunchedEffect(languageItems) {
        if (languageItems.none { it.key == activeLanguageKey } || (activeLanguageKey == SubtitleOffLanguageKey && languageItems.any { it.key != SubtitleOffLanguageKey })) {
            activeLanguageKey = playbackLanguageKey.takeIf { key -> key != SubtitleOffLanguageKey && languageItems.any { it.key == key } }
                ?: languageItems.firstOrNull { it.key != SubtitleOffLanguageKey }?.key
                ?: SubtitleOffLanguageKey
        }
    }
    LaunchedEffect(playbackLanguageKey, playbackOptionId) {
        pendingOptionId = playbackOptionId
    }
    PlayerOverlayScaffold(
        visible = visible,
        onDismiss = onDismiss,
        modifier = modifier,
        overlayTint = Color.Black.copy(alpha = .12f),
        contentPadding = PaddingValues(0.dp),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(androidx.compose.foundation.layout.WindowInsets.safeDrawing)) {
            val splitWidthAvailable = maxWidth >= 660.dp
            val split = playerSettings.subtitleSplitView && splitWidthAvailable
            val wideTracks = split && page == "tracks"
            val contentWidth = if (split) 820.dp else 600.dp
            val landscape = maxWidth > maxHeight
            val panelHeight = if (landscape) maxHeight else (maxHeight * .77f)
            val tokens = MaterialTheme.nuvio
            Column(
                Modifier.align(if (landscape) Alignment.CenterEnd else Alignment.BottomCenter)
                    .widthIn(max = if (landscape) minOf(contentWidth, maxWidth * (if (split) .72f else .66f)) else contentWidth)
                    .fillMaxWidth().height(panelHeight).clip(RoundedCornerShape(if (landscape) 16.dp else 24.dp))
                    .background(Color(0xFF191A1F)).clickable(indication = null, interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }) {}.padding(horizontal = 16.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(stringResource(Res.string.compose_player_subtitles), color = Color.White,
                            style = MaterialTheme.typography.titleLarge)
                        Text(if (playbackLanguageKey == SubtitleOffLanguageKey) "Off"
                            else subtitleMenuLanguageLabel(playbackLanguageKey),
                            color = Color.White.copy(alpha = .70f), style = MaterialTheme.typography.bodySmall,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (splitWidthAvailable) TextButton(
                        onClick = { PlayerSettingsRepository.setSubtitleSplitView(!playerSettings.subtitleSplitView); page = "tracks"; choosingLanguage = false },
                        colors = ButtonDefaults.textButtonColors(contentColor = Color.White),
                    ) { Text(if (playerSettings.subtitleSplitView) "Single view" else "Split view", maxLines = 1) }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, "Close subtitles", tint = Color.White)
                    }
                }
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF25262D)).padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    listOf("tracks" to "Tracks", "appearance" to "Appearance", "sync" to "Sync", "search" to "Search").forEach { (key, label) ->
                        val active = page == key
                        Box(Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(9.dp))
                            .background(if (active) Color(0xFFE4DDF5) else Color.Transparent)
                            .clickable { page = key; choosingLanguage = false }, contentAlignment = Alignment.Center) {
                            Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                color = if (active) Color(0xFF20212B) else Color.White,
                                style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
                val languages: @Composable (Modifier) -> Unit = { listModifier ->
                    Column(listModifier) {
                        OutlinedTextField(value = languageQuery, onValueChange = { languageQuery = it },
                            singleLine = true, placeholder = { Text("Find a language", color = Color.White.copy(alpha = .65f)) },
                            leadingIcon = { Icon(Icons.Rounded.Search, null, tint = Color.White) },
                            shape = RoundedCornerShape(12.dp),
                            colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                                focusedBorderColor = Color.White, unfocusedBorderColor = Color.White.copy(alpha = .2f)),
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp))
                        val filteredLanguages = buildList {
                            for (item in languageItems) {
                                if (item.key != SubtitleOffLanguageKey && subtitleMenuLanguageLabel(item.key)
                                        .contains(languageQuery.trim(), ignoreCase = true)) add(item)
                            }
                        }
                        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = languageListState) {
                            if (filteredLanguages.isEmpty()) item {
                                Text("No matching languages", color = Color.White.copy(alpha = .70f), modifier = Modifier.padding(12.dp))
                            }
                            items(filteredLanguages, key = { it.key }) { item ->
                                SubtitleLanguageRow(item, item.key == activeLanguageKey) {
                                    selectLanguage(item)
                                }
                            }
                        }
                    }
                }
                val tracks: @Composable (Modifier) -> Unit = { listModifier ->
                    Column(listModifier) {
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            SubtitleTrackKind.entries.forEach { kind ->
                                val active = trackKind == kind
                                Box(Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(24.dp))
                                    .background(if (active) Color(0xFF363843) else Color.Transparent)
                                    .border(1.dp, Color.White.copy(alpha = if (active) .44f else .12f), RoundedCornerShape(24.dp))
                                    .clickable { trackKind = kind }.padding(horizontal = 12.dp, vertical = 8.dp),
                                    contentAlignment = Alignment.Center) {
                                    Text(stringResource(kind.labelResource), color = Color.White,
                                        style = MaterialTheme.typography.labelMedium, maxLines = 1)
                                }
                            }
                        }
                        LaunchedEffect(activeLanguageKey, trackKind) { optionsListState.scrollToItem(0) }
                        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = optionsListState) {
                            if (options.isEmpty()) item {
                                if (trackKind != SubtitleTrackKind.All && activeLanguageKey != SubtitleOffLanguageKey) {
                                    Text("No tracks match this filter", color = Color.White.copy(alpha = .70f), modifier = Modifier.padding(12.dp))
                                    TextButton(onClick = { trackKind = SubtitleTrackKind.All }) { Text("Show all tracks") }
                                } else when (subtitleOptionsRailEmptyContent(activeLanguageKey, languageItems.size > 1, isLoadingAddonSubtitles)) {
                                    SubtitleOptionsRailEmptyContent.NONE -> SubtitleRailEmptyState(stringResource(Res.string.compose_player_none))
                                    SubtitleOptionsRailEmptyContent.LOADING -> PlayerModalLoading(modifier = Modifier.padding(vertical = 24.dp))
                                    SubtitleOptionsRailEmptyContent.FETCH -> SubtitleRailEmptyState(
                                        stringResource(Res.string.compose_player_fetch_subtitles), onClick = onFetchAddonSubtitles)
                                }
                            }
                            items(keyedOptions, key = { it.lazyKey }) { keyed ->
                                val option = keyed.value
                                SubtitleOptionRow(option, option.id == selectedOptionId) {
                                    pendingOptionId = option.id
                                    when (option) {
                                        is SubtitleSelectionOption.BuiltIn -> onBuiltInTrackSelected(option.track.index)
                                        is SubtitleSelectionOption.Addon -> onAddonSubtitleSelected(option.subtitle)
                                    }
                                }
                            }
                            item {
                                TextButton(onClick = { page = "search" }) { Text("Find subtitles") }
                            }
                        }
                    }
                }
                when (page) {
                    "tracks" -> {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            val off = playbackLanguageKey == SubtitleOffLanguageKey
                            Row(Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                                .background(if (off) Color(0xFF363843) else Color(0xFF25262D))
                                .clickable { pendingOptionId = null; onBuiltInTrackSelected(-1) }
                                .padding(horizontal = 12.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("Off", color = Color.White, style = MaterialTheme.typography.labelLarge)
                                if (off) Icon(Icons.Rounded.Check, "Selected", tint = Color.White, modifier = Modifier.size(18.dp))
                            }
                            if (!wideTracks) Row(Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                                .background(Color(0xFF25262D)).clickable { choosingLanguage = !choosingLanguage }
                                .padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (choosingLanguage) Icon(Icons.AutoMirrored.Rounded.ArrowBack, null,
                                    tint = Color.White, modifier = Modifier.size(20.dp))
                                Text(if (choosingLanguage) "Back to tracks" else if (activeLanguageKey == SubtitleOffLanguageKey)
                                    "Choose language" else subtitleMenuLanguageLabel(activeLanguageKey),
                                    color = Color.White, modifier = Modifier.weight(1f).padding(start = 4.dp),
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (!choosingLanguage) Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = Color.White)
                            } else Text("Languages & tracks", color = Color.White, style = MaterialTheme.typography.labelLarge)
                        }
                        if (wideTracks) {
                            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                languages(Modifier.weight(.40f).fillMaxHeight())
                                Box(Modifier.width(1.dp).fillMaxHeight().background(Color.White.copy(alpha = .12f)))
                                tracks(Modifier.weight(.60f).fillMaxHeight())
                            }
                        } else if (choosingLanguage) {
                            languages(Modifier.weight(1f).fillMaxWidth())
                        } else {
                            tracks(Modifier.weight(1f).fillMaxWidth())
                        }
                    }
                    "appearance" -> {
                        val nativeVlc = LocalPlayerSubtitleEngine.current.equals("VLC", true) && !LocalLiveExternalSubtitleStyling.current
                        val sections = listOf("Font", "Edge", "Background", "Layout", "Language")
                        val categoryRail: @Composable (Modifier, Boolean) -> Unit = { railModifier, vertical ->
                            val item: @Composable (String) -> Unit = { name ->
                                val selected = appearanceSection == name
                                Row(Modifier.fillMaxWidth().heightIn(min = 40.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(if (selected) Color(0xFF363843) else Color.Transparent)
                                    .clickable { appearanceSection = name }.padding(horizontal = 8.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Text(name, modifier = Modifier.weight(1f), color = Color.White,
                                        style = MaterialTheme.typography.labelMedium, maxLines = 1)
                                    if (selected && vertical) Icon(Icons.Rounded.Check, null, tint = Color.White, modifier = Modifier.size(14.dp))
                                }
                            }
                            if (vertical) Column(railModifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                sections.forEach { item(it) }
                            } else Row(railModifier, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                sections.forEach { name -> Box(Modifier.weight(1f)) { item(name) } }
                            }
                        }
                        val controls: @Composable (Modifier) -> Unit = { contentModifier ->
                            Column(contentModifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                SubtitleAppearancePreview(subtitleStyle, compact = true)
                                androidx.compose.runtime.key(appearanceSection) {
                                    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
                                        SubtitleAppearanceControls(style = subtitleStyle, spacing = 4.dp,
                                            supportsAssStyleCustomization = supportsAssStyleCustomization,
                                            compactSections = true, selectedSection = appearanceSection, onStyleChanged = onStyleChanged)
                                    }
                                }
                            }
                        }
                        if (landscape) Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            categoryRail(Modifier.width(108.dp).fillMaxHeight(), true)
                            Box(Modifier.width(1.dp).fillMaxHeight().background(tokens.colors.borderSubtle))
                            controls(Modifier.weight(1f).fillMaxHeight())
                        } else {
                            categoryRail(Modifier.fillMaxWidth(), false)
                            controls(Modifier.weight(1f).fillMaxWidth())
                        }
                        HorizontalDivider(color = tokens.colors.borderSubtle)
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(if (nativeVlc) "Native VLC" else "Live preview", modifier = Modifier.weight(1f),
                                color = Color.White.copy(alpha = .70f), style = MaterialTheme.typography.labelSmall)
                            TextButton(onClick = { onStyleChanged(subtitleStyle.resetAppearance()) }) { Text("Reset") }
                            if (nativeVlc) TextButton(onClick = { applyPlaybackStyle(subtitleStyle) }) { Text("Apply") }
                        }
                    }
                    "sync" -> {
                        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            AutoSyncStatusIndicator(subtitleUrl = effectiveSelectedAddonSubtitle?.url)
                                SubtitleStylePanel(
                                    style = subtitleStyle,
                                    subtitleDelayMs = subtitleDelayMs,
                                    selectedAddonSubtitle = effectiveSelectedAddonSubtitle,
                                    subtitleAutoSyncState = subtitleAutoSyncState,
                                    isCompact = true,
                                    showHeader = false,
                                    showAppearance = false,
                                    showSync = true,
                                    showPreview = false,
                                    supportsAssStyleCustomization = supportsAssStyleCustomization,
                                    onStyleChanged = onStyleChanged,
                                    onSubtitleDelayChanged = onSubtitleDelayChanged,
                                    onSubtitleDelayReset = onSubtitleDelayReset,
                                    onSyncByEarClick = onSyncByEarClick,
                                    onAutoSyncCapture = onAutoSyncCapture,
                                    onAutoSyncCueSelected = onAutoSyncCueSelected,
                                    onAutoSyncReload = onAutoSyncReload,
                                )
                        }

                    }
                    else -> Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    internetStatus?.let { Text(it, color = Color.White, style = MaterialTheme.typography.bodySmall) }
                    TextButton(enabled = currentIdentity != null && !currentSearching, onClick = {
                        val identity = currentIdentity ?: return@TextButton
                        currentSearching = true
                        currentSearchMessage = null
                        currentSearchResults = emptyList()
                        scope.launch {
                            try {
                                currentSearchResults = discoverInternetEnglish(identity)
                                currentSearchMessage = if (currentSearchResults.isEmpty()) "No matching subtitles found" else "Matches for the current title and episode"
                            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                            catch (_: Exception) { currentSearchMessage = "Subtitle provider unavailable" }
                            finally { currentSearching = false }
                        }
                    }) { Text(if (currentSearching) "Searching current title…" else "Find subtitles for current title") }
                    currentSearchMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Color.White) }
                    currentSearchResults.forEach { candidate ->
                        TextButton(onClick = { scope.launch {
                            try { val sub = downloadInternetEnglish(candidate); SubtitleRepository.registerSubtitle(sub); onAddonSubtitleSelected(sub) }
                            catch (e: kotlinx.coroutines.CancellationException) { throw e }
                            catch (_: Exception) { com.nuvio.app.core.ui.NuvioToastController.show("Subtitle provider unavailable") }
                        } }) { Text(candidate.name + if (candidate.highConfidence) "" else " · release unconfirmed") }
                    }
                    suggestions.forEach { candidate ->
                        TextButton(onClick = { scope.launch {
                            try { val sub = downloadInternetEnglish(candidate); SubtitleRepository.registerSubtitle(sub); onAddonSubtitleSelected(sub) }
                            catch (e: kotlinx.coroutines.CancellationException) { throw e }
                            catch (_: Exception) { com.nuvio.app.core.ui.NuvioToastController.show("Subtitle provider unavailable") }
                        } }) { Text(candidate.name + " · release unconfirmed") }
                    }
                    InternetSubtitleSearchButton(initialTitle = searchTitle, onSubtitleSelected = onAddonSubtitleSelected)
                    TextButton(onClick = onFetchAddonSubtitles, enabled = !isLoadingAddonSubtitles) {
                        Text(stringResource(if (isLoadingAddonSubtitles) Res.string.v121_subtitles_fetching else Res.string.v121_subtitles_fetch))
                    }


                Text(
                    stringResource(Res.string.v121_subtitles_offline_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.7f),
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                subtitleError?.let { message ->
                    Text(message, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(bottom = 8.dp))
                }
                    }
                }
            }
        }
    }
}

@Composable
private fun subtitleMenuLanguageLabel(key: String): String = when (key) {
    SubtitleOffLanguageKey -> stringResource(Res.string.compose_player_none)
    SubtitleUnknownLanguageKey -> stringResource(Res.string.subtitle_language_unknown)
    else -> languageLabelForCode(key)
}

@Composable
private fun SubtitleMenuNavigationRow(title: String, subtitle: String, onClick: () -> Unit) {
    val colors = MaterialTheme.nuvio.colors
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(onClick = onClick).padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = colors.textMuted)
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = colors.textMuted)
    }
}

@Composable
private fun SubtitleRail(
    title: String,
    width: Dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val tokens = MaterialTheme.nuvio

    Column(
        modifier = Modifier.width(width),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = title,
            color = Color.White.copy(alpha = .70f),
            style = MaterialTheme.typography.labelLarge,
            maxLines = Int.MAX_VALUE,
            overflow = TextOverflow.Clip,
        )
        content()
    }
}

@Composable
private fun SubtitleLanguageRow(
    item: SubtitleLanguageItem,
    selected: Boolean,
    onClick: () -> Unit,
) {
    OriginalSubtitleLanguageRow(item = item, selected = selected, onClick = onClick)
}

@Composable
private fun OriginalSubtitleLanguageRow(
    item: SubtitleLanguageItem,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    val label = when (item.key) {
        SubtitleOffLanguageKey -> stringResource(Res.string.compose_player_none)
        SubtitleUnknownLanguageKey -> stringResource(Res.string.subtitle_language_unknown)
        else -> languageLabelForCode(item.key)
    }

    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp).heightIn(min = 48.dp)
        .clip(RoundedCornerShape(10.dp))
        .background(if (selected) Color.White.copy(alpha = .10f) else Color.Transparent)
        .clickableIncludingFlingStop(onClick = onClick).padding(horizontal = 8.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f), color = Color.White,
            style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (item.count > 0) Text(item.count.toString(), color = Color.White.copy(alpha = .70f), style = MaterialTheme.typography.labelMedium)
        if (selected) Icon(Icons.Rounded.Check, "Selected", tint = Color.White, modifier = Modifier.size(20.dp))
        else if (item.count > 0) Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = tokens.colors.textMuted, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun SubtitleOptionRow(
    option: SubtitleSelectionOption,
    selected: Boolean,
    onClick: () -> Unit,
) {
    OriginalSubtitleOptionRow(option = option, selected = selected, onClick = onClick)
}

@Composable
private fun OriginalSubtitleOptionRow(
    option: SubtitleSelectionOption,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    val sourceLabel: String
    val title: String
    val metadata: String?
    val formatBadge: SubtitleFormatBadge?

    when (option) {
        is SubtitleSelectionOption.BuiltIn -> {
            formatBadge = option.track.formatBadge
            sourceLabel = stringResource(Res.string.compose_player_built_in)
            title = localizedTrackDisplayName(
                option.track.label,
                option.track.language,
                option.track.index,
            )
            metadata = if (option.track.isForced) {
                stringResource(Res.string.settings_playback_option_forced)
            } else {
                null
            }
        }

        is SubtitleSelectionOption.Addon -> {
            formatBadge = option.subtitle.formatBadge
            sourceLabel = option.subtitle.addonName ?: stringResource(Res.string.addon_title)
            title = option.subtitle.title ?: languageLabelForCode(option.subtitle.language)
            metadata = (option.subtitle.label ?: option.subtitle.display).takeIf { it.isNotBlank() && it != title }
        }
    }

    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp).heightIn(min = 64.dp)
        .clip(RoundedCornerShape(12.dp))
        .background(if (selected) Color(0xFF353642) else Color(0xFF24252C))
        .border(1.dp, if (selected) Color(0xFFE4DDF5) else Color.White.copy(alpha = .09f), RoundedCornerShape(12.dp))
        .clickableIncludingFlingStop(onClick = onClick)
        .padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, color = Color.White, style = MaterialTheme.typography.bodyLarge,
                maxLines = Int.MAX_VALUE, overflow = TextOverflow.Clip)
            Text(listOfNotNull(sourceLabel, formatBadge?.label, metadata).joinToString(" · "),
                color = Color.White.copy(alpha = .70f), style = MaterialTheme.typography.bodySmall,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            (option as? SubtitleSelectionOption.Addon)?.let { AutoSyncedChip(it.subtitle.url, false) }
        }
        if (selected) Icon(Icons.Rounded.Check, "Selected subtitle", tint = Color.White, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun SubtitleSourceChip(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
) {
    val tokens = MaterialTheme.nuvio
    val shape = RoundedCornerShape(999.dp)

    Box(
        modifier = modifier
            .clip(shape)
            .background(
                if (selected) tokens.colors.onAccent.copy(alpha = 0.14f)
                else Color.White.copy(alpha = 0.08f),
            )
            .then(
                if (selected) {
                    Modifier.border(1.dp, tokens.colors.onAccent.copy(alpha = 0.22f), shape)
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(
            text = label,
            color = if (selected) tokens.colors.onAccent.copy(alpha = 0.9f) else Color.White.copy(alpha = 0.78f),
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SubtitleFormatChip(
    label: String,
    selected: Boolean,
) {
    val tokens = MaterialTheme.nuvio

    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(
                if (selected) tokens.colors.onAccent.copy(alpha = 0.14f)
                else Color.White.copy(alpha = 0.08f),
            )
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(
            text = label,
            color = if (selected) tokens.colors.onAccent.copy(alpha = 0.9f) else Color.White.copy(alpha = 0.78f),
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
        )
    }
}

@Composable
private fun SubtitleRailEmptyState(
    text: String,
    onClick: (() -> Unit)? = null,
) {
    val tokens = MaterialTheme.nuvio

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .then(onClick?.let { Modifier.clickable(onClick = it) } ?: Modifier)
            .padding(horizontal = 6.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onClick != null) {
            Icon(
                imageVector = Icons.Rounded.CloudDownload,
                contentDescription = null,
                tint = tokens.colors.textMuted,
                modifier = Modifier.size(20.dp),
            )
        }
        Text(
            text = text,
            color = Color.White.copy(alpha = .70f),
            style = MaterialTheme.typography.bodyLarge,
        )
    }
}

private suspend fun LazyListState.scrollItemIntoViewIfNeeded(targetIndex: Int) {
    if (targetIndex < 0) return
    if (layoutInfo.visibleItemsInfo.any { it.index == targetIndex }) return
    scrollToItem(targetIndex)
}
