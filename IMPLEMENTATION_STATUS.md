# Playback overhaul — IN PROGRESS, NOT COMPLETE

The complete 36-item scope is in IMPLEMENTATION_CONTRACT.md; per-item evidence is
in IMPLEMENTATION_MANIFEST.json. No requirement is waived or represented as
verified merely because the earlier v1.31 APK compiled.

Baseline: published v1.31 source27e357d, 2,522 host tests:2456passed/66failed,
Android lint passed, physical-device and before/after measurements absent.
Current branch arena/3ce57ebf-androidforge. Restored cumulative published tree
without resetting it; reconciled local snapshot with published history.

Initial implementation: remove entire application updater execution graph and
remote release-history calls; preserve offline notes/About version/provider updates.
Then media response/range validation through existing Media3/OkHttp factories.
All remaining phases remain mandatory. Read the manifest and actual Git diff before
resuming; do not infer completion from this overview.

### Req36 — implementation checkpoint
Deleted updater controller/banner/release repository/channel preferences, all
platform actuals, startup initializers and settings/search callbacks. Removed
installation permission in both full manifests and both update-sharing paths.
What's New now reads bundled notes only while retaining its existing release-note
components and About version. Extension updating is untouched. Android startup
cleans the retired updater preference file and cached APK directory. No updater
scheduler/Worker/alarm was present to cancel in the inspected implementation.
Obsolete updater behavior tests are replaced by removal/offline-note guards; pure
semantic-version tests remain. Status IMPLEMENTED_UNVERIFIED until integrated
Android compilation and runtime/network evidence are available.

### Req21 — removed embedded engines; alternatives investigation incomplete
Removed VLC dependency/surface/policy and the separate CloudStream surface,
CS3IPlayer, live/index/preview implementation and audio renderer. Engine choices
and the manual cycle now contain Auto/ExoPlayer/libmpv only. Persisted removed
engine values migrate to ExoPlayer without resetting other preferences. Provider,
extension and subtitle-discovery runtime remain, including tested subtitle-format
compatibility utilities. The runtime API AAR was inspected: its classes.jar has
1113 entries and no `ui/player/` classes, so it does not hide CS3IPlayer.
Updated engine tests enforce the current contract rather than the retired VLC
selection requirement. Local source/resource guards: 15/15 pass. Source/API/license
review of alternative engines and Android compile/runtime verification remain;
requirement21 is IN_PROGRESS, not completed by removal alone.

### Req12/13/14 — native quality path
Actual ExoPlayer track selection is implemented, and its secondary HLS master GET
is bypassed. Auto now keeps the original adaptive master. Added Media3 Tracks
runtime-support mapping test and common Auto regression. Removed codec-name-only
AV1 software/hardware claims. Other-engine bounded HLS inspection/dedup, thermal-
informed ABR, full capability DB and runtime integration evidence remain open.

### Req17/18 — callback progress and existing-watchdog integration
Added atomic session-scoped startup snapshots, actual transfer/response/tracks/
decoder/first-frame/ready/buffering/seek/end/cancel callbacks, byte progress and
stage labels in the existing opening overlay. Folded progress-aware startup idle
limits and90s hard cap into the existing stall watchdog (no second watchdog).
One same-source retry restarts actual reads while preserving current position;
obsolete source controllers are ignored. Audio-only playback is not reported as
having a video first frame. Cancellation is terminal against late callbacks.
Six virtual-clock common tests added; not yet executed at this checkpoint.
Index-internal callbacks, resolving-source stage, full per-stage settings, cross-
engine support and device validation remain incomplete. Status IN_PROGRESS.

### Actual error reporting integration correction
Independent call-site inspection found `PlaybackErrorMessages.toDisplayMessage`
previously had no callers. The real Exo terminal-error report now calls it;
validated source errors bypass MIME probing/reopening and are not decoder errors.
The existence of a helper was not counted as integration evidence.
