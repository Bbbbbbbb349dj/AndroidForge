package com.nuvio.app.features.player

internal val PlayerScreenRuntime.subtitleStyle: SubtitleStyleState
    get() = playerSettingsUiState.subtitleStyle

internal val PlayerScreenRuntime.isAssSubtitleStyleActive: Boolean
    get() {
        if (playerController?.rendersAssNatively != true) return false
        if (useCustomSubtitles) return selectedAddonSubtitle?.formatBadge == SubtitleFormatBadge.ASS
        return subtitleTracks.firstOrNull { it.index == selectedSubtitleIndex }?.formatBadge == SubtitleFormatBadge.ASS
    }

internal val PlayerScreenRuntime.activeSubtitleStyle: SubtitleStyleState
    get() = if (isAssSubtitleStyleActive) playerSettingsUiState.assSubtitleStyle else subtitleStyle

internal val PlayerScreenRuntime.activeAddonSubtitleType: String
    get() = contentType ?: parentMetaType

internal val PlayerScreenRuntime.addonSubtitleFetchKey: String?
    get() = buildAddonSubtitleFetchKey(
        addons = addonsUiState.addons,
        type = activeAddonSubtitleType,
        videoId = activeVideoId,
    )

internal val PlayerScreenRuntime.visibleAddonSubtitles: List<AddonSubtitle>
    get() {
        return addonSubtitles
    }

internal val PlayerScreenRuntime.selectedAddonSubtitle: AddonSubtitle?
    get() {
        val selectedId = selectedAddonSubtitleId ?: return null
        return addonSubtitles.findSelectedAddon(selectedId)
            ?: visibleAddonSubtitles.findSelectedAddon(selectedId)
    }

internal fun PlayerScreenRuntime.updateTrackPreference(
    update: (PersistedPlayerTrackPreference) -> PersistedPlayerTrackPreference,
) {
    if (parentMetaId.isBlank()) return
    val current = PlayerTrackPreferenceStorage.load(parentMetaId) ?: PersistedPlayerTrackPreference()
    PlayerTrackPreferenceStorage.save(parentMetaId, update(current))
}

internal fun PlayerScreenRuntime.persistAudioPreference(track: AudioTrack?) {
    isUserExplicitAudioSelection = true
    preferredAudioSelectionApplied = true
    updateTrackPreference { current ->
        current.copy(
            audioLanguage = track?.language,
            audioName = track?.label,
            audioTrackId = track?.id,
        )
    }
}

internal fun PlayerScreenRuntime.persistInternalSubtitlePreference(track: SubtitleTrack?) {
    updateTrackPreference { current ->
        current.copy(
            subtitleType = if (track == null) {
                PersistedSubtitleSelectionType.DISABLED
            } else {
                PersistedSubtitleSelectionType.INTERNAL
            },
            subtitleLanguage = track?.language,
            subtitleName = track?.label,
            subtitleTrackId = track?.id,
            subtitleIsForced = track?.isForced,
            addonSubtitleId = null,
            addonSubtitleUrl = null,
            addonSubtitleAddonName = null,
        )
    }
}

internal fun PlayerScreenRuntime.persistAddonSubtitlePreference(subtitle: AddonSubtitle) {
    updateTrackPreference { current ->
        current.copy(
            subtitleType = PersistedSubtitleSelectionType.ADDON,
            subtitleLanguage = subtitle.language,
            subtitleName = subtitle.display,
            subtitleTrackId = null,
            addonSubtitleId = subtitle.id,
            addonSubtitleUrl = subtitle.url,
            addonSubtitleAddonName = subtitle.addonName,
            subtitleIsForced = null,
        )
    }
}

