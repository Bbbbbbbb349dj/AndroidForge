# QA recovery: Original UI and batch source discovery

Current status: the v1.31 candidate compiles/signs/packages successfully and Android
lint passes. The unfiltered Android host suite executes 2,522 tests with 66 failures;
this is not a verified stable release. Device testing is still outstanding. See
`docs/audit/REPOSITORY_QA.md` and `docs/releases/1.31-qa-candidate.md` for current
build evidence and limitations. The earlier source-only notes below are historical.
The user's report that v1.30 is broken is not contradicted by compilation.

## Changes

- Remove the interface-style chooser. Ignore/migrate legacy `modern` device values
  to Original. Start in Original even before preferences load and guard the shared
  Modern rendering predicate off. No accounts/content or other preferences reset.
  Modern helper declarations remain as inactive compatibility code, not selectable
  screens. This does not claim all historical Original layout differences are repaired.
- Batch lookup budget increased from 25s to 90s because the CloudStream provider
  resolver has an 85s search/detail/extraction budget. Progressive results remain
  available immediately; there is no added startup sleep.
- Reduce concurrently scanned episodes from five to two to reduce provider fanout.
- Batch scans include other providers even when embedded links exist. Ordinary
  playback callers retain their existing embedded-link short circuit.
- CloudStream capability filtering uses content families (movie/series/live), not
  optional genres. Anime/cartoon/AsianDrama-only providers were being excluded for
  many series; actual title/episode matching still runs after provider search.
- On lookup exceptions retain partial episode results already found. Propagate
  source changes even when the result count is unchanged. Close the emission channel
  when the loader ends so late detached extension callbacks cannot retain emissions.
- Add explicit Rescan sources to the batch source step. Wait for cancellation of
  the previous scan before restarting. Keep downloaded/in-progress episodes intact.
- Shared-source matching continues to use each episode's own returned URL; never
  copy one episode's URL to every queued episode.

## Outstanding

The whole-app fault report does not identify failures for each screen/engine. No
claim is made that these source repairs fix every crash, playback, persistence,
provider, download or visual issue. Player engines, recent audio/video pipelines,
navigation and Original layout fidelity still require review. Unsupported/DRM
sources are not made downloadable merely by discovering them. Neither native
engine compatibility nor any extension site has been certified.

The checkout includes cumulative pre-existing changes across hundreds of files;
no hard reset, blanket checkout or speculative whole-app rollback was performed.
Tests/device verification remain skipped per the user's standing instruction.

## v1.31 repair candidate

- Remove the bottom controls/locked-player gradients, paused-metadata gradient and
  stacked modal gradients. Uniform dialog dimming remains; video is not vignetted.
- Exo release is keyed to player lifetime, not changes in lifecycle observer owner.
- Resize/zoom application observes zoom changes, not only controller/resize changes.
- HLS quality inspection also recognises explicit HLS stream types without an m3u8
  URL and can start when a paused stream is ready rather than waiting for Play.
- Live TV preparation preserves coroutine cancellation and surfaces failures instead
  of attempting playback with the unprepared portal/DRM URL.
- Abandoned fallback searches cannot surface an error on a manually changed source.
- Authorization is not reattached to redirected requests on another origin.
- Batch season scanning settles its planning flag on cancellation and guards callbacks
  against a closed/reopened plan, even when it is for the same title.
- Restore platform feature-policy source files missing from the resumed working tree.

This is a focused repair pass, not evidence that every line of the entire repository
has been semantically audited. Provider/decoder/device-specific errors cannot be
certified absent without runtime evidence. Tests and device checks are not run.
Build/publication outcome is recorded after the build, not assumed here.

## Permission update

The user has now authorised tests, audits and verification. Earlier statements
above describe the earlier build-only phase, not a current prohibition. The wider
QA worklog, known failing checks and current limitations are in
`docs/audit/REPOSITORY_QA.md`.
