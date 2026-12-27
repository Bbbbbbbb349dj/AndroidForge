# Nuvio 1.70 (372) source checkpoint

Isolated branch nuvio-170-rc, based on Player330 1.68 (370), 957862a. Latest implementation checkpoint 9634232. No new APK requested during this pass. The changes below describe source code, without device acceptance.

| Area | Current source work | Outstanding evidence or limitation |
| --- | --- | --- |
| 1 | Kept Player330 identity for release builds and isolated the debug preview | Original signer unavailable on this branch. No upgrade trial |
| 2 | Android safe drawing insets, title wrapping preferences and poster cleanup | Check cutouts, gestures and large fonts |
| 3 | Classic Home rails and collection filter, shuffle and overflow layout controls | Compare to v4 on phone |
| 4 | Flat themed folders, covers, grid and synopsis list, selection menu | Check saved collections and folder counts |
| 5 | Downloads queue and compact poster rows | Check active transfer controls and process restoration |
| 6 | Batch selection and review artwork, descriptions and shared language choice | Check duplicate handling and sources for all selected episodes |
| 7 | Phone backdrop, poster, metadata, manual sources shortcut for autoplay and watched action. Existing episode navigator, cast, production and comments remain | Visual parity unconfirmed |
| 8 | Quality, codec, language and size information. Player long press shares source pins with regular selection. Compact landscape picker | Check retry, partial results and list scroll position |
| 9 | Shared audio choices including unknown and multi-audio. Honors remember choices | Providers may omit audio metadata |
| 10 | Center transport, timeline, scrim and simplified header. Kept existing controls and settings | Compare landscape, PiP, subtitles and engine switches |
| 11 | Active VLC track and Media3 renderer dimensions | No adaptive stream measurements |
| 12 | Off-thread audio scan, completed search reuse, simpler panels, early partial source publication | No measured touch latency |
| 13 | Probe StreamBoost player hook before initialization, allow packages without the hook | Incompatible hook packages cannot run. Host API remains unavailable |
| 14 | Pair unique numbered sub/dub episodes, publish both routes and retain old progress aliases | Ambiguous rows and specials remain separate. Real provider responses untested |
| 15 | Generated suffix parsing, Unicode lookup keys, title/year/type filtering, corrections and retry after reconnect | No device evidence for real posters or persistence |
| 16 | Optional separate CloudStream catalogue placement | Check switching with installed extensions |
| 17 | Bounded metadata batches, fewer correction reads, reduced panel rendering work | No Android 16 performance profile |
| 18 | Approval gate on packaging. Previous build ended with an unresolved tablet variable, corrected in source | Current source uncompiled. No signed APK or release readiness claim |

## Packaging correction (1.70 / 372)
The previous debug workflow requested ARM64 for Cargo but ABI splits only applied to release builds. The isolated preview now explicitly filters native dependencies to ARM64. The workflow downloads and audits the previous APK when available, compares ARM64 libraries, and requires ZIP CRC, ELF architecture, apksigner, zipalign and aapt manifest/SDK/package checks before upload. No feature code, existing installation, or release is changed. Installation on the physical device is not yet verified.

## Performance and design recovery checkpoint
User reported app-wide lag and v4 mismatch. Source-level mitigations and targeted library/navigation fidelity corrections are documented in PERFORMANCE_AUDIT.md; no APK compilation or workflow dispatch authorized. Added opt-in isolated non-debug persistent-signing configuration. Full visual fidelity and runtime performance still unverified.

## Follow-up v4 and CloudStream recovery
User reported theme-colored labels, changed classic collections, gray empty folders and Compose cancellation during extension installation. Applied native theme/collection/library corrections and repository-owned CloudStream installation jobs; read SKILL (2).md and v4 reference. See V4_FIDELITY_AND_EXTENSION_RECOVERY.md. New unit test source is present, not executed. Build hold remains active; actual visual parity and extension download/runtime behavior remain unverified.

## Packaging authorization — 2026-12-27
User authorized APK build. Dedicated signing secrets are not verified. The initial push may create the isolated performance signer if all five secrets are empty, uploading only an encrypted signer backup and public fingerprint. Partial secret configuration fails closed. The decryption private key stays outside the repository; restore the signer to repository secrets before subsequent releases. No original app/release identity changes. Static package checks only; visual parity, lag and actual device installation remain unverified.

## Build retry 1
Run 52127722979 failed at Kotlin compilation (PlayerStreamList.kt:171:46, unresolved currentStreamIndex). The source index was local to LaunchedEffect while the row renderer referenced it. Store the asynchronously resolved index in remembered state and keep current-row highlighting independent of auto-scroll. Signing and encrypted backup succeeded in that run, but no APK was built or published, so a new isolated signer may be bootstrapped if secrets remain absent. Rebuild requested; no device tests or runtime claims.

## Build retry 2
Run 52130157050 compiled the full non-debug ARM64 APK successfully (124,295,044 bytes; 22,610,458 bytes smaller than the previous debug ARM64 APK). ZIP CRC, ARM64 ELF checks and native-library retention passed; apksigner verified v2 and v3. A stale literal certificate-output prefix caused the pin comparison to fail: current apksigner emits V3.0 Signer rather than Signer #1. Changed validation to accept both tool layouts while requiring exactly one signer and the exact pinned fingerprint. No APK uploaded, no physical install or runtime verification. Retry may bootstrap a signer only if the dedicated secrets remain entirely absent; preserve the successful build's encrypted signing backup before future updates.

### 2026-12-28 — CloudStream compatibility and v4 follow-up (source only)
See CLOUDSTREAM_COMPATIBILITY_AUDIT.md for upstream comparison, changes, and remaining limitations. Implemented source-level fixes for extraction ownership, callback lifetime, timeout, provider identity, headers and VLC fallback; adjusted Home, collection, library and details UI. No APK build or device validation authorized or performed.

### 2026-12-28 — Player, subtitle, source and batch follow-up
Source-only changes: scoped provider interceptor handover; fix local subtitle sidecar and view recreation; audio/source/subtitle panel changes, timeline and batch/detail layout; off-main source list preparation. See CLOUDSTREAM_COMPATIBILITY_AUDIT.md. No APK or workflow authorized; runtime and performance assertions remain unverified.

### 2026-12-28 — Details and subtitle redesign, compiler recovery
- Reviewed the latest user reference plus the saved NUVIO-PLAYER and NUVIO-SCREENS design contracts.
- Phone hero now uses one backdrop only; removed duplicate portrait, left-aligned full-width title, compact release/genre/season metadata, adjusted gradient. Circular Play and separate Sources retained; labeled flat actions with no generic overflow, including rating. Standard synopsis now precedes the supplemental metadata/ratings.
- Subtitle overlay redesigned with dedicated Tracks/Appearance/Sync/Search destinations, always-available Off, searchable language picker (and optional split rails on wide displays), direct track-kind filters, actual selected track check, bounded lists, and preserved playback, style, search, and sync callbacks.
- Previous build 52165330447 failed during Kotlin compilation. Captured the BoxWithConstraints viewport height before entering lazy scopes in HomeScreen; defined missing Long provider timeout constants in both stream repositories (120 seconds, with existing provider-level timeout retained). These address the nine reported errors, including cascading suspension errors.
- Static check: git diff --check. No device/emulator regression run; actual playback, rendering, responsiveness, and subtitle display remain unverified. CI compilation and package verification must succeed before delivering a signed APK. The isolated package and existing dedicated signer remain unchanged; staging artifact must be re-signed and checked locally.
