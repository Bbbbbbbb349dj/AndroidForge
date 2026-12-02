# Dual-interface source audit

> Historical audit checkpoint, superseded by the latest build-without-further-tests instruction. See INTERFACE_REDESIGN_STATUS.md for the implementation follow-up and current build status. No runtime audit pass is claimed.

> **BLOCKED — not a completed visual or functional audit. No APK may be packaged on this evidence.**

This report inventories every detected block-bodied composable in the listed source sets, every declared navigation route, settings-page entry, and dialog/sheet/panel/selector call site. A source reference is not a runtime pass.

## Navigation routes

| Route | Android registration found | Both-mode navigation |
|---|---|---|
| TabsRoute | Yes | Not exercised |
| DetailRoute | Yes | Not exercised |
| PersonDetailRoute | Yes | Not exercised |
| EntityBrowseRoute | Yes | Not exercised |
| SettingsPageRoute | Yes | Not exercised |
| HomescreenSettingsRoute | Yes | Not exercised |
| MetaScreenSettingsRoute | Yes | Not exercised |
| ContinueWatchingSettingsRoute | Yes | Not exercised |
| PartyRoute | Yes | Not exercised |
| DownloadsRoute | Yes | Not exercised |
| DownloadsSettingsRoute | Yes | Not exercised |
| DownloadShowRoute | Yes | Not exercised |
| AddonsSettingsRoute | Yes | Not exercised |
| PluginsSettingsRoute | Yes | Not exercised |
| AccountSettingsRoute | Yes | Not exercised |
| LicensesAttributionsSettingsRoute | Yes | Not exercised |
| WhatsNewSettingsRoute | Yes | Not exercised |
| ProfileEditRoute | Yes | Not exercised |
| CollectionsRoute | Yes | Not exercised |
| CollectionEditorRoute | Yes | Not exercised |
| CollectionEditorPageRoute | Yes | Not exercised |
| FolderDetailRoute | Yes | Not exercised |
| StreamRoute | Yes | Not exercised |
| CatalogRoute | Yes | Not exercised |
| PlayerRoute | Yes | Not exercised |

## Settings destinations

Root, Account, Profile, LicensesAttributions, WhatsNew, Playback, PlaybackPlayer, PlaybackStreamSelection, PlaybackUpNext, PlaybackSkipSegments, PlaybackInterface, PlaybackAudio, PlaybackSubtitles, PlaybackVideo, PlaybackBuffer, PlaybackP2p, Appearance, Streams, Advanced, DebugLogs, Notifications, NuvioEnhanced, Downloads, ContinueWatching, PosterCustomization, ContentDiscovery, Addons, Plugins, CloudStream, MediaServers, MediaServer, Homescreen, MetaScreen, Integrations, TmdbEnrichment, MdbListRatings, Omdb, Debrid, LiveTv, DiscordRpc, TraktAuthentication

Each destination still needs phone/tablet, Modern/Original, back navigation, selected/disabled/error states and persistence checks.

## Screen / UI-file source inventory

**Unreviewed/shared is a gap, not a pass.** Even explicit branches still need visual and interaction acceptance.

