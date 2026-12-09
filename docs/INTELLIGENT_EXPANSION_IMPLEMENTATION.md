# Intelligent feature expansion — implementation ledger

## Current verified status

**Partial implementation, not release-ready. No new signed expansion APK.**

Latest implementation: `6a6c7c4fd14105d8d7ecc82f3c2421a48acda5b6`.
Latest full-host/API36 tested source: `2ba81dc81973ad7badda034ced1a029fc3fedb92`.

- Focused host run48394952091 / source12de957: **83 tests, zero failures/errors/skips**.
  Includes 18 discovery-engine, four Android persistence, one three-style feedback,
  six poster playback/share policy tests and prior badge/end-time/style regressions.
  Overall run was cancelled during lint by its replacement; host success is not
  overall QA acceptance.
- Full host run48395517212 / source2ba81dc: **2712 tests, 122 failures, zero errors,
  one skipped**. Two new global-exclusion projection tests passed, as did the
  discovery/actions suites. The 122 failures remain release blockers; see
  `docs/INTELLIGENT_EXPANSION_FULL_HOST_TRIAGE.md` for exact suite counts.
- Headless API36 run48395511417 / source2ba81dc: **SUCCESS, two instrumentation
  tests, 9.993 seconds**. Badge mutation/style/toggle/reload semantics and actual
  Android permanent-exclusion/crosswalk/reload/positive-feedback/manual-restore
  storage behavior passed. Disposable debug package only; no captures/viewer.
- Local source guards: **57/57**. Signer/install/VLC-helper/Classic guards: **15/15**;
  nullable-download-total runtime-wiring source check: **1/1**. These are not APK
  signing, installed sharing-app, playback/download or physical-device proof.
- Source d2eda3b additionally pauses discovery during profile changes, reloads
  favourite people before resuming, and records numeric native timeout diagnostics
  without increasing timeouts or claiming decoder fixes. Focused host48397401347
  was cancelled by its current-source replacement before host counts were published;
  it is not passing evidence. Native resize48397407414 remains pending result collection.
- Follow-ups7890334/e5ba78b/72c423e additionally apply exclusions to discovery
  catalogue navigation while keeping explicit Search/Library accessible, and
  prevent automatic alternative-file replacement after playback starts without
  a verified timeline mapping. Manual/disable wins before and after suspended
  source resolution; two queued-cancellation tests were added. These follow-ups
  are not yet validated; run48398556993 includes the **entire** source fallback
  suite, including its known unresolved engine-priority assertion. No failing
  test was excluded to make the focused result green.
- iOS storage/share actuals are implemented but not compiled/runtime-verified here.

Machine-readable evidence: `docs/INTELLIGENT_EXPANSION_TEST_RESULTS.json`.
All requested remaining features, full navigation, physical/native media,
leak/scroll profiling and unresolved test failures still block packaging.

## Implemented discovery and shared actions (acceptance still partial)

- Profile-local serialized feedback, preferences and separate permanent exclusions.
  More/Less/Not interested never implicitly restore a permanent exclusion. Manual
  restoration is available in Settings → Content Discovery → Recommendations and
  exclusions. Corrupt/unavailable storage fails closed rather than overwriting
  exclusions; failed saves surface an error. Mutations run off the UI thread and
  queued commands are profile-guarded.
- Deterministic relevance points/explanations from available Library, watched and
  progress metadata, genres/languages/cast/directors/favourite people and feedback.
  No random relevance percentages or fabricated popularity/compatibility values.
  Candidate scope is explicitly **loaded Home catalogues**, not a global service.
- Mood/genre/language/available-time filters, rewatch opt-in, Surprise Me, and
  Hidden Gems requiring reported rating/vote counts and below-loaded-median votes.
  Unknown runtime does not satisfy a time filter. Cached metadata comes from
  existing Details fetches; no per-poster network metadata crawl was introduced.
- Opt-in additive Home For You/Hidden Gems rows. Default Home order is retained.
  Precomputed reactive stable-ID exclusion lookup filters existing Home discovery
  and related-title rails/catalogues. Direct Search/Library/collection browsing
  and Continue Watching remain accessible rather than deleting the user's data.
- Shared poster sheet now has real Play/Resume and download-source routing through
  existing availability/offline/stream selection policy, watched/unwatched, native
  public-title sharing, feedback, progress, dynamic memberships and list management.
  Series actions reuse released-episode policy; unknown/unavailable episodes are
  not invented. The Download action chooses a source, not an instant download.
  Arbitrary manual collection/folder add/remove and all bespoke poster paths are
  **not yet complete**.

### Source-guard maintenance boundaries

