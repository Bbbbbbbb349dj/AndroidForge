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
