# Intelligent feature expansion — implementation ledger

## Current verified status

**Partial implementation, not release-ready. No new signed APK for this expansion.**

Tested implementation source: `f00c52b8326cb7327b0c38b5745437c53be8f48a`.
The historical notes below describe earlier attempts; the following supersedes
those earlier pending-test statuses:

- [Focused host run48388713750](https://github.com/Bbbbbbbb349dj/AndroidForge/actions/runs/48388713750):
  **54 tests, 0 failures, 0 errors, 0 skips**; all 13 required suites present.
  Includes 15 identity/cache/codec tests, three-style badge semantics, reactive
  emissions, real Android preference reload/isolation and seven end-time tests.
  This is NOT a full-suite pass. Overall QA still has the listed historical
  Python guard failures; lint was in progress when this record was written.
- [Headless API36 run48387235361](https://github.com/Bbbbbbbb349dj/AndroidForge/actions/runs/48387235361):
  **SUCCESS, 1 instrumentation test**, 7.278 seconds. Real local Library saves,
  moves/removals, two synchronized shared posters, all three styles, overflow,
  Appearance toggle and repository-memory reload from persisted data passed.
  Disposable debug package only; no captures/viewer/user-app operations.
- Local: **4/4** new architecture guards and **15/15** signer/install/VLC-helper/
  retained-body regression guards. These do not certify an actual new APK.
- Full-app feature completion, every-screen navigation, remaining playback fixes,
  native media regressions, leak/scroll profiling and physical-device acceptance
  are still outstanding. The API36 result does not certify those areas.

Machine-readable evidence and the outstanding implementation/limitations list:
`docs/INTELLIGENT_EXPANSION_TEST_RESULTS.json`.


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
