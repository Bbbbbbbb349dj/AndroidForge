# v1.25 user-experience repair

These are changes to the supplied source, not an APK update or a claim that every provider works.

## 1. Player repeatedly switches to a backup

Confirmed defect: `tryFallbackToNextSourceAfterError` bypassed `streamAutoPlayFallbackOnFailure` and operated on manually selected streams. A 12-second stall watchdog could also recover a source without resetting its timer for each source/engine.

Changes:
- Respect the explicit fallback opt-in. Default/off means no silent source replacement.
- Restrict automatic replacement to the auto-selected HTTP(S) source; local files and manually switched sources are not fallback candidates.
- Give codec/decoder engine recovery priority over switching providers.
- Reset stall tracking when source/engine changes; ignore opening, buffering, paused and seek states; use a grace period of at least 30 seconds.
- Cancel pending recovery when manually switching sources; guard results from obsolete resolution work.
- Do not mark startup successful merely because an initial empty snapshot says it is not loading.

**Where:** player; Settings → Playback → Stream selection for fallback; Settings → Playback → Player for engine recovery. These settings can now coexist rather than disabling each other.

An unavailable URL, server refusing access, DRM or unsupported codec can still fail. In that case the app should show the real failure instead of hiding it behind repeated automatic replacements. This repair has synthetic CloudStream/header coverage, not a live StreamPlay provider certification.

## 2. Settings seem missing

Confirmed defects:
- Enhanced Settings initially chose **New**, which is intentionally only a small subset, or **Core**, rather than showing all settings.
- Its category chips required sideways scrolling to find all groups.
- Tablet About content was explicitly disabled even while its sidebar category was selectable.
- Restored tablet category names could crash after a regrouping.

Changes:
- Open Enhanced Settings on **All**.
- Wrap category chips onto additional lines so every group is visible.
- Restore tablet About content and resolve unknown/legacy category names safely.
- Keep platform-specific options subject to their actual platform support; do not expose nonfunctional iOS-only controls on Android.

**Where:** Settings → Nuvio Enhanced; tablet Settings sidebar.

## 3. Movie and episode downloads

Confirmed defects:
- A repeated Download tap replaced the existing item and generated a new filename, so the claimed resume path could not reuse the old transfer.
- Cancelled transfer callbacks could update a newly resumed transfer with the same download ID.
- An existing Android transfer record could skip scheduling even when its system job no longer existed.
- A batch resolver exception could end all remaining work without useful feedback.

Changes:
- Keep active tasks and valid completed files instead of replacing them on a repeat tap.
- Resume the original ID/file for a paused or failed download when the URL matches.
- Never append a different source URL's bytes to the previous partial file.
- Ignore callbacks from superseded attempts and contain platform-start failures so other queue entries can proceed.
- Schedule an existing Android transfer again if neither its system job nor its in-process owner is active.
- Show batch preparation/completion feedback, keep preparing other items after an individual resolution failure, and include a failure reason.

**Where:** movie/episode stream Download action; Downloads pause/resume/retry; batch episode downloads.

Offline limitations remain explicit: live HLS, separate audio HLS and discontinuous/remux-dependent HLS cannot be claimed as verified complete offline downloads. Network restrictions, expired sources and storage permissions still need real-device acceptance tests.

## 4. Bottom player controls

- Fixed centered **Sources / Audio / Quality** primary row.
- **⋮** opens the remaining actions instead of expanding or scrolling the row.
- Modern and legacy layouts use the same control-row component; fold layout also uses a non-scrolling row with overflow for its available actions.
- Subtitles, speed, resize, chapters, episodes, engine switch and other supported extras stay reachable in the menu. Existing explicit Hide-button preferences still filter extras.
- Night/Discover extras dismiss the overflow before opening another panel; their menu contrast does not depend on the player's glass setting.
- Original Nuvio seekbar and persistent left/right back-arrow preference remain from the preceding repair.

## Broader review and verification

See `APP_RELIABILITY_AUDIT.md` for the Home cache/hero, library replay, subtitle-cache and other cross-feature work, along with reviewed/unreviewed areas. See `PLAYER_REPAIR_VALIDATION.md` for observed tests and compilation results.

This is not a completed review of all 404,180 inventoried production lines. Hardware playback, actual extension sessions, process-death/background downloads, long files, storage providers and exhaustive screen/device combinations remain acceptance work before any production-ready claim.