| File | Explicit mode branches | Modern bodies | Retained Original bodies | Shared/unreviewed composables |
|---|---:|---:|---:|---:|
| `commonMain/kotlin/com/nuvio/app/App.kt` | 0 | 0 | 0 | 2 |
| `commonMain/kotlin/com/nuvio/app/AppGate.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/AppGateOverlay.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/AppIntroContent.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/AppShellComponents.kt` | 1 | 1 | 1 | 6 |
| `commonMain/kotlin/com/nuvio/app/CatalogDestination.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/DetailsDestinations.kt` | 0 | 0 | 0 | 4 |
| `commonMain/kotlin/com/nuvio/app/DownloadsDestinations.kt` | 0 | 0 | 0 | 2 |
| `commonMain/kotlin/com/nuvio/app/MainAppContent.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/MainTabsDestination.kt` | 0 | 0 | 0 | 3 |
| `commonMain/kotlin/com/nuvio/app/PlayerDestination.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/RootTabHost.kt` | 0 | 0 | 0 | 2 |
| `commonMain/kotlin/com/nuvio/app/SettingsDestinations.kt` | 0 | 0 | 0 | 6 |
| `commonMain/kotlin/com/nuvio/app/StreamDestination.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/StreamLoadingScreen.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/core/i18n/MediaStatusLabel.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/core/ui/AnimatedTheme.kt` | 0 | 0 | 0 | 2 |
| `commonMain/kotlin/com/nuvio/app/core/ui/ArtworkBackdrop.kt` | 0 | 0 | 0 | 2 |
| `commonMain/kotlin/com/nuvio/app/core/ui/ArtworkDominantColor.kt` | 0 | 0 | 0 | 2 |
| `commonMain/kotlin/com/nuvio/app/core/ui/BackdropFocus.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/core/ui/BottomSheet.kt` | 2 | 1 | 1 | 3 |
| `commonMain/kotlin/com/nuvio/app/core/ui/CardDepthEffect.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/core/ui/Chip.kt` | 1 | 1 | 1 | 0 |
| `commonMain/kotlin/com/nuvio/app/core/ui/Components.kt` | 6 | 2 | 6 | 7 |
| `commonMain/kotlin/com/nuvio/app/core/ui/ContinueWatchingActionSheet.kt` | 0 | 0 | 0 | 2 |
| `commonMain/kotlin/com/nuvio/app/core/ui/ContinueWatchingText.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/core/ui/Dialog.kt` | 2 | 1 | 1 | 2 |
| `commonMain/kotlin/com/nuvio/app/core/ui/DisintegrationEffect.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/core/ui/DropdownChip.kt` | 1 | 1 | 1 | 1 |
| `commonMain/kotlin/com/nuvio/app/core/ui/DynamicArtworkBackground.kt` | 0 | 0 | 0 | 2 |
| `commonMain/kotlin/com/nuvio/app/core/ui/FloatingNavigationBar.kt` | 1 | 0 | 0 | 0 |
| `commonMain/kotlin/com/nuvio/app/core/ui/FloatingPrompt.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/core/ui/HeroStretchOverscroll.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/core/ui/KeyboardFocus.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/core/ui/LoadingIndicator.kt` | 1 | 1 | 1 | 0 |
| `commonMain/kotlin/com/nuvio/app/core/ui/MediaActionOverlay.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/core/ui/Menu.kt` | 1 | 1 | 1 | 1 |
| `commonMain/kotlin/com/nuvio/app/core/ui/ModernDesign.kt` | 0 | 6 | 0 | 0 |
| `commonMain/kotlin/com/nuvio/app/core/ui/ModernLayouts.kt` | 0 | 5 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/core/ui/NativeTabBarScrollEffect.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/core/ui/NavigationBar.kt` | 2 | 1 | 0 | 12 |
| `commonMain/kotlin/com/nuvio/app/core/ui/NetworkOfflineCard.kt` | 1 | 1 | 1 | 0 |
| `commonMain/kotlin/com/nuvio/app/core/ui/PlatformInsets.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/core/ui/PosterActionSheet.kt` | 0 | 0 | 0 | 2 |
| `commonMain/kotlin/com/nuvio/app/core/ui/PosterCardStyleCompose.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/core/ui/PosterImagePrefetch.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/core/ui/PosterZoomActionOverlay.kt` | 0 | 0 | 0 | 2 |
| `commonMain/kotlin/com/nuvio/app/core/ui/ProfileMeshBackground.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/core/ui/ProgressBar.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/core/ui/ScreenActivity.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/core/ui/SharedCardStyles.kt` | 0 | 0 | 0 | 2 |
| `commonMain/kotlin/com/nuvio/app/core/ui/ShelfComponents.kt` | 2 | 1 | 2 | 1 |
| `commonMain/kotlin/com/nuvio/app/core/ui/Shimmer.kt` | 0 | 0 | 0 | 3 |
| `commonMain/kotlin/com/nuvio/app/core/ui/Skeleton.kt` | 0 | 0 | 0 | 3 |
| `commonMain/kotlin/com/nuvio/app/core/ui/Slider.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/core/ui/Theme.kt` | 1 | 0 | 0 | 0 |
| `commonMain/kotlin/com/nuvio/app/core/ui/ThemeAccent.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/core/ui/TitleQuickDetailsSheet.kt` | 0 | 0 | 0 | 2 |
| `commonMain/kotlin/com/nuvio/app/core/ui/TokenPreview.kt` | 0 | 0 | 0 | 2 |
| `commonMain/kotlin/com/nuvio/app/core/ui/Tokens.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/core/ui/TrackingListPickerDialog.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/core/ui/VerticalBarPadding.kt` | 0 | 0 | 0 | 2 |
| `commonMain/kotlin/com/nuvio/app/core/ui/background/AppBackground.kt` | 0 | 0 | 0 | 3 |
| `commonMain/kotlin/com/nuvio/app/core/ui/background/AppBackgroundSettings.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/core/ui/glass/LiquidGlass.kt` | 0 | 0 | 0 | 2 |
| `commonMain/kotlin/com/nuvio/app/core/ui/glass/LiquidGlassNavigationSurfaces.kt` | 0 | 0 | 0 | 5 |
| `commonMain/kotlin/com/nuvio/app/core/ui/jelly/JellyTabs.kt` | 0 | 0 | 0 | 3 |
| `commonMain/kotlin/com/nuvio/app/features/addons/AddonsScreen.kt` | 1 | 1 | 0 | 10 |
| `commonMain/kotlin/com/nuvio/app/features/addons/TrackingAddonConsentDialog.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/auth/AuthScreen.kt` | 10 | 10 | 10 | 2 |
| `commonMain/kotlin/com/nuvio/app/features/auth/DeviceLinkAuthSection.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/auth/ServerConnectionDialogs.kt` | 0 | 0 | 0 | 7 |
| `commonMain/kotlin/com/nuvio/app/features/autosync/AutoSyncSyncedLabel.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/catalog/CatalogScreen.kt` | 2 | 2 | 2 | 3 |
| `commonMain/kotlin/com/nuvio/app/features/cloud/TorboxCloudConnectDialog.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/collection/CollectionEditorScreen.kt` | 2 | 2 | 2 | 21 |
| `commonMain/kotlin/com/nuvio/app/features/collection/CollectionManagementScreen.kt` | 1 | 1 | 1 | 3 |
| `commonMain/kotlin/com/nuvio/app/features/collection/FolderDetailScreen.kt` | 2 | 2 | 2 | 6 |
| `commonMain/kotlin/com/nuvio/app/features/details/MetaDetailsScreen.kt` | 0 | 0 | 0 | 6 |
| `commonMain/kotlin/com/nuvio/app/features/details/PersonDetailScreen.kt` | 2 | 2 | 2 | 10 |
| `commonMain/kotlin/com/nuvio/app/features/details/TmdbEntityBrowseScreen.kt` | 0 | 0 | 0 | 10 |
| `commonMain/kotlin/com/nuvio/app/features/details/components/BatchDownloadDialog.kt` | 0 | 0 | 0 | 10 |
| `commonMain/kotlin/com/nuvio/app/features/details/components/CommentDetailSheet.kt` | 0 | 0 | 0 | 2 |
| `commonMain/kotlin/com/nuvio/app/features/details/components/DetailActionButtons.kt` | 0 | 0 | 0 | 7 |
| `commonMain/kotlin/com/nuvio/app/features/details/components/DetailAdditionalInfoSection.kt` | 1 | 1 | 1 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/details/components/DetailCastSection.kt` | 0 | 0 | 0 | 2 |
| `commonMain/kotlin/com/nuvio/app/features/details/components/DetailCommentsSection.kt` | 0 | 0 | 0 | 5 |
| `commonMain/kotlin/com/nuvio/app/features/details/components/DetailEpisodeNavigator.kt` | 0 | 0 | 0 | 7 |
| `commonMain/kotlin/com/nuvio/app/features/details/components/DetailEpisodeRatingMap.kt` | 0 | 0 | 0 | 5 |
| `commonMain/kotlin/com/nuvio/app/features/details/components/DetailFloatingHeader.kt` | 0 | 0 | 0 | 4 |
| `commonMain/kotlin/com/nuvio/app/features/details/components/DetailHero.kt` | 1 | 1 | 1 | 0 |
| `commonMain/kotlin/com/nuvio/app/features/details/components/DetailMetaInfo.kt` | 0 | 0 | 0 | 16 |
| `commonMain/kotlin/com/nuvio/app/features/details/components/DetailPosterRailSection.kt` | 0 | 0 | 0 | 2 |
| `commonMain/kotlin/com/nuvio/app/features/details/components/DetailProductionSection.kt` | 0 | 0 | 0 | 2 |
| `commonMain/kotlin/com/nuvio/app/features/details/components/DetailSection.kt` | 2 | 2 | 2 | 0 |
| `commonMain/kotlin/com/nuvio/app/features/details/components/DetailSeriesContent.kt` | 1 | 1 | 1 | 18 |
| `commonMain/kotlin/com/nuvio/app/features/details/components/DetailTrailersSection.kt` | 0 | 0 | 0 | 2 |
| `commonMain/kotlin/com/nuvio/app/features/details/components/EpisodeAvailabilityBadge.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/details/components/EpisodeWatchedActionSheet.kt` | 0 | 0 | 0 | 4 |
| `commonMain/kotlin/com/nuvio/app/features/details/components/ExpandableDescription.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/details/components/TabletDetailHero.kt` | 1 | 1 | 1 | 3 |
| `commonMain/kotlin/com/nuvio/app/features/details/components/TrailerPlayerPopup.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/downloads/DeviceStorageBar.kt` | 0 | 0 | 0 | 2 |
| `commonMain/kotlin/com/nuvio/app/features/downloads/DownloadActionSheet.kt` | 0 | 0 | 0 | 2 |
| `commonMain/kotlin/com/nuvio/app/features/downloads/DownloadArtwork.kt` | 0 | 0 | 0 | 3 |
| `commonMain/kotlin/com/nuvio/app/features/downloads/DownloadComponents.kt` | 0 | 0 | 0 | 5 |
| `commonMain/kotlin/com/nuvio/app/features/downloads/DownloadDeleteConfirmation.kt` | 0 | 0 | 0 | 2 |
| `commonMain/kotlin/com/nuvio/app/features/downloads/DownloadDisplay.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/downloads/DownloadRows.kt` | 1 | 0 | 0 | 8 |
| `commonMain/kotlin/com/nuvio/app/features/downloads/DownloadSpeeds.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/downloads/DownloadStatusTexts.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/downloads/DownloadsQueueDialog.kt` | 2 | 2 | 2 | 11 |
| `commonMain/kotlin/com/nuvio/app/features/downloads/DownloadsScreen.kt` | 5 | 3 | 3 | 4 |
| `commonMain/kotlin/com/nuvio/app/features/home/HomeEpisodeShuffle.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/home/HomeHeroMetaRepository.kt` | 0 | 0 | 0 | 2 |
| `commonMain/kotlin/com/nuvio/app/features/home/HomeScreen.kt` | 1 | 0 | 0 | 0 |
| `commonMain/kotlin/com/nuvio/app/features/home/HomeScrollPosition.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/home/components/HomeCatalogSection.kt` | 0 | 0 | 0 | 2 |
| `commonMain/kotlin/com/nuvio/app/features/home/components/HomeCollectionRowSection.kt` | 0 | 0 | 0 | 3 |
| `commonMain/kotlin/com/nuvio/app/features/home/components/HomeContinueWatchingSection.kt` | 3 | 4 | 2 | 11 |
| `commonMain/kotlin/com/nuvio/app/features/home/components/HomeHeroMetaRows.kt` | 0 | 0 | 0 | 4 |
| `commonMain/kotlin/com/nuvio/app/features/home/components/HomeHeroSection.kt` | 1 | 1 | 1 | 3 |
| `commonMain/kotlin/com/nuvio/app/features/home/components/HomePosterCard.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/home/components/HomePremiumSections.kt` | 0 | 0 | 0 | 23 |
| `commonMain/kotlin/com/nuvio/app/features/home/components/HomeSkeletonLoading.kt` | 0 | 0 | 0 | 5 |
| `commonMain/kotlin/com/nuvio/app/features/home/components/HomeStateCards.kt` | 1 | 0 | 0 | 0 |
| `commonMain/kotlin/com/nuvio/app/features/home/components/PosterGrid.kt` | 1 | 1 | 1 | 3 |
| `commonMain/kotlin/com/nuvio/app/features/library/LibraryCategories.kt` | 0 | 0 | 0 | 2 |
| `commonMain/kotlin/com/nuvio/app/features/library/LibraryDownloadedContent.kt` | 0 | 0 | 0 | 5 |
| `commonMain/kotlin/com/nuvio/app/features/library/LibraryDownloadsButton.kt` | 0 | 0 | 0 | 3 |
| `commonMain/kotlin/com/nuvio/app/features/library/LibraryEnhancedSections.kt` | 0 | 0 | 0 | 3 |
| `commonMain/kotlin/com/nuvio/app/features/library/LibraryListEditor.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/library/LibraryListManagementButton.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/library/LibraryListManagementDialog.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/library/LibraryListRows.kt` | 1 | 0 | 0 | 0 |
| `commonMain/kotlin/com/nuvio/app/features/library/LibrarySavedContent.kt` | 0 | 0 | 0 | 3 |
| `commonMain/kotlin/com/nuvio/app/features/library/LibraryScreen.kt` | 5 | 4 | 4 | 23 |
| `commonMain/kotlin/com/nuvio/app/features/library/LibrarySectionTitles.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/library/LibrarySortEffect.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/library/LibrarySortFilterSheet.kt` | 0 | 0 | 0 | 4 |
| `commonMain/kotlin/com/nuvio/app/features/library/TrackingMembershipRemovalConfirmation.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/livetv/LiveTvEpgUi.kt` | 0 | 0 | 0 | 5 |
| `commonMain/kotlin/com/nuvio/app/features/livetv/LiveTvFilterPanelRow.kt` | 0 | 0 | 0 | 6 |
| `commonMain/kotlin/com/nuvio/app/features/livetv/LiveTvGuide.kt` | 0 | 0 | 0 | 3 |
| `commonMain/kotlin/com/nuvio/app/features/livetv/LiveTvOnDemand.kt` | 0 | 0 | 0 | 4 |
| `commonMain/kotlin/com/nuvio/app/features/livetv/LiveTvScreen.kt` | 2 | 2 | 2 | 12 |
| `commonMain/kotlin/com/nuvio/app/features/livetv/LiveTvSports.kt` | 0 | 0 | 0 | 5 |
| `commonMain/kotlin/com/nuvio/app/features/p2p/P2pConsentDialog.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/p2p/P2pPlayerOverlays.kt` | 0 | 0 | 0 | 2 |
| `commonMain/kotlin/com/nuvio/app/features/party/PartyChatContent.kt` | 0 | 0 | 0 | 11 |
| `commonMain/kotlin/com/nuvio/app/features/party/PartyCode.kt` | 0 | 0 | 0 | 4 |
| `commonMain/kotlin/com/nuvio/app/features/party/PartyCompanionScreen.kt` | 0 | 0 | 0 | 3 |
| `commonMain/kotlin/com/nuvio/app/features/party/PartyDetails.kt` | 0 | 0 | 0 | 12 |
| `commonMain/kotlin/com/nuvio/app/features/party/PartyPanel.kt` | 0 | 0 | 0 | 6 |
| `commonMain/kotlin/com/nuvio/app/features/party/PartyScreen.kt` | 1 | 1 | 1 | 9 |
| `commonMain/kotlin/com/nuvio/app/features/party/PartyUi.kt` | 0 | 0 | 0 | 7 |
| `commonMain/kotlin/com/nuvio/app/features/player/AnimeEnhancementControls.kt` | 0 | 0 | 0 | 4 |
| `commonMain/kotlin/com/nuvio/app/features/player/AudioTrackModal.kt` | 1 | 1 | 1 | 7 |
| `commonMain/kotlin/com/nuvio/app/features/player/FoldControls.kt` | 0 | 0 | 0 | 9 |
| `commonMain/kotlin/com/nuvio/app/features/player/InternetSubtitleSearch.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/player/IosVideoSettingsModal.kt` | 0 | 0 | 0 | 3 |
| `commonMain/kotlin/com/nuvio/app/features/player/MiniPlayer.kt` | 0 | 0 | 0 | 3 |
| `commonMain/kotlin/com/nuvio/app/features/player/ModernPlayerChrome.kt` | 0 | 1 | 0 | 0 |
| `commonMain/kotlin/com/nuvio/app/features/player/NuvioAudioTrackModal.kt` | 1 | 1 | 1 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/player/OpeningOverlay.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/player/ParentalGuideOverlay.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/player/PlaybackInfoModal.kt` | 0 | 0 | 0 | 4 |
| `commonMain/kotlin/com/nuvio/app/features/player/PlayerBadges.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/player/PlayerBottomActionRow.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/player/PlayerChapters.kt` | 0 | 0 | 0 | 3 |
| `commonMain/kotlin/com/nuvio/app/features/player/PlayerChaptersPanel.kt` | 1 | 1 | 1 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/player/PlayerClockEndTimeOverlay.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/player/PlayerControlActions.kt` | 0 | 0 | 0 | 6 |
| `commonMain/kotlin/com/nuvio/app/features/player/PlayerControls.kt` | 2 | 2 | 1 | 15 |
| `commonMain/kotlin/com/nuvio/app/features/player/PlayerDiscTitlesPanel.kt` | 0 | 0 | 0 | 2 |
| `commonMain/kotlin/com/nuvio/app/features/player/PlayerEndTime.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/player/PlayerEpisodesPanel.kt` | 1 | 1 | 1 | 4 |
| `commonMain/kotlin/com/nuvio/app/features/player/PlayerFeatureActions.kt` | 0 | 0 | 0 | 3 |
| `commonMain/kotlin/com/nuvio/app/features/player/PlayerGestureOverlay.kt` | 0 | 0 | 0 | 2 |
| `commonMain/kotlin/com/nuvio/app/features/player/PlayerLayout.kt` | 0 | 0 | 0 | 3 |
| `commonMain/kotlin/com/nuvio/app/features/player/PlayerLiveChannelsPanel.kt` | 0 | 0 | 0 | 8 |
| `commonMain/kotlin/com/nuvio/app/features/player/PlayerLoadingStatus.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/player/PlayerOverlayScaffold.kt` | 1 | 1 | 1 | 0 |
| `commonMain/kotlin/com/nuvio/app/features/player/PlayerOverlays.kt` | 0 | 0 | 0 | 3 |
| `commonMain/kotlin/com/nuvio/app/features/player/PlayerPlatformEffects.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/player/PlayerQualityPanel.kt` | 1 | 1 | 1 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/player/PlayerScreen.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/player/PlayerScreenContent.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/player/PlayerScreenModalHosts.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/player/PlayerScreenRuntimeParty.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/player/PlayerSidePanel.kt` | 3 | 3 | 3 | 3 |
| `commonMain/kotlin/com/nuvio/app/features/player/PlayerSourcesPanel.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/player/PlayerSpeedPopup.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/player/PlayerStreamList.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/player/PlayerTimeline.kt` | 0 | 0 | 0 | 4 |
| `commonMain/kotlin/com/nuvio/app/features/player/PlayerTitleArtwork.kt` | 0 | 0 | 0 | 2 |
| `commonMain/kotlin/com/nuvio/app/features/player/StreamInfoOverlay.kt` | 0 | 0 | 0 | 5 |
| `commonMain/kotlin/com/nuvio/app/features/player/StyledSubtitle.kt` | 0 | 0 | 0 | 3 |
| `commonMain/kotlin/com/nuvio/app/features/player/SubtitleAppearanceControls.kt` | 0 | 0 | 0 | 4 |
| `commonMain/kotlin/com/nuvio/app/features/player/SubtitleAudioModels.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/player/SubtitleFontPicker.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/player/SubtitleFonts.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/player/SubtitleModal.kt` | 2 | 2 | 2 | 4 |
| `commonMain/kotlin/com/nuvio/app/features/player/SubtitleStylePanel.kt` | 1 | 1 | 1 | 8 |
| `commonMain/kotlin/com/nuvio/app/features/player/SubtitleSyncByEarCard.kt` | 0 | 0 | 0 | 2 |
| `commonMain/kotlin/com/nuvio/app/features/player/seekpreview/SeekPreviewController.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/player/seekpreview/SeekPreviewOverlay.kt` | 0 | 0 | 0 | 2 |
| `commonMain/kotlin/com/nuvio/app/features/player/skip/MovieRecommendationCard.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/player/skip/NextEpisodeCard.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/player/skip/SkipIntroButton.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/player/skip/SubmitIntroDialog.kt` | 0 | 0 | 0 | 3 |
| `commonMain/kotlin/com/nuvio/app/features/profiles/AvatarPicker.kt` | 0 | 0 | 0 | 2 |
| `commonMain/kotlin/com/nuvio/app/features/profiles/PinEntryDialog.kt` | 0 | 0 | 0 | 3 |
| `commonMain/kotlin/com/nuvio/app/features/profiles/ProfileBackgroundBackdrop.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/profiles/ProfileBackgroundPicker.kt` | 0 | 0 | 0 | 2 |
| `commonMain/kotlin/com/nuvio/app/features/profiles/ProfileEditScreen.kt` | 2 | 0 | 0 | 3 |
| `commonMain/kotlin/com/nuvio/app/features/profiles/ProfilePinEntry.kt` | 0 | 0 | 0 | 2 |
| `commonMain/kotlin/com/nuvio/app/features/profiles/ProfilePopupContent.kt` | 0 | 0 | 0 | 2 |
| `commonMain/kotlin/com/nuvio/app/features/profiles/ProfileRemoteBackgroundImage.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/profiles/ProfileSelectionScreen.kt` | 1 | 1 | 1 | 2 |
| `commonMain/kotlin/com/nuvio/app/features/profiles/ProfileSwitcherTab.kt` | 0 | 0 | 0 | 5 |
| `commonMain/kotlin/com/nuvio/app/features/ratings/UserRatingSheet.kt` | 0 | 0 | 0 | 7 |
| `commonMain/kotlin/com/nuvio/app/features/ratings/UserRatingStars.kt` | 0 | 0 | 0 | 3 |
| `commonMain/kotlin/com/nuvio/app/features/search/SearchDiscoverContent.kt` | 0 | 0 | 0 | 3 |
| `commonMain/kotlin/com/nuvio/app/features/search/SearchEnhancements.kt` | 0 | 0 | 0 | 2 |
| `commonMain/kotlin/com/nuvio/app/features/search/SearchScreen.kt` | 2 | 0 | 0 | 2 |
| `commonMain/kotlin/com/nuvio/app/features/settings/AccountSettingsPage.kt` | 0 | 0 | 0 | 3 |
| `commonMain/kotlin/com/nuvio/app/features/settings/AdvancedSettingsPage.kt` | 0 | 0 | 0 | 3 |
| `commonMain/kotlin/com/nuvio/app/features/settings/AniListProviderCard.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/settings/AppBackgroundSettingsSection.kt` | 0 | 0 | 0 | 2 |
| `commonMain/kotlin/com/nuvio/app/features/settings/AppBrandWordmark.kt` | 0 | 0 | 0 | 3 |
| `commonMain/kotlin/com/nuvio/app/features/settings/AppIconPicker.kt` | 0 | 0 | 0 | 6 |
| `commonMain/kotlin/com/nuvio/app/features/settings/AppearanceSettingsPage.kt` | 0 | 0 | 0 | 10 |
| `commonMain/kotlin/com/nuvio/app/features/settings/AppearanceThemePicker.kt` | 0 | 0 | 0 | 3 |
| `commonMain/kotlin/com/nuvio/app/features/settings/AutoSkipSegmentSelectionDialog.kt` | 0 | 0 | 0 | 2 |
| `commonMain/kotlin/com/nuvio/app/features/settings/AutoSyncPlaybackSettings.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/settings/ContinueWatchingSettingsPage.kt` | 0 | 0 | 0 | 4 |
| `commonMain/kotlin/com/nuvio/app/features/settings/CustomThemeEditor.kt` | 0 | 0 | 0 | 2 |
| `commonMain/kotlin/com/nuvio/app/features/settings/CustomThemePreview.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/settings/DebridSettingsPage.kt` | 0 | 0 | 0 | 10 |
| `commonMain/kotlin/com/nuvio/app/features/settings/DebugLogsSettingsPage.kt` | 0 | 0 | 0 | 5 |
| `commonMain/kotlin/com/nuvio/app/features/settings/DiscordRpcSettingsPage.kt` | 0 | 0 | 0 | 8 |
| `commonMain/kotlin/com/nuvio/app/features/settings/DownloadsSettingsPage.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/settings/DownloadsSettingsScreen.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/settings/HomescreenSettingsPage.kt` | 0 | 0 | 0 | 5 |
| `commonMain/kotlin/com/nuvio/app/features/settings/InterfaceStyleSettings.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/settings/LayoutSettingsPage.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/settings/LegacyPlayerButtonsSettingsDialog.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/settings/LicensesAttributionsPage.kt` | 0 | 0 | 0 | 9 |
| `commonMain/kotlin/com/nuvio/app/features/settings/LiveTvSettingsPage.kt` | 0 | 0 | 0 | 7 |
| `commonMain/kotlin/com/nuvio/app/features/settings/MdbListLibraryListsPicker.kt` | 0 | 0 | 0 | 4 |
| `commonMain/kotlin/com/nuvio/app/features/settings/MdbListProviderCard.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/settings/MdbListSettingsPage.kt` | 0 | 0 | 0 | 3 |
| `commonMain/kotlin/com/nuvio/app/features/settings/MediaServerSettingsPage.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/settings/MemberBrandWordmark.kt` | 0 | 0 | 0 | 4 |
| `commonMain/kotlin/com/nuvio/app/features/settings/MetaScreenSettingsPage.kt` | 0 | 0 | 0 | 5 |
| `commonMain/kotlin/com/nuvio/app/features/settings/NavigationBarPreview.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/settings/NavigationBarSettingsSheet.kt` | 0 | 0 | 0 | 8 |
| `commonMain/kotlin/com/nuvio/app/features/settings/NotificationsSettingsPage.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/settings/NuvioEnhancedSettingsPage.kt` | 0 | 0 | 0 | 6 |
| `commonMain/kotlin/com/nuvio/app/features/settings/OmdbSettingsPage.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/settings/PlaybackAudioSettings.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/settings/PlaybackBufferSettings.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/settings/PlaybackInterfaceSettings.kt` | 0 | 0 | 0 | 3 |
| `commonMain/kotlin/com/nuvio/app/features/settings/PlaybackP2pSettings.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/settings/PlaybackPlayerSettings.kt` | 0 | 0 | 0 | 4 |
| `commonMain/kotlin/com/nuvio/app/features/settings/PlaybackSettingsComponents.kt` | 0 | 0 | 0 | 3 |
| `commonMain/kotlin/com/nuvio/app/features/settings/PlaybackSettingsDialogs.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/settings/PlaybackSettingsPage.kt` | 0 | 0 | 0 | 12 |
| `commonMain/kotlin/com/nuvio/app/features/settings/PlaybackSkipSettings.kt` | 0 | 0 | 0 | 4 |
| `commonMain/kotlin/com/nuvio/app/features/settings/PlaybackStreamDialogs.kt` | 0 | 0 | 0 | 4 |
| `commonMain/kotlin/com/nuvio/app/features/settings/PlaybackStreamSettings.kt` | 0 | 0 | 0 | 2 |
| `commonMain/kotlin/com/nuvio/app/features/settings/PlaybackSubtitleSettings.kt` | 0 | 0 | 0 | 5 |
| `commonMain/kotlin/com/nuvio/app/features/settings/PlaybackUpNextSettings.kt` | 0 | 0 | 0 | 3 |
| `commonMain/kotlin/com/nuvio/app/features/settings/PlaybackVideoSettings.kt` | 0 | 0 | 0 | 2 |
| `commonMain/kotlin/com/nuvio/app/features/settings/PlayerControlThemeSettings.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/settings/PlayerToolbarSettingsDialog.kt` | 0 | 0 | 0 | 3 |
| `commonMain/kotlin/com/nuvio/app/features/settings/PlexSignInSheet.kt` | 0 | 0 | 0 | 8 |
| `commonMain/kotlin/com/nuvio/app/features/settings/PosterCustomizationSettingsPage.kt` | 0 | 0 | 0 | 9 |
| `commonMain/kotlin/com/nuvio/app/features/settings/ProfileInsightsSettingsPage.kt` | 0 | 0 | 0 | 21 |
| `commonMain/kotlin/com/nuvio/app/features/settings/PublicMetaDbProviderCard.kt` | 0 | 0 | 0 | 2 |
| `commonMain/kotlin/com/nuvio/app/features/settings/RatingsSettings.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/settings/ServerSignInParts.kt` | 0 | 0 | 0 | 6 |
| `commonMain/kotlin/com/nuvio/app/features/settings/ServerSignInSheet.kt` | 0 | 0 | 0 | 3 |
| `commonMain/kotlin/com/nuvio/app/features/settings/SettingsComponents.kt` | 5 | 3 | 2 | 7 |
| `commonMain/kotlin/com/nuvio/app/features/settings/SettingsConfigBackupSection.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/settings/SettingsFullScreenPages.kt` | 0 | 0 | 0 | 6 |
| `commonMain/kotlin/com/nuvio/app/features/settings/SettingsRootPage.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/settings/SettingsScreen.kt` | 0 | 0 | 0 | 6 |
| `commonMain/kotlin/com/nuvio/app/features/settings/SettingsSearch.kt` | 0 | 0 | 0 | 4 |
| `commonMain/kotlin/com/nuvio/app/features/settings/SettingsSecretTextField.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/settings/SiloSignInSheet.kt` | 0 | 0 | 0 | 7 |
| `commonMain/kotlin/com/nuvio/app/features/settings/SimklSyncInfoDialog.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/settings/StreamsSettingsPage.kt` | 0 | 0 | 0 | 8 |
| `commonMain/kotlin/com/nuvio/app/features/settings/SubtitleAppearanceSettings.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/settings/ThemeColorPicker.kt` | 0 | 0 | 0 | 2 |
| `commonMain/kotlin/com/nuvio/app/features/settings/TmdbSettingsPage.kt` | 0 | 0 | 0 | 3 |
| `commonMain/kotlin/com/nuvio/app/features/settings/TrackingDeviceCodeSheet.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/settings/TrackingProviderCards.kt` | 0 | 0 | 0 | 9 |
| `commonMain/kotlin/com/nuvio/app/features/settings/TrackingSettingsPage.kt` | 0 | 0 | 0 | 11 |
| `commonMain/kotlin/com/nuvio/app/features/settings/UpdateChannelSettings.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/settings/WeTrakrProviderCard.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/shuffle/EpisodeShuffleSheet.kt` | 0 | 0 | 0 | 2 |
| `commonMain/kotlin/com/nuvio/app/features/shuffle/ShuffleBadge.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/streams/PlaybackAvailability.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/streams/ProviderFilterRow.kt` | 0 | 0 | 0 | 6 |
| `commonMain/kotlin/com/nuvio/app/features/streams/SmartStreamControls.kt` | 0 | 0 | 0 | 19 |
| `commonMain/kotlin/com/nuvio/app/features/streams/SmartStreamLabels.kt` | 0 | 0 | 0 | 2 |
| `commonMain/kotlin/com/nuvio/app/features/streams/StreamBadgeChip.kt` | 0 | 0 | 0 | 4 |
| `commonMain/kotlin/com/nuvio/app/features/streams/StreamCard.kt` | 1 | 1 | 1 | 4 |
| `commonMain/kotlin/com/nuvio/app/features/streams/StreamsScreen.kt` | 0 | 0 | 0 | 16 |
| `commonMain/kotlin/com/nuvio/app/features/streams/StreamsTabletLayout.kt` | 0 | 0 | 0 | 4 |
| `commonMain/kotlin/com/nuvio/app/features/trailer/TrailerPlayer.kt` | 0 | 0 | 0 | 2 |
| `commonMain/kotlin/com/nuvio/app/features/trailer/TrailerPlayerControls.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/updater/AppUpdater.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/updater/AppUpdaterBanner.kt` | 0 | 0 | 0 | 4 |
| `commonMain/kotlin/com/nuvio/app/features/watchprogress/AirDateUtils.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/features/whatsnew/WhatsNewScreen.kt` | 0 | 0 | 0 | 7 |
| `commonMain/kotlin/com/nuvio/app/navigation/PosterNavigationArtwork.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/navigation/PosterNavigationMotion.kt` | 0 | 0 | 0 | 1 |
| `commonMain/kotlin/com/nuvio/app/navigation/PosterNavigationTransition.kt` | 0 | 0 | 0 | 1 |
| `fullCommonMain/kotlin/com/nuvio/app/features/plugins/CloudStreamRepositoryBrowser.kt` | 3 | 1 | 0 | 1 |
| `fullCommonMain/kotlin/com/nuvio/app/features/plugins/CloudStreamSettingsSection.kt` | 3 | 3 | 3 | 6 |
| `fullCommonMain/kotlin/com/nuvio/app/features/plugins/PluginSettingsDialog.kt` | 0 | 0 | 0 | 1 |
| `fullCommonMain/kotlin/com/nuvio/app/features/plugins/PluginsSettingsScreen.kt` | 0 | 0 | 0 | 1 |
| `androidMain/kotlin/com/nuvio/app/core/ui/NuvioAsyncImage.android.kt` | 0 | 0 | 0 | 1 |
| `androidMain/kotlin/com/nuvio/app/core/ui/PlatformBackHandler.android.kt` | 0 | 0 | 0 | 1 |
| `androidMain/kotlin/com/nuvio/app/core/ui/PlatformInsets.android.kt` | 0 | 0 | 0 | 1 |
| `androidMain/kotlin/com/nuvio/app/core/ui/background/AppBackgroundPlatform.android.kt` | 0 | 0 | 0 | 1 |
| `androidMain/kotlin/com/nuvio/app/features/autosync/AutoSyncLibmpvCoordinator.android.kt` | 0 | 0 | 0 | 1 |
| `androidMain/kotlin/com/nuvio/app/features/autosync/AutoSyncPlayerEngineController.android.kt` | 0 | 0 | 0 | 1 |
| `androidMain/kotlin/com/nuvio/app/features/discord/DiscordRpcPlatform.android.kt` | 0 | 0 | 0 | 1 |
| `androidMain/kotlin/com/nuvio/app/features/livetv/LiveTvPlaylistFilePicker.android.kt` | 0 | 0 | 0 | 1 |
| `androidMain/kotlin/com/nuvio/app/features/player/AudioOutputKey.android.kt` | 0 | 0 | 0 | 1 |
| `androidMain/kotlin/com/nuvio/app/features/player/ExoNightMode.android.kt` | 0 | 0 | 0 | 1 |
| `androidMain/kotlin/com/nuvio/app/features/player/ExternalPlayerLauncherEffect.android.kt` | 0 | 0 | 0 | 1 |
| `androidMain/kotlin/com/nuvio/app/features/player/PlayerCastBridge.android.kt` | 0 | 0 | 0 | 2 |
| `androidMain/kotlin/com/nuvio/app/features/player/PlayerDeviceStatus.android.kt` | 0 | 0 | 0 | 1 |
| `androidMain/kotlin/com/nuvio/app/features/player/PlayerEngine.android.kt` | 0 | 0 | 0 | 3 |
| `androidMain/kotlin/com/nuvio/app/features/player/PlayerLiquidGlass.android.kt` | 0 | 0 | 0 | 1 |
| `androidMain/kotlin/com/nuvio/app/features/player/PlayerPlatformEffects.android.kt` | 0 | 0 | 0 | 7 |
| `androidMain/kotlin/com/nuvio/app/features/player/SubtitleFonts.android.kt` | 0 | 0 | 0 | 1 |
| `androidMain/kotlin/com/nuvio/app/features/player/VlcPlayerSurface.android.kt` | 0 | 0 | 0 | 1 |
| `androidMain/kotlin/com/nuvio/app/features/profiles/ProfileImagePicker.android.kt` | 0 | 0 | 0 | 1 |
| `androidMain/kotlin/com/nuvio/app/features/settings/DownloadsSettingsPage.android.kt` | 0 | 0 | 0 | 1 |
| `androidMain/kotlin/com/nuvio/app/features/settings/SettingsConfigFileLauncher.android.kt` | 0 | 0 | 0 | 1 |
| `androidFull/kotlin/com/nuvio/app/features/details/components/HeroTrailerPlayerSurface.android.kt` | 0 | 0 | 0 | 1 |
| `androidFull/kotlin/com/nuvio/app/features/player/CloudStreamPlayerSurface.android.kt` | 0 | 0 | 0 | 1 |
| `androidPlaystore/kotlin/com/nuvio/app/features/details/components/HeroTrailerPlayerSurface.android.kt` | 0 | 0 | 0 | 1 |
| `androidPlaystore/kotlin/com/nuvio/app/features/player/CloudStreamPlayerSurface.android.kt` | 0 | 0 | 0 | 1 |
| `iosMain/kotlin/com/nuvio/app/core/ui/NativeBottomSheet.ios.kt` | 0 | 0 | 0 | 1 |
| `iosMain/kotlin/com/nuvio/app/core/ui/NuvioAsyncImage.ios.kt` | 0 | 0 | 0 | 2 |
| `iosMain/kotlin/com/nuvio/app/core/ui/PlatformInsets.ios.kt` | 0 | 0 | 0 | 2 |
| `iosMain/kotlin/com/nuvio/app/core/ui/SkiaAnimatedImage.ios.kt` | 0 | 0 | 0 | 1 |
| `iosMain/kotlin/com/nuvio/app/core/ui/background/AppBackgroundPlatform.ios.kt` | 0 | 0 | 0 | 1 |
| `iosMain/kotlin/com/nuvio/app/features/discord/DiscordRpcPlatform.ios.kt` | 0 | 0 | 0 | 1 |
| `iosMain/kotlin/com/nuvio/app/features/livetv/LiveTvPlaylistFilePicker.ios.kt` | 0 | 0 | 0 | 1 |
| `iosMain/kotlin/com/nuvio/app/features/player/ExternalPlayerLauncherEffect.ios.kt` | 0 | 0 | 0 | 1 |
| `iosMain/kotlin/com/nuvio/app/features/player/PlayerDeviceStatus.ios.kt` | 0 | 0 | 0 | 1 |
| `iosMain/kotlin/com/nuvio/app/features/player/PlayerEngine.ios.kt` | 0 | 0 | 0 | 1 |
| `iosMain/kotlin/com/nuvio/app/features/player/PlayerPlatformEffects.ios.kt` | 0 | 0 | 0 | 4 |
| `iosMain/kotlin/com/nuvio/app/features/player/SubtitleFonts.ios.kt` | 0 | 0 | 0 | 1 |
| `iosMain/kotlin/com/nuvio/app/features/profiles/ProfileImagePicker.ios.kt` | 0 | 0 | 0 | 1 |
| `iosMain/kotlin/com/nuvio/app/features/settings/DownloadsSettingsPage.ios.kt` | 0 | 0 | 0 | 1 |
| `iosMain/kotlin/com/nuvio/app/features/settings/SettingsConfigFileLauncher.ios.kt` | 0 | 0 | 0 | 1 |
| `iosFull/kotlin/com/nuvio/app/features/details/components/HeroTrailerPlayerSurface.ios.kt` | 0 | 0 | 0 | 1 |
| `iosAppStore/kotlin/com/nuvio/app/features/details/components/HeroTrailerPlayerSurface.ios.kt` | 0 | 0 | 0 | 1 |

## Retained Original bodies

Compared 77 separated function bodies with `850b366` (overloads matched by parameter names).
Exact-body matches: 77.

Body differences / unresolved matches must be reviewed; they are not silently accepted:


## Modal / panel / selector inventory

411 lexical call sites recorded with file/line/owner in `INTERFACE_SOURCE_AUDIT.json`. Every site is **not exercised** until a runtime scenario is recorded.

## Limits

- Lexical inventory, not a Kotlin-resolved call graph.
- Shared primitives do not establish a complete screen redesign.
- Native XML/SwiftUI, embedded third-party views and OS-owned prompts need separate runtime review; this inventory covers app-package Kotlin composables only.
- Exact original body matches do not establish original rendering: callees/theme can differ.
- Callback invocation, hit testing, state restoration, persistence across process death and A/V require runtime tests.
