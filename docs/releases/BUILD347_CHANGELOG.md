# Nuvio Player330 1.45 / build347 — UNTESTED candidate

This is a signed release-configuration **prerelease candidate**, not a completed or verified implementation of the entire requested expansion. No new unit, integration, instrumented, emulator, UI or regression tests, and no screenshots, were run for this candidate, following the latest build-only instruction. Compilation/signature/package checks are not runtime validation. Older test passes do not certify this APK.

## Installation and identity

- ARM64 Android full distribution, package `com.nuvio.enhanced.player330`.
- Intended as an in-place update over Player330 build346 and older, using the same pinned signer. **Do not uninstall or clear app data.** Android must accept the existing signature before an update can install; data preservation has not been runtime-tested on this candidate.
- Pinned signing certificate SHA-256: `f479533b52291231db00988808c2d47250b5999490d1aed9ddb0adc4b308c831`.
- Enhanced/Recovery installations with different package IDs remain separate applications.
- Matching source ZIP, checksums, package/signature metadata and VideoLAN source materials accompany the APK. No signing private key or password is published.

## Source changes since the delivered build346

### Shared title actions and memberships

- Added one reactive membership index for local lists, connected tracking-provider snapshots and confirmed, already-loaded folder/catalogue pages.
- Shared poster components display membership badges across the existing three interface styles. Membership identity uses typed IDs and explicit IMDb/TMDB crosswalks, not guessed title similarity. Conflicting crosswalks are excluded from alias propagation.
- Hardened shared long-press routing and playback/resume target resolution, title sharing, watched/progress actions, tracking-list picker and recommendation feedback. Available actions depend on actual provider/content capabilities.
- Quick details now includes an expandable collection/folder membership picker. Existing folders can pin or remove a title locally; a new collection and folder can be created with the title pinned in one durable operation.
- Folder removal is an explicit typed exclusion, not deletion from Library, downloads or history. Folder editor lists exclusions and provides Restore.

### Local smart and manual folders

- Collection data now preserves manual title pins, typed exclusions and optional smart rules alongside existing catalogue sources. Unknown collection/source JSON fields remain preserved by the existing JSON merger.
- Added editable AND/OR rules, per-rule validation, sort order, a 1–1000 result cap and a loaded-metadata preview. Rules are applied to the folder draft, then persisted with the folder/collection Save controls.
- Supported fields: content type/anime marker, genre, release year/date, reported rating, runtime, language, country, cast, director, list membership key, completed status, reported popularity/votes, catalogue ID and reported network/platform metadata.
- Text matching supports equals/not-equals/contains; numeric and date matching supports equals/not-equals/minimum/maximum. Invalid operators and impossible calendar dates are rejected. Unknown metadata does not satisfy a rule, including not-equals. Unknown completion state is not treated as confirmed incomplete.
- Sorts: title, rating, year, runtime, popularity and recently saved. Manual pins now receive a real save timestamp.
- Membership recalculates from already-loaded Home/Library metadata, cached discovery facts, watched/progress state and collection changes. It does not crawl an entire remote catalogue or fetch missing metadata in the background. Explicit pins remain until removed, independently of automatic matching.
- Folder detail gains a non-paginated local-results tab. Loaded source pages retain their unfiltered contents so excluding/restoring titles does not permanently discard those pages from the active detail model. Existing remote pagination remains separate.
- Derived memberships feed the shared badge index without an eager circular repository dependency. Profile transitions cancel and clear the local projection. Newly-added background folder commands use a profile-addressed durable write before publishing success, and report write failures.
- Collection editor saves use the durable mutation path and preserve pins/new exclusions changed through quick actions while the editor was open. Save failure leaves the draft open with an error message. Serialization/write work is dispatched off the UI thread for this save action.

### Discovery and exclusions

