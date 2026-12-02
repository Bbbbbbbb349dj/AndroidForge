# Enhanced upstream source integration

Upstream: `luqmanfadlli/NuvioMobile-Enhanced` at
`56822a42f03e3af34abea3e647403d8d5b0473cd` (GPL-3.0).
The README is saved alongside the source inventory. The inventory is a comparison,
not evidence of feature completion. Fork-specific providers, CloudStream, downloads,
Original UI and preferences are retained; OnePlayer is deferred and VLC is unchanged.

## Compilation evidence

- Run `46954861833`, source `4674a850`: Android full shared source compilation passed.
- Run `46956094101`, source `68db417f`: Android full shared source compilation passed,
  including the connected live-TV, Blu-ray and bounded source-reopen paths.
- Run `46965482253`, source `ec491a2a`: signed ARM64 v1.30 APK assembly succeeded,
  including chapter/badge/overlay, anime/ASS, server/TMDB, and subtitle follow-ups.
  Published release: `nuvio-enhanced-v1.30-apk`. This is compilation/packaging evidence,
  not device verification or confirmation of full upstream parity.
- Tests and device verification were **not run**, as requested. No iOS build was run.

## Integration coverage

The source merge includes upstream home/artwork/profile/tracking changes, ranked streams,
Live TV providers/EPG/DRM, Usenet search/settings/native adapter, audio/subtitle sync,
night-mode PCM processing, audio delay/amplification/downmix, subtitle format badges,
cutout preferences, toolbar placements/alignment, network/download preferences and
profile preloading. Android engine integrations retain the fork's additional engines,
subtitle materialization, decoder ladder, resizing and controls.

Follow-up source work connected progressive Usenet results to both stream repositories,
parent-title identity to background lookups, scoped smart-download searches, FFmpeg
center mix/downmix controls, live startup/rejoin/cache policy, Blu-ray title selection,
feature return and container probing, MPV timing correction/native chapter access, and
libass overlay geometry updates. A wider comparison also found older upstream features
missing below settings that already existed: original-language TMDB artwork/titles,
server title/original-title lookup and language-aware debrid matching. These services
are now imported; the iOS Discord login/keychain stubs are replaced with upstream
implementations. Existing aggregated public reviews and fork provider/UI behavior
are retained. A further follow-up connects MPV anime shaders and
opening state, and combines Exo anime/ASS effects with selection-preserving rebuilds
without adding a fixed delay. Compilation demonstrates type/API compatibility only.

## Explicit limits / unfinished acceptance

**Full feature parity is not established. Do not describe this as “everything complete”.**

- The 380 fork-divergent source/resource entries in the initial inventory are not a
  completed per-feature acceptance review. Further semantic comparison remains open.
- The anime/ASS rebuild follow-up now uses upstream-style combined effects and retains
  selected audio/subtitles. Native ASS, video effects and Dolby Vision combinations
  remain unverified on actual hardware; Android APK compilation has succeeded.
- CloudStream remains the embedded fork integration, not certified complete upstream
  CloudStream parity. Its ExoPlayer engine does not expose an MPV PCM host.
- Native Usenet executable packaging, ASR model loading, DRM providers, audio processing,
  buffering/fallback, download behavior and per-engine controls have no device evidence.
- iOS imports/project linkage and platform-specific behaviors have not been compiled.
- A signed APK from the build-only job is an **integration candidate**, not verification
  of Original UI restoration, the reported resize issue, or all settings synchronization.

APK build logs and source SHA identify exactly what was packaged. Earlier v1.29 APKs do
not contain this merge. A failed build is not an APK delivery.

## Additional compatibility review

The server matcher keeps the fork startup warm-up API alongside upstream title lookup.
ExoPlayer now uses upstream's shared audio-focus helper and playback-ready callback,
instead of Media3's default focus-denial suppression. MPV subtitle timeline and audio
fallback analysis now share stream/addon header resolution. These changes are source
integrations, pending compilation and without device or runtime verification.

