# Three-style interface and playback controls — work in progress

This document describes the new task, not the earlier build345 delivery. No new
APK has been certified or published for these changes.

## Implemented source paths

- Appearance → Interface Style: local Canvas layout previews for Modern Dark,
  Cinematic and Classic; StateFlow selection, device-local persistence, no keyed
  app tree or navigation reset. Old `original`/`modern` keys remain readable.
- Shared layout policy: distinct headers/navigation, title hierarchy, page/card
  geometry, cinematic grid density, hero/poster composition and profile cards.
  Classic dispatches to retained Original components. Shared business logic stays
  in place. Explicit palettes/accents remain independent of style; an unset
  palette defaults to Graphite in the modern presentations.
- CS3 installed rows: shared capability-filtered Settings and real persisted
  repository enable/disable controls. Artwork/name still open the details sheet;
  pin, reinstall/update and removal remain there. Configuration capability is
  cached per installed version/hash. Disabled extensions are not loaded just for
  row inspection. Settings are disabled until the extension is enabled, to avoid
  reactivating disabled extension code through configuration inspection.
- Fit / Stretch (existing serialized `Fill` value) / Zoom / Original: native
  Media3 container, embedded VLC ScaleType, libmpv properties, Android-native
  TextureView matrix, and iOS libmpv mappings. No source/player recreation is
  introduced by resize. VLC manual zoom is independent of LibVLC absolute-pixel
  scale; geometry is reapplied when tracks/layout become ready.
- Encoded black bars are pixels, not aspect-ratio metadata. Cover alone cannot
  identify them. Pinch zoom composes with the resize mode for explicit cropping;
  there is no hidden automatic black-bar detection or claim that all bars are
  automatically removed.
- No playback vignette is added. Modern modal menus use their requested modal
  scrim rather than an extra style-specific dark veil.

## Evidence and remaining work

Local checks:

- Seven current repair/source guards passed.
- Three Classic component/background/presentation preservation checks passed.
- `git diff --check` passed.
- Full Python QA: 48 tests, four failures and two errors. The failing areas are
  retired-engine expectations, historical recovery packaging assertions and two
  malformed historical XML evidence files. These are not a passing QA result.
- Historical `test_interface_audit.py` cannot import its missing
  `scripts/audit_interface_source.py`; not treated as passing evidence.

Remote run **48369958419**, source **97fa056**:

- Android production and host-test compilation passed.
- Full host suite executed: **2645 tests, 125 failed, one skipped**. This is a
  failed run, not release acceptance. Includes stale/failed engine/download tests,
  layout-specific assumptions and UI/runtime failures requiring triage. A title
  slot spacing issue exposed by the header width checks was subsequently fixed.
- This run predates the newer headless style-selection and geometry tests and the
  palette-preservation follow-up; it does NOT validate the current HEAD.

New tests added (execution pending on current source):

- `InterfaceStyleUiTest`: real Compose selection, recomposition and retained
  remembered state, without screenshots.
- `InterfaceStyleRepairTest` and `InterfacePersistenceRepairTest`: default/key
  migration, distinct layout policy, storage and preference isolation.
- `VideoResizeGeometryTest`: 16:9, 21:9 and 4:3 in both orientations, cover versus
  fit, stretch, decoded-pixel original and explicit encoded-bar cropping math.
  These are geometry tests, not proof of native decoded-video cropping.

Release blockers:

1. Compile and execute current-source tests; triage the full-suite failures.
2. Headless runtime navigation/action coverage for all three styles across Home,
   Search, Library, Downloads, Profile, Settings, Extensions, Details, Source
   Selection and Player. No whole-screen acceptance has been established.
3. Actual native renderer geometry/session/track checks across engines, aspect
   ratios and orientations, including VLC; no screen captures/live viewer.
4. Real configurable/non-configurable installed CS3 toggle/configuration tests,
   including disabled/restart behavior and extension-update cache invalidation.
5. No signing/publication until the applicable current-source runtime gates pass.
   Package, signing identity, downloader implementation and existing user files
   are unchanged by this task's source changes.
