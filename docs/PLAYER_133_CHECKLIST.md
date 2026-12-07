# Player1.33 / code330 — delivery status

**Production source:** `e3653776ce570b670ca03dab59d72cedcb662f95`  
**Branch:** `arena/3ce57ebf-androidforge`

## Actual evidence

- **Signed full ARM64 release built and published** in [run47815130519, Player330 job146615251521](https://github.com/Bbbbbbbb349dj/AndroidForge/actions/runs/47815130519/job/146615251521). New separate-install identity was explicitly authorized after the old Recovery key was confirmed unavailable.
- **APK:** [Nuvio Player3301.33 /330](https://github.com/Bbbbbbbb349dj/AndroidForge/releases/download/nuvio-player330-v1.33-apk/Nuvio-Player330-v1.33-full-arm64-v8a-release.apk); package `com.nuvio.enhanced.player330`.
- Compiled production source including separate-package support: `7a3b07d37b32683f4d144ea22730f55beedf358c`. Exact source archive and public checksums are release assets. The production-source identifier above predates the separate-package build support.
- Signaturev2/v3, package/version/ARM64-only identity, non-debug flag, native ELF16KiB and ZIP16KiB alignment checks **passed**. No runtime/physical-device certification is claimed.
- No optional automated/unit/integration/regression/device tests or benchmarks were run.
- Parent run is red because an old1.25 job also launched and failed downloading its historical source, before tests. The dedicated Player330 build/publication job succeeded. Later dispatch guards prevent this unrelated historical path; no APK rebuild was needed.
- [Delivery record](releases/build330-result.json) records exact bytes/hashes and source. Existing Enhanced320/Recovery321 packages/signers were not changed.

## Requested19-section checklist

“Source compiled” means production code is integrated and passed the Kotlin compiler, not that all acceptance scenarios are verified.

| Section | Status | Implementation / remaining boundary |
|---|---|---|
|1. Seekbar/action separation | Source compiled |16dp separation in standard/legacy/fold paths; track, buffer, previews, touch area retained. Visual/inset behavior unverified. |
|2. Timestamp placement | Source compiled | Right elapsed/total/remaining row above track, end-time left, floating runtime pill removed; unknown duration handled. |
|3. Back-arrow preference | Source compiled | Existing persisted setting anchors header left/right independently of lock; title reserves layout space. |
|4. Active-source Download | Partial | Existing queue receives active URL, headers, provider, title/episode, quality/audio information and subtitles. Progressive path retained; finite supported HLS/static DASH/separateAV bytes locally muxed. Ambiguous representations/unsupported mux codecs/DRM/live/multi-period streams are rejected, not guessed. Not download-verified. |
|5. Subtitle modal | Source compiled | Opaque scoped panel, close/search/refresh, independently scrollable track/style rails; ordinary controls hidden while open. Touch behavior unverified. |
|6. CloudStream subtitle chain | Source compiled | Subtitle-only callback progress, relative URL/referrer mapping, live request-identity subscription, runtime merge and existing renderer path. Before/after callback races not runtime-verified. |
|7. Independent automatic English discovery | Partial | Documented built-in OpenSubtitles client; no addon/manual-title prerequisite. Legitimate API key/account required; unavailable state otherwise. No authenticated provider call was made here. |
|8. Priority/nonblocking startup | Partial | Embedded/source/CloudStream then exact cache/provider, delayed off startup critical path; explicit-choice/session cancellation guards. Full late-arrival and supplemental-addon priority behavior not established. |
|9. Stable content/release matching | Source compiled | Stable IDs, season/episode, year/type conflicts, moviehash/release confidence, corrupt cue/timing checks; uncertain anime numbering rejected. Provider metadata is not independent proof of correctness. |
|10. Automatic synchronization | Partial | Delegates prepared local files to existing eligible AutoSync; synchronization toggle/manual-delay guard retained. No invented offsets. Not every cut can align; automatic-result timing cache round-trip is not fully established. |
|11. Settings/cache/offline subtitles | Partial | Enabled-by-default fetch/strict/sync controls, encrypted account config, provider status/manual suggestions, exact-release private files, saved manual delay, downloaded subtitle sidecars. Cache bounds are implemented; user-selectable cache policy and every manual/off/late-arrival race are not complete acceptance evidence. |
|12. Offline skips/next episode | Partial | Enqueue/background/missing-data refresh; durable record+companion metadata; actual local duration inspection; offline controller registration; local next-episode route retained. Offline intervals require matched chapters or provider duration evidence within1500ms. Providers without duration/edition evidence are rejected. Imported/old downloads and every background/profile transition not runtime-verified. |
|13. No AI features | Source compiled | No subtitle transcription/generation/translation, new models, or AI skip detection added. Existing AutoSync infrastructure retained. |
|14. Preserve playback/network/cache | Unverified preservation | Existing production paths retained; no optional regressions run by instruction. |
|15. Preserve engines/providers/downloads | Unverified preservation | Existing Exo/mpv/Native, CloudStream/Stremio, queue and conversions retained; no standalone CloudStream/VLC restoration. No end-to-end parity claim. |
|16. Preserve preferences/PiP/gestures/etc. | Unverified preservation | Existing settings and interaction paths retained. No zero-regression claim. |
|17. Version | Packaged |1.33 /330 verified from the signed APK. |
|18. Compile/sign/full ARM64 delivery | Delivered, separate identity | Signed full ARM64 APK published under newly authorized `com.nuvio.enhanced.player330`. Signature/package/version/native/ZIP checks passed. Old Recovery upgrade remains impossible without its lost key. No device/runtime verification. |
|19. Bottom-row background | Source compiled | Transparent default; Solid/Translucent/Frosted fallback; opacity/color/radius/padding, live preview, persistence. Scoped to action row including Download, not seekbar/timestamps/video. Device performance/frost behavior unverified. |

## Signing and provider requirements

The original build320 release key is unavailable. The authorized separate Recovery package is `com.nuvio.enhanced.recovery`; its pinned signer is `84a49db3bf47a5c946365d635307cae91b928b6ae38897fe6cfd1dfdc063c04b`. No replacement identity is permitted. The private backup/recipient key from build321 is absent from this restored workspace; CI also could not restore the signing key. Restore that existing backup into trusted CI (`NUVIO_RECOVERY_KEYSTORE_BASE64`, `NUVIO_RECOVERY_STORE_PASSWORD`), never chat/public source/release assets. Release assembly now rejects missing signing configuration instead of falling back to a debug key.

OpenSubtitles needs a legitimate application API key and account, configured in Playback → Subtitles. Account quotas/expiration apply. The client handles the documented login-selected API host and exposes authentication/rate/download failures; it does not fabricate a working provider. Unknown identity, release or anime mapping yields no automatic result.

## Authorized separate-install delivery update

The user subsequently authorized a separate APK because they do not have the old keys. Player330 uses a new package/key, and does not overwrite either existing app or share their data automatically. The new public signer is pinned in `releases/player330-signer.json`; future CI must refuse replacement if this key is missing. A private offline backup kit was prepared, decrypted, and its certificate matched. Only the public signer is committed; no private recipient key/offline ZIP/keystore/password is public. The CI signing cache was saved, but secret creation was denied403: the user must retain their offline kit for future updates.