The runtime-effects comparison found engine features whose UI orchestration was still
missing: chapter adoption/reset/skip merging, disc-extra skip suppression, and track
carry-over after an engine switch. Those effects are now connected. Offline-aware
subtitle retries/P2P hash readiness, bounded skip resolution, parental-guide gating,
coarser playback progress signals, fold-aware control hiding and launch-payload cleanup
are restored without replacing local episode playlists, recommendations, random-next,
or the fork's separate startup/stall fallback watchdog. Compilation is pending.

## Build hold after user correction

The user explicitly stopped the repeated APK-build cycle. Run `46963193004` at
`1b46a693` was cancelled; it is not compilation evidence. No replacement workflow,
compile job, APK assembly, tests or device checks have been started since that hold.
Do not spend the next build attempt while known source integration gaps remain.

The source-only follow-up corrects:

- AutoSync candidate construction discarded addon request headers when no stream
  subtitle supplied an override. It now retains the addon headers for alternative
  timeline/audio-sync candidates as well as the selected subtitle.
- MPV AutoSync attached a materialized local subtitle URI but tried to replace the
  remote URL, which could leave duplicate external tracks. Replacement now targets
  the actual attached URI; analysis/status still identify the original URL.
- Plain subtitle attachment labelled unknown or non-English stream tracks as English.
  Exo uses candidate/preferred metadata, MPV uses stream/preferred metadata, and unknown
  language is `und`. Download failure messages are language-neutral.
- Continue Watching exposed three persisted click actions in settings, but the shared
  navigation callback always played the item. It now honours Details and Details for
  Upcoming, keeping cloud-library dispatch and explicit Play/Start-over unchanged.
  Upcoming classification is shared with the row splitter without changing layouts.

These are source-review fixes, **not compiler-confirmed or runtime-verified results**.
The source parser is only an aid and reports unsupported constructs even in previously
compiled code; its output is not a Kotlin compiler verdict. Remaining work is the
semantic comparison of divergent UI/data orchestration and the final packaging review,
followed by one deliberate build only after known source blockers are addressed.

## Build hold released by user

The user subsequently requested “Build it”. The saved subtitle/header/MPV identity
and Continue Watching navigation fixes are included in this build candidate. This
authorizes one signed ARM64 build, without tests or device checks; it does not mean
the remaining semantic feature review is complete.

## Requested single build result

Run `46964171066` at `5f080f81` failed during Kotlin compilation. No APK was
produced. The diagnostics identify duplicate package-level `isNetworkOffline()`
declarations in `PlayerNetworkUtils.kt` and `PlayerScreenRuntimeEffects.kt`; the
other reported call-site ambiguities stem from those conflicting overloads.
The duplicated runtime-effects declaration has been removed, preserving the fork's
existing shared network helper. This correction has not been compiled. No automatic
retry was launched, respecting the user's one-attempt restriction.

## Published signed APK

The user authorized repeated builds/publication after the earlier one-attempt hold.
Build `46965482253` at `ec491a2ab524f381ee266ab033a24de4d68d2589` succeeded.
The existing build artifacts were published without rebuilding; publication workflow
`46967531594` succeeded on its second attempt after a release draft was created using
the connected GitHub identity (the Actions token could not create the release).
The release is published, not a draft:

https://github.com/Bbbbbbbb349dj/AndroidForge/releases/tag/nuvio-enhanced-v1.30-apk

- File: `Nuvio-Enhanced-v1.30-full-arm64-v8a-release.apk`
- Version/package: 1.30 (300), `com.nuvio.enhanced`, ARM64.
- Size: 125097652 bytes.
- SHA-256: `43c3777ff59cab0b26c56b86d089f217be665ad5d8abc0cd36fd2a4e5e437a6b`.
- Assets include source ZIP from the exact APK commit, build metadata/checksum,
  six optional 20 MiB transport parts and reassembly instructions.
- The APK's archived integration-status document predates the successful build;
  this repository section records the subsequent success/publication.
- No tests or device verification were run. iOS was not compiled. Full semantic
  feature parity and Original UI/resize runtime behavior remain unverified.
