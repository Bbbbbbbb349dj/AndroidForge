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
- Subsequent chapter/badge/overlay and anime/ASS pipeline wiring must still be compiled
  by the APK build. The first v1.30 packaging attempt was superseded before delivery.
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
  remain unverified on actual hardware; the follow-up is pending APK compilation.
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
