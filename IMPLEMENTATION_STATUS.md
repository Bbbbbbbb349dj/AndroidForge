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

### Executed validation checkpoints
- Actual Android main compile succeeded atf3e0a74 (run47692730923): updater and
  engine removal, response validation, timing callbacks and native quality.
- Actual Android main compile succeeded at2d0c6d5 (run47693393199): additionally
  callback-progress/watchdog/overlay integration. This is not runtime acceptance.
- Common production protocol/state tests:14/14 passed on2d0c6d5,
  run47693383658. Later range/retry changes require a rerun.
- Unfiltered Android host QA onf3e0a74:2513 executed,60 failed, lint passed;
  run47692730878. Failures are not waived. XML-detail reconciliation pending.
- Generated real legal media plus5GB sparse MKV with64-bit tail index. FFmpeg
  decoded identical1s-seek frame hashes across ordinary and sparse containers.
  Controlled local HTTP measurements reproduce17s tail latency while body transfer
  remains sub-millisecond; see docs/audit/PLAYBACK_FIXTURES.md. No Android startup
  improvement is claimed from this server-only experiment.

### Req8/19 — additional partial implementation
Cache keys now isolate query/auth/default+per-request headers using an opaque SHA256
resource identity shared across byte ranges; legacy URL-only spans are retired.
**Strong-validator/version-safe cache reuse is NOT implemented yet.** Existing
cache size/free-space policy is not the full requested2–5GB adaptive policy.
Bounded loader backoff/jitter and Retry-After handling are wired to actual normal/
DRM/split/libass factories and live's non-zap recovery; invalid content/ranges and
permanent VOD HTTP failures are not retried. Lifetime source reopens are capped
at2 even if READY callbacks repeat. New policy/cache tests await Android execution.
Host circuit breakers, complete cause-specific/session recovery, priority scheduler
and conversion remain unfinished.

### Startup deadline cancellation checkpoint (after b76f241)
The terminal startup watchdog now calls `abortStartup`, not `pause`: ExoPlayer
stops its loaders and cancels only the current session's registered OkHttp calls.
Session disposal/exit permanently closes the scope, including calls registered
late; completed calls deregister via real callEnd/callFailed events. Shared pools
and unrelated sessions are not cancelled. Added real delayed-header transport and
scope lifecycle tests; Android execution is pending. Full/Playstore ordinary HTTP
factories are wired. Legacy URLConnection, YouTube chunks, libmpv, resolver and
subtitle/preview side channels remain outside this cancellation scope and require
further integration; this is not complete cross-engine cancellation acceptance.


### Evidence update
4b01dd3 compiles successfully in47695303191 (6m19s). Full7d5bb61 host suite
executed2529tests:2469pass/60fail, with exactly the same60failure identities as
f3e0a74; this is not an accepted suite. Updated assertions/Android test runner and
new cancellation/sniff tests postdate that host checkpoint and remain unexecuted.
Protocol checks at7d5bb61:18/18PASS. New source/server/release guards pass locally.
All36 remain applicable; no final overhaul APK/source release or device benchmark.