internal fun PlayerScreenRuntime.restorePersistedTrackPreferenceIfNeeded(): Boolean {
    if (trackPreferenceRestoreApplied) return true
    // A pending carry-over describes the selection playing right now; it wins over the stored
    // preference (same ordering as NuvioTV).
    if (pendingEngineSwitchTrackPreference?.sourceIdentity == activePlaybackIdentity) return true
    val preference = PlayerTrackPreferenceStorage.load(parentMetaId)
    if (preference == null) {
        trackPreferenceRestoreApplied = true
        return true
    }

    restorePersistedAudioPreference(preference)

    when (preference.subtitleType) {
        PersistedSubtitleSelectionType.DISABLED -> {
            playerController?.selectSubtitleTrack(-1)
            selectedSubtitleIndex = -1
            selectedAddonSubtitleId = null
            useCustomSubtitles = false
            preferredSubtitleSelectionApplied = true
            isUserExplicitSubtitleSelection = true
        }
        PersistedSubtitleSelectionType.INTERNAL -> {
            if (subtitleTracks.isNotEmpty()) {
                val restoredSubtitleIndex = findPersistedSubtitleTrackIndex(subtitleTracks, preference)
                if (restoredSubtitleIndex >= 0) {
                    if (useCustomSubtitles) {
                        playerController?.clearExternalSubtitleAndSelect(restoredSubtitleIndex)
                    } else {
                        playerController?.selectSubtitleTrack(restoredSubtitleIndex)
                    }
                    selectedSubtitleIndex = restoredSubtitleIndex
                    selectedAddonSubtitleId = null
                    useCustomSubtitles = false
                    preferredSubtitleSelectionApplied = true
                    isUserExplicitSubtitleSelection = true
                }
            }
        }
        PersistedSubtitleSelectionType.ADDON -> {
            if (!isUserExplicitSubtitleSelection) {
                val fetchKey = addonSubtitleFetchKey.takeUnless {
                    activeSourceUrl.startsWith("file:") && externalSubtitles.isNotEmpty()
                }
                if (fetchKey != null && autoFetchedAddonSubtitlesForKey != fetchKey) return false

                val subtitle = findPersistedAddonSubtitle(addonSubtitles, preference)
                val canRestoreWhileLoading = subtitle != null && (
                    subtitle.url == preference.addonSubtitleUrl ||
                        preference.addonSubtitleAddonName.isNullOrBlank() ||
                        subtitle.addonName.equals(preference.addonSubtitleAddonName, ignoreCase = true)
                    )
                if (isLoadingAddonSubtitles && !canRestoreWhileLoading) return false
                if (subtitle != null) {
                    selectedAddonSubtitleId = subtitle.selectionKey
                    selectedSubtitleIndex = -1
                    useCustomSubtitles = true
                    if (!maybeAutoSyncRestoredSubtitleAtStart(subtitle.url)) { // AutoSync hook
                        attachRuntimeAddonSubtitle(subtitle, AddonSubtitleAttachment.Restored)
                    }
                    preferredSubtitleSelectionApplied = true
                    isUserExplicitSubtitleSelection = true
                }
            }
        }
    }

    trackPreferenceRestoreApplied = audioTracks.isNotEmpty() ||
        (preference.audioTrackId.isNullOrBlank() && preference.audioLanguage.isNullOrBlank() &&
            preference.audioName.isNullOrBlank())
    return true
}

private val sourceResolutionPattern = Regex("""(?i)\b(360|480|540|720|1080|1440|2160)p\b""")
internal fun sourceResolution(label: String): Int? =
    sourceResolutionPattern.findAll(label).map { it.groupValues[1].toInt() }.distinct().singleOrNull()

internal fun PlayerScreenRuntime.refreshTracks() {
    val ctrl = playerController ?: return
    val nativeQualities = ctrl.getVideoQualities()
    if (nativeQualities.size > 1) {
        playerQualityState = PlayerQualitySelectionState(sourceUrl = activeSourceUrl, variants = nativeQualities.map {
            PlayerQualityVariant("native:${it.id}", it.height?.let { height -> "${height}p" }.orEmpty(),
                it.width, it.height, it.bandwidth, it.codec, null, activeSourceUrl, activeSourceUrl, runtimeSupported = true)
        })
        if (!sourceQualityApplied && selectedPlayerQualityId == null && isControllerOnActivePlayback()) {
            val height = sourceResolution(activeStreamTitle)
            val match = nativeQualities.firstOrNull { height != null && it.height == height }
            if (match != null) {
                sourceQualityApplied = true
                if (ctrl.selectVideoQuality(match.id)) selectedPlayerQualityId = "native:${match.id}"
                else sourceQualityApplied = false
            }
        }
    } else if (playerQualityState.variants.any { it.id.startsWith("native:") }) {
        playerQualityState = PlayerQualitySelectionState(sourceUrl = activeSourceUrl)
        selectedPlayerQualityId = null
    }
    val previousAudioIndex = selectedAudioIndex
    audioTracks = ctrl.getAudioTracks()
    val allSubtitleTracks = ctrl.getSubtitleTracks()
    subtitleTracks = allSubtitleTracks
    val selectedAudio = audioTracks.firstOrNull { it.isSelected }
    if (selectedAudio != null) selectedAudioIndex = selectedAudio.index
    val selectedSub = subtitleTracks.firstOrNull { it.isSelected }
    if (selectedSub != null && !useCustomSubtitles) selectedSubtitleIndex = selectedSub.index
    if (!playbackSnapshot.isLoading) {
        hasScannedTextTracksOnce = true
    }

    if (selectedAudioIndex != previousAudioIndex && !isUserExplicitSubtitleSelection) {
        preferredSubtitleSelectionApplied = false
    }

    val subtitlePreferenceReady = restorePersistedTrackPreferenceIfNeeded()

    val preferredAudioTargets = preferredAudioLanguageTargets

    applyPreferredAudioTrack(preferredAudioTargets)

    if (subtitlePreferenceReady && (preferredAudioSelectionApplied || audioTracks.isEmpty())) {
        tryAutoSelectPreferredSubtitleFromAvailableTracks(preferredAudioTargets)
    }

    // The engine may have just switched: restore the selection captured before the switch.
    applyPendingEngineSwitchTrackPreference()
}