The earlier 56-test source run with four failures/two errors is preserved below
as historical evidence. Current guards reflect explicitly superseded requirements:
VLC must be embedded, not removed; package selection has two explicit opt-ins;
pinned recovery signing must fail closed without generating a replacement.
Two truncated historical UI XML captures are unchanged and explicitly SHA256-pinned,
not repaired, fabricated, deleted or treated as complete runtime resources.
Source checks passing does not waive the 122 full-host or native failures.


This request supersedes the previous build346 build-now waiver. **No APK for this
expansion may be advertised as verified based on compilation alone.** Build346 is
an older, explicitly unvalidated candidate and does not contain this work.

## Audited existing implementations (not new acceptance claims)

| Area | Existing integration to extend | Remaining acceptance / implementation |
|---|---|---|
| Library | LibraryRepository, provider snapshots/tabs, category picker | Global membership projection, consistent stable identity and badge coverage |
| Poster actions | TitleQuickDetailsSheet, MainAppContent poster handlers | Missing play/download/share/feedback actions and universal long-press coverage; do not add inert buttons |
| Discovery | Related-title catalogues, Home premium shelves, ProfileInsightsSettingsPage | Persistent feedback/exclusion management, deterministic personalised ranking/explanations, mood/time/language filters and Hidden Gems integration require work |
| Collections | CollectionEditorScreen, TMDB filters, custom collection/folder catalogue sources | General AND/OR local smart-rule engine, preview, exclusions and watched/actor/director rules need work |
| Home | HomeCatalogSettingsRepository, collection folders, grid/row renderers | Audit existing row editor before expanding full drag/layout/banner controls; preserve current layout by default |
| Identity | LibraryItem carries IMDb/TMDB/Trakt IDs; catalogues have namespaced IDs | Never title-match badges; provider crosswalks unavailable for opaque IDs remain unresolved rather than guessed |
| Sources | SmartStreamRanking, StreamSourcePreferencesRepository, recovery/source action code | Device verified ranking, safe compatible timeline/track restoration and real failure diagnostics need additional validation |
| Player | Multi-engine playback, skip metadata, auto-next, subtitle controls, PlayerClockEndTimeOverlay | Two native resize engine matrix failures remain unresolved; orientation/queue/PiP/clock next-day tests and remaining requested controls require work |
| Statistics | ProfileInsightsSettingsPage and watching/progress repositories | Audit actual playback session accounting; do not mistake runtime estimates or progress jumps for watched time |
| Continue Watching | WatchProgressRepository, enrichment cache, ContinueWatchingPreferencesRepository | Cross-provider exact identity, per-season/series actions, stale-entry management and crash/source/restart persistence still need testing |

No excluded feature (smart download redesign, calendars/notifications, profiles,
sync, backups, private mode, widgets, extension health, screensaver) is being
expanded. One profile-switch ordering change clears collection state before the
new Library projection; it does not introduce profiles or change stored content.

## First implementation slice — Library membership badges

- Shared immutable index published by LibraryRepository from **raw local items
  plus all connected provider snapshots**, independent of the selected Library
  tab/source. Existing membership mutation paths remain authoritative.
- Actual category names come from Library tab metadata, never a second hardcoded
  label table. Status-specific icons use existing semantic category keys, not
  string matching translated names. Future tab metadata is supported by the same
  index and renderer. Namespaced provider IDs and media types are preserved.
- Explicit IMDb/TMDB identifiers on saved items supply safe cross-catalogue
  aliases. No name, year or poster-URL identity heuristics. Saving details now
  retains the existing explicit IMDb ID rather than dropping it.
- Shared compact rounded top-left badges reserve the right and lower artwork for
  other indicators. Two visible labels plus tappable +N with full category names.
  No badges for unknown/nonmember titles. Per-title distinct reactive lookups;
  no database/network read per poster and no network request to discover badges.
- Appearance → Show Library Badges, default ON; persisted through the existing
  profile-scoped display settings codec. Existing view/sort/selection preserved.
- Shared poster cards, Home/Search poster grids, catalogue tiles, folder grids,
  related/similar rails and detail hero artwork use the same badge component.
  Extra bespoke hero/continue-watching/download artwork coverage is not yet fully
  audited. Rendering/scrolling on real API36 devices remains unverified.
- Folder/collection membership is projected from **successfully loaded actual
  catalogue results**; metadata alone does not prove a title is in a folder.
  Confirmed IDs are persisted separately from user collection definitions,
  profile-scoped, deduplicated and bounded to 10,000 per source. Current names
  are used after rename. Deleted folders/collections and changed sources stop
  contributing immediately. Refreshing page one replaces old known results;
  subsequent loaded pages extend them. Cold, never-loaded remote folder contents
  cannot be known without fetching them; they are NOT guessed. There is no bulk
  background crawl or assertion that an external remote list updates instantly
  without a successful refresh. Source IDs are not a cross-provider identity map.
