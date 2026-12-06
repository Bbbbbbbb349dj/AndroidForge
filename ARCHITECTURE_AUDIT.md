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
selects Exo/MPV. Embedded VLC and the separate CloudStream engine were removed in99d704d.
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

## Implemented media response boundary
`PlayerPlaybackNetworking.playbackHttpClient` now installs
`MediaResponseValidationInterceptor`: after final redirect and before OkHttpDataSource
returns bytes to the extractor/cache. Common `MediaResponseValidation` uses Long
positions, validates 206 Content-Range and lengths, refuses a 200 nonzero range and
an oversized/unknown-length bounded 200 response (no whole-file index fallback).
At offset zero only, up to 512 bytes are peeked non-destructively to reject confirmed
HTML/JSON/XML errors independently of declared MIME. Unknown legitimate formats,
HLS/DASH/TTML/ASS/VTT/SRT remain for their actual parsers. Body EOF checks distinguish
truncation; genuine HTTP errors remain Media3 HTTP errors. `PlaybackErrorMessages`
exposes source-validation failures without presenting them as codec failures.

A network interceptor rejects HTTPS downgrades and removes Authorization,
Proxy-Authorization and Cookie on cross-origin media redirects. Normal TLS trust
and same-origin provider headers remain intact. The legacy HttpURLConnection and
YouTube-specific paths have NOT yet been unified; the new checks do not constitute
completion of request5/7/11 across all engines.

`PlaybackNetworkEvents` reports actual per-call DNS, connect(includingTLS), TLS,
request-to-response-header latency, body-consumption interval/bytes and total time
with connection reuse/protocol and opaque IDs. Body rate includes consumer stalls;
it is not a pure link-capacity estimate. Header TTFB is not asserted to be first
video-byte latency. Failed-attempt phase accounting and first-body-byte timing
still need expansion. No signed URL/header/body content is emitted by these events.

## Native adaptive quality reuse (implementation, execution pending)
Inspection found that `PlayerEngineController.getVideoQualities/selectVideoQuality`
had defaults but **no real engine overrides**. Implemented Media3 runtime-supported
track enumeration and real `TrackSelectionOverride` selection on the prepared
player in `ExoNativeVideoQuality.kt`, wired through the actual Exo controller.
`refreshTracks` already maps native tracks into the existing panel; the HLS quality
effect now skips its duplicate HTTP inspection when the active controller supports
native track selection. Thus Android Exo HLS/DASH retain the maintained Media3
parser, renditions and native ABR, instead of rewriting the master for labels.
`playbackUrlFor(Auto)` retains the adaptive source rather than a recommended variant.
Removed the `AV1 => software` guess and highest-resolution recommendation from
common metadata-only inspection. Native support comes from Media3 Tracks.Group's
runtime support, not an assumption about the Moto SoC. Full per-profile hardware/
thermal capability database and cross-engine cache/dedup remain unfinished.

Source API checked against androidx/media tag1.8.0:
`libraries/common/.../Tracks.java` (`Group.isTrackSupported/getTrackFormat`, constructor)
and `libraries/exoplayer_hls/.../HlsPlaylistParser.java` (Apache2.0).
No new player dependency/parser fork was introduced.