private fun PlayerScreenRuntime.tryAutoSelectPreferredSubtitleFromAvailableTracks(
    preferredAudioTargets: List<String>,
) {
    if (isUserExplicitSubtitleSelection || automaticEnglishAttached) return

    val preferredSubtitleTargets = preferredSubtitleTargetsForSettings(playerSettingsUiState)
    val primaryTarget = preferredSubtitleTargets.firstOrNull()
    if (com.nuvio.app.features.settings.NuvioEnhancedSettingsRepository.uiState.value.autoEnglishSubtitles &&
        (primaryTarget == null || primaryTarget == SubtitleLanguageOption.NONE || SubtitleLanguageMatching.matchesLanguageCode(primaryTarget, "en"))) return // coordinated exact-match discovery owns automatic English; no blind addon selection


    if (preferredSubtitleSelectionApplied) {
        val currentSelectedLang = when {
            selectedAddonSubtitle != null -> selectedAddonSubtitle?.language
            selectedSubtitleIndex >= 0 -> subtitleTracks.firstOrNull { it.index == selectedSubtitleIndex }?.language
            else -> null
        }
        val isPrimarySatisfied = primaryTarget != null && currentSelectedLang != null &&
            SubtitleLanguageMatching.matchesLanguageCode(currentSelectedLang, primaryTarget)
        val hasBetterAddonMatch = !isPrimarySatisfied && primaryTarget != null &&
            addonSubtitles.any { SubtitleLanguageMatching.matchesLanguageCode(it.language, primaryTarget) }
        if (!hasBetterAddonMatch) return
    }

    val selectedAudioTrack = audioTracks.firstOrNull { track -> track.index == selectedAudioIndex }
        ?: audioTracks.firstOrNull { it.isSelected }
    val selectionPlan = resolveSubtitleAutoSelectionPlan(
        selectedAudioTrack = selectedAudioTrack,
        preferredAudioTargets = preferredAudioTargets,
        preferredSubtitleTargets = preferredSubtitleTargets,
        useForcedSubtitles = subtitleStyle.useForcedSubtitles,
    )
    if (selectionPlan == null) {
        disableAutomaticSubtitleSelection()
        return
    }
    if (selectionPlan.targets.isEmpty()) {
        disableAutomaticSubtitleSelection()
        preferredSubtitleSelectionApplied = true
        return
    }

    val internalIndex = findPreferredSubtitleTrackIndex(
        tracks = subtitleTracks,
        targets = selectionPlan.targets,
        mode = selectionPlan.mode,
        selectedAudioTrack = selectedAudioTrack,
    )
    if (internalIndex >= 0 && hasScannedTextTracksOnce) {
        val matchedTrack = subtitleTracks[internalIndex]
        val trackVariant = SubtitleLanguageMatching.detectTrackLanguageVariant(
            language = matchedTrack.language,
            name = matchedTrack.label,
            trackId = matchedTrack.id,
        )
        val matchedTargetPosition = selectionPlan.targets.indexOfFirst { target ->
            val normalizedTarget = SubtitleLanguageMatching.normalizeLanguageCode(target)
            trackVariant == normalizedTarget ||
                SubtitleLanguageMatching.matchesLanguageCode(trackVariant, target)
        }
        if (matchedTargetPosition > 0 && isLoadingAddonSubtitles) {
            return
        }
        if (matchedTargetPosition > 0 && !isLoadingAddonSubtitles) {
            val primaryAddonMatch = addonSubtitles.firstOrNull { subtitle ->
                SubtitleLanguageMatching.matchesLanguageCode(subtitle.language, selectionPlan.targets.first())
            }
            if (primaryAddonMatch != null) {
                preferredSubtitleSelectionApplied = true
                selectedAddonSubtitleId = primaryAddonMatch.selectionKey
                selectedSubtitleIndex = -1
                useCustomSubtitles = true
                if (!maybeAutoSyncPreferredSubtitleAtStart(primaryAddonMatch)) { // AutoSync hook
                    attachRuntimeAddonSubtitle(primaryAddonMatch, AddonSubtitleAttachment.Preferred)
                }
                return
            }
        }
        preferredSubtitleSelectionApplied = true
        if (selectedSubtitleIndex != internalIndex || selectedAddonSubtitleId != null) {
            if (useCustomSubtitles) {
                playerController?.clearExternalSubtitleAndSelect(internalIndex)
            } else {
                playerController?.selectSubtitleTrack(internalIndex)
            }
            selectedSubtitleIndex = internalIndex
            selectedAddonSubtitleId = null
            useCustomSubtitles = false
        }
        return
    }

    if (selectionPlan.mode == SubtitleAutoSelectionMode.FORCED_ONLY) {
        val requiredForcedTarget = selectionPlan.targets.firstOrNull() ?: return
        if (!hasScannedTextTracksOnce) return
        if (isLoadingAddonSubtitles) {
            val currentTrack = subtitleTracks.firstOrNull { it.index == selectedSubtitleIndex }
            if (currentTrack != null && !currentTrack.isForced) {
                disableAutomaticSubtitleSelection()
            }
            return
        }
        val forcedAddonMatch = if (selectedAudioTrack != null) {
            addonSubtitles.firstOrNull { subtitle ->
                addonSubtitleIsForced(subtitle) &&
                    addonSubtitleMatchesLanguage(subtitle, requiredForcedTarget) &&
                    addonSubtitleMatchesSelectedAudioLanguage(subtitle, selectedAudioTrack)
            }
        } else {
            null
        }
        preferredSubtitleSelectionApplied = true
        if (forcedAddonMatch != null) {
            selectedAddonSubtitleId = forcedAddonMatch.selectionKey
            selectedSubtitleIndex = -1
            useCustomSubtitles = true
            attachRuntimeAddonSubtitle(forcedAddonMatch)
        } else {
            disableAutomaticSubtitleSelection()
        }
        return
    }

    val selectedAddon = selectedAddonSubtitle
    val selectedAddonMatchesTarget = selectedAddon != null &&
        (!subtitleStyle.useForcedSubtitles || !addonSubtitleIsForced(selectedAddon)) &&
        selectionPlan.targets.any { target ->
            SubtitleLanguageMatching.matchesLanguageCode(selectedAddon.language, target)
        }
    if (selectedAddonMatchesTarget && selectedAddon != null) {
        val selectedMatchesPrimary = SubtitleLanguageMatching.matchesLanguageCode(
            selectedAddon.language,
            selectionPlan.targets.first(),
        )
        if (selectedMatchesPrimary) {
            preferredSubtitleSelectionApplied = true
            maybeAutoSyncPreferredSubtitleAtStart(selectedAddon) // AutoSync hook
            return
        }
    }

    if (!hasScannedTextTracksOnce) return
    if (playbackSnapshot.isLoading) return

    val addonMatch = selectionPlan.targets.firstNotNullOfOrNull { target ->
        addonSubtitles.firstOrNull { subtitle ->
            (!subtitleStyle.useForcedSubtitles || !addonSubtitleIsForced(subtitle)) &&
                SubtitleLanguageMatching.matchesLanguageCode(subtitle.language, target)
        }
    }
    if (addonMatch != null) {
        preferredSubtitleSelectionApplied = true
        selectedAddonSubtitleId = addonMatch.selectionKey
        selectedSubtitleIndex = -1
        useCustomSubtitles = true
        if (!maybeAutoSyncPreferredSubtitleAtStart(addonMatch)) { // AutoSync hook
            attachRuntimeAddonSubtitle(addonMatch, AddonSubtitleAttachment.Preferred)
        }
    } else if (!preferredSubtitleSelectionApplied) {
        disableAutomaticSubtitleSelection()
        // Slower add-ons may still return a match, so only finish once loading is done.
        preferredSubtitleSelectionApplied = !isLoadingAddonSubtitles
    }
}

private fun PlayerScreenRuntime.disableAutomaticSubtitleSelection() {
    if (selectedSubtitleIndex != -1 || subtitleTracks.any { it.isSelected }) {
        playerController?.selectSubtitleTrack(-1)
    }
    selectedSubtitleIndex = -1
    selectedAddonSubtitleId = null
    useCustomSubtitles = false
}