- Added profile-local recommendation preferences, mood/genre/language/people/runtime filters and explainable relevance based on available Library, completion/progress, favourite people and explicit feedback.
- Added More like this, Less like this, Not interested and separately persisted Never recommend feedback; permanent exclusions require an explicit restore and are not cleared by other feedback.
- Applied exclusion filtering to recommendation/related/Home discovery catalogue surfaces while retaining explicit search and Library access. Failed preference/exclusion loads pause discovery rather than silently replacing saved data.
- Grouped loaded source variants using confirmed typed identity crosswalks; recommendations expose why a title was selected. This is loaded-catalogue identity grouping, not a whole-library/download duplicate-cleanup tool.
- Hidden Gems currently uses reported rating and vote counts relative to loaded catalogues, with available preference relevance. It is **not actual-session-statistics-driven discovery**.

### Playback timing and recovery

- Unified the existing estimated end-time renderers around playback position, duration, speed and actual wall-clock time; displays use 12-hour h:mm AM/PM and distinguish tomorrow/later dates. Invalid/unknown observations do not fabricate an estimate. Existing engine surfaces remain in use.
- Manual source selection and recovery opt-out cancel pending automatic work. Consent is rechecked after asynchronous source resolution. Unsafe post-start alternate sources are refused when timeline equivalence cannot be established. Usenet fallback sessions are cleaned up on cancellation/opt-out paths.
- Corrected a VLC source-change view-ownership defect found during source review: a new playback session now owns a keyed AndroidView, rather than retaining a view whose factory attached it to the released previous session. This correction has **not** been runtime-verified and does not prove that all VLC startup issues are resolved.

## Incomplete or unverified requested scope

- This release does **not** complete the full expansion. Actual foreground playback-session accounting/full statistics, statistics-driven Hidden Gems, the complete requested Home controls, a comprehensive duplicate-management interface, editable Watch Next and the full smart Continue Watching expansion are not delivered here. Existing corresponding app functionality is retained, not claimed as newly completed.
- The full advanced/responsive player redesign and every requested subtitle/advanced control/orientation interaction are not complete or demonstrated. Fit/Zoom/Stretch/Original engine implementations are present from earlier work, but universal engine/device correctness is not established.
- The last historical native resize run (`48397407414`, source `d2eda3b`) passed its AndroidNative and Media3 cases but failed VLC readiness after a source change and libmpv wide-video Zoom geometry. The VLC ownership correction above is source-reviewed only. The libmpv geometry discrepancy remains unresolved. Encoded black bars still require explicit manual cropping; automatic bar detection is absent.
- Smart folders see loaded metadata only. Missing actors, directors, dates, networks, runtimes, popularity or votes cannot be invented. Catalogue IDs and list keys are technical identifiers, not a complete friendly metadata-picker UI. Preview displays the first few matching candidates before folder-specific exclusions/manual pins are merged. Automatic folder results are locally derived; provider/server synchronization and recursive smart-folder dependencies are not implemented.
- Confirmed source-page membership badges cannot attest to unseen remote pages. Universal action/badge coverage through every real screen and all three styles has not been exercised on this candidate. Quick-action collection creation currently creates a collection plus its first folder; adding another folder uses the existing collection editor.
- Historical full host run `48395517212` reported **2712 tests, 122 failures, 0 errors, 1 skipped** on older source. Those failures have not been resolved or rerun as part of this build. Historical focused/API36 successes are not this candidate's acceptance evidence. Later focused run `48398556993` also failed. No failure is waived or relabelled as a pass.
- No latest-build emulator screenshots, portrait/landscape player evidence, physical-device playback, migration, offline/provider, all-screen or iOS validation is supplied. No bug-free, production-ready or whole-app completion claim is made.

## Build and licensing

Only compilation/assembly and mandatory package, certificate, ABI and alignment checks are used in the release workflow; no optional tests or device launch are performed. The exact source SHA and build run accompany release metadata. If assembly fails, no new APK is claimed.

GPLv3 application; embedded official VideoLAN LibVLC/JNI is LGPL-2.1-or-later. Notices, corresponding application source and upstream source materials/source offer accompany this release. Modification, relinking and debugging rights are retained.
