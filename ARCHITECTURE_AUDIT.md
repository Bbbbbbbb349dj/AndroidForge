# Playback architecture audit — actual checkout

## Modules / platform
settings.gradle.kts includes :composeApp (Kotlin Multiplatform/Compose), :androidApp
(Android host/native integration), :baselineprofile. gradle/libs.versions.toml:
compileSDK37 minor1, targetSDK36, minSDK24. Target device API36 is supported by the
configured target; this is not hardware verification. No JVM/Android SDK is installed
in the local sandbox; GitHub-hosted Java21/Android CI is available.

## Source to first frame
MainAppContent.kt builds PlayerLaunch, stores it in PlayerLaunchStore, navigates
PlayerRoute. features/player/PlayerScreenRuntimeSourceActions.kt resolves source
preparation. PlayerScreenRuntimeUi.kt renders PlatformPlayerSurface via the active
source identity/controller. androidMain features/player/PlayerEngine.android.kt
selects Exo/MPV/VLC/separate CloudStream today (last two are required to be removed).
ExoPlayerSurface builds PlaybackMediaItems, PlatformPlaybackDataSourceFactory,
track selector, extractors, DefaultMediaSourceFactory, load control, player/surface.
Player/Analytics callbacks update snapshots and report readiness/first frame/errors.
PlayerScreenRuntimeEffects.kt and SourceFallback.kt implement recovery/loading state.

## Log ownership
- ResponseHeaderOverridingDataSource.kt PlaybackLoggingDataSource.open/read/close:
  'open ok', expectedBytes, bytesRead, durationMs and request positions.
- PlayerEngine.android.kt AnalyticsListener:onRenderedFirstFrame firstFrame elapsed;
  onVideoDecoderInitialized/onAudioDecoderInitialized decoder acceleration/initMs;
  onLoadError loadError URL/error. These are distinct events; 45ms decoder init is
  not evidence that networking/indexing was fast.
- PlatformPlaybackDataSourceFactory.android.kt logs HTTP data-source creation and
  number of external subtitle metadata entries (not proof of that many downloads).

## Network and media
PlayerPlaybackNetworking.kt owns pooled OkHttp playback client, factories and older
HttpURLConnection probes. Full/playstore PlatformPlaybackDataSourceFactory wrap
Media3 OkHttpDataSource with subtitle request headers, Android DefaultDataSource,
response overrides and logging. PlaybackBuffering.android.kt uses Media3 SimpleCache
and optional native read-ahead; cache currently lacks validator/auth identity audit.
PlayerLibassCompat.kt replaces MatroskaExtractor with AssMatroskaExtractor for libass;
ExoPlayerSurface uses DefaultExtractorsFactory/AutoSync wrappers. The actual ASS
extractor binary must be inspected before claiming deferred-Cues support.
PlaybackMediaItems.android.kt sniffs MIME; must not replace HTTP response validation.
PlayerQualitySelector.kt is common HLS-quality inspection. HlsParameterSetInitDataSource
wraps HLS transport initialization. Seekpreview/ has separate remote frame extraction.
PlaybackSubtitleMime.android.kt startupSubtitleConfigurations currently registers
only local subtitle URIs, so the logged113–115 list is not113 network loads by itself.

## Updater graph (being removed, not flag-disabled)
MainAppContent rememberAppUpdaterController -> AppUpdaterHost -> controller automatic
release check -> AppUpdaterRepository GitHub HTTP -> AndroidAppUpdaterPlatform APK
download/install. NuvioApplication + MainActivity initialise updater platform.
SettingsScreen/Search/Root/About and AppShellComponents/SettingsDestinations pass
callbacks/channel preferences. WhatsNewRepository also fetches GitHub releases and
uses updater cache/preferences; must become offline bundled notes. No updater
WorkManager Worker/schedule/DownloadManager path found in updater sources; do not
invent worker names or cancel unrelated provider/download work.

## Other execution paths requiring subsequent audit
StreamSourceLoader/StreamFetchSupport + CloudStreamRepository + addon repositories;
PlaybackBuffering/LivePlayback/PlaybackReopenRecovery; features/downloads/AndroidDownload*
workers/schedulers; metadata/details/home repositories; subtitle caches/controllers;
MPV/native networking and engine packaging; diagnostics and settings. These are not
all line-reviewed. The per-requirement manifest records remaining scope.