- Quick-details sheet shows current shared memberships even if poster badges are
  switched off and now supports expanding/collapsing the synopsis in place.
  Other requested quick actions are still pending, not replaced with placeholders.

## Verification status

- Local Python source-wiring guards: **4 passed**. This only verifies wiring and
  architectural constraints, not Kotlin compilation, Compose execution or devices.
- Kotlin membership tests and headless three-style Compose tests added; remote
  run pending. No screenshots or live viewer are used.
- Full application feature expansion, physical/API36 runtime checks, leak/scroll
  profiling and streaming/downloading/offline regression acceptance are **pending**.
- No signed APK is delivered for this expansion yet. A verified release requires
  the requested test matrix and a clear limitations/evidence manifest.


### Follow-up hardening

The shared poster/grid/catalogue components now use an app-owned universal
long-press fallback when the caller did not supply one (notably folder grids),
while retaining all explicit existing handlers. The shared sheet's missing
requested actions are still pending. Home featured portrait artwork now includes
the same badges. Conflicting explicit IMDb/TMDB crosswalks suppress an ambiguous
alias rather than merging two titles. The folder projection is memoized between
actual content/model changes, and provider builds are serialized to avoid
out-of-order shared-index publication.

First remote focused run48384195407 failed before producing JUnit evidence;
source guards also failed. Diagnostics are being recovered. No passing host-test
or compiler result is inferred from that attempt.


## Playback estimated end-time correction

Audit found **two existing end-time renderers**, not an absent feature. The main
label incorrectly used the live-TV formatter (which may follow the system 24-hour
clock). Both existing renderers now share pure media/speed/clock calculations and
always format h:mm AM/PM. Tomorrow and later civil dates are distinguished using
actual instants in the current system timezone, including DST/year rollover.
Unknown duration, invalid speed and invalid position do not produce an estimate.
The visible label ticks once a second even during pause/buffering; seek, speed
and duration updates recalculate immediately. Android and iOS clock adapters call
the same helper. New tests cover speeds, noon/midnight, tomorrow/multiple days,
seek/stall, timezone/DST and invalid observations. These tests are pending remote
execution, and do not certify orientation or native playback. No player surface,
engine/source switching or downloader code was changed in this slice.

Broad local Python source suite: **56 tests, 4 failures, 2 errors**. Failures are
`test_engine_removal` (2 expectations opposing the current embedded engines) and
`test_recovery_packaging` (2 historical source assertions). Errors are truncated
historical UI XML evidence in player330-before/player331-after. These are not
waived; they also occurred before this badge task, as recorded in prior work.
The new badge-only source guards pass 4/4.


### Remote validation follow-up

Run48384195407 did not compile: the runner could not resolve the declared Compose
1.13.0 Gradle plugin. No Kotlin/Compose test result was produced. A subsequent run
48384704580 resolved dependencies and reached compilation but its host step also
failed; failure details are being recovered. Added actual Android preference
reload/isolation tests and a flow-emission test for add/move/rename/remove/toggle
and unrelated-index updates. They remain pending execution.


Recovered compilation failure48384704580 was introduced in this change: calls to
the BoxScope badge extension were incorrectly fully-qualified. Fixed by importing
the extension and invoking it on the implicit BoxScope receiver. No failed test
is being relabelled a pass. Added a test for bidirectional membership propagation
through an explicit IMDb↔TMDB crosswalk (e.g. Library IMDb ID plus folder TMDB ID).


### API36 test path added (not yet passing evidence)

Added `LibraryMembershipRenderingTest` to the existing disposable debug harness
and a `library_badges_only` mode to the existing renderer-fixture workflow. It
checks two shared poster instances through actual local Library saves/moves/
removals, all three styles, overflow interaction, Appearance toggling and
repository-memory reload from disk. It refuses any package other than
`com.nuviodebug.com`. No user app/data, screenshots, viewer or private providers
are involved. This tests shared components, not navigation through every real
screen, and does not validate streaming/download/native engines.

The retained-Classic preservation check initially caught the two requested
additive badge calls. The guard now strips **only those exact calls** before
comparing the unchanged historical body hashes (3/3 local preservation tests
pass); it does not rebaseline existing bodies or waive layout differences.
An iterative identity-group traversal and 5,000-alias stress test were added to
avoid a recursive traversal stack overflow. Runtime scroll profiling is pending.
