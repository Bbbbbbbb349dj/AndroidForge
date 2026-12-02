# Download, subtitle and settings follow-up

## Concrete defects addressed

- Playback's root had no subsection links, and both phone/tablet subsection routes
  rendered the legacy all-in-one page. Root now links all applicable sections;
  each section renders its existing dedicated controls. Chapters and PiP are in
  Playback > Player; button ordering is in Playback > Interface > Player buttons.
  Downloads preferences also had no normal Settings-root link; one now exposes
  the existing folder, concurrency, quality and mobile-data controls on phone and
  tablet. Glass Background's setting/storage/renderer have not been modified.
- The default player ignored saved row membership/order. It now reads both lists.
  The centered row uses full-size targets without scrolling/wrapping; controls
  that cannot fit the current screen move to the three-dot menu. Saved order is
  preserved. Legacy and fold layouts still use their existing action sets.
- Choosing a batch source previously dismissed its picker immediately, preventing
  an easy select-then-apply-to-season action. Selection now stays in the dialog
  until the user chooses this episode or the season. Provider identity uses addon
  ID (name only as a legacy fallback), each episode keeps its own resolved URL,
  the reference selection is retained, and preference survives incremental source
  callbacks. Unavailable matches do not silently download another provider.
- Progressive downloads reject HTML/JSON error bodies, EOF without a verifiable
  total, and responses shorter than known source size. Initial provider video-size
  hints are retained. Existing range, validator and file-size checks remain.
  Disguised/chunked HLS is sniffed before progressive length requirements.
  A new regression test exposed a nested `return@use` that exited the input
  stream but then returned success before invoking the HLS transfer. The return
  now targets the outer response block, so every sniffed playlist reaches the
  segment downloader instead of returning with no output.
- Finite HLS playlists with declared missing segments are rejected, as are
  encrypted segments without a key URL. Existing ENDLIST, per-segment length,
  checkpoint, decryption and unsupported-remux checks remain enforced.
- Subtitle downloads prioritize available English tracks without discarding other
  languages, retain addon request headers, retry failed fetches once, and do not
  seal the manifest after a storage write failure or empty addon response.
- All in-app playback uses the shared title-search entry in Subtitles, including
  local file/content videos. Users choose an explicit TMDB title and season/episode;
  enabled subtitle addons are queried by IMDb identity. Selected local-video
  subtitles reuse the existing offline sidecar cache. English results sort first.
- Extension browser has visible Installed chips and a menu shortcut, including
  disabled installed extensions. Checksum mismatch triggers one no-cache metadata
  and package retry; checksum removal or continued mismatch blocks installation.
  Installed package hashes are pinned separately from available update metadata,
  so refreshing a repository does not compare an old install to a new release hash.
  Refresh also preserves a disabled repository's state.

## Validation

- Local Python suite: 14/14 passed after restoring available repository history.
- First CI attempt: shared/Android library compilation succeeded; 154 test entries,
  with eight Robolectric setup failures fetching SDK images (not assertions).
- Robolectric's artifact endpoint was changed to canonical Maven Central.
- Second CI run: 187 entries, one failure in the new disguised-HLS regression.
  That failure exposed the real nested-return defect described above; it was
  fixed rather than weakening the test.
- Final exact-source CI: [46432997713](https://github.com/Bbbbbbbb349dj/AndroidForge/actions/runs/46432997713),
  source `e9c71caffc2ec85a1d01a2148fb2d1c6bcc5a6d4`: **187 focused host
  tests, 0 failures/errors/skips**, plus Android app Kotlin compilation passed.
  This includes the additional Settings > Downloads link. Machine-readable
  evidence: `docs/DOWNLOADS_SUBTITLES_SETTINGS_REPAIR_RESULT.json`.

## Boundaries / device checklist

No new APK is published by this source-only validation. The already-published
v1.26 APK does **not** include this follow-up. No physical Moto G85 testing or live
provider/subtitle service certification is claimed.

HTTP lengths cannot prove a provider supplied the intended full movie rather than
an already-shortened video. Unverifiable progressive responses, live/incomplete
HLS, separate-audio HLS, discontinuities and changing initialization maps still
require another source; proper remux support is not implemented here. This is not
a promise that every third-party provider will work.

Title lookup requires functioning TMDB settings/network access, and subtitle
results require enabled subtitle addons that return tracks for the chosen title.
No English track can be downloaded if none is supplied. Verify on device:

1. Download a full movie and multi-episode season, including cancellation/resume
   and final playback near the actual end of each file.
2. Select a provider while other episodes are still loading; confirm episode URLs
   differ and unavailable provider matches remain unready.
3. Play a local file/content URI; search a title and select/cache English subtitles.
4. Reorder Sources, Audio, Subtitles, Resize, Episodes and Next; check narrow and
   landscape layouts and their three-dot overflow.
5. Toggle Chapters and PiP independently and restart the app.
6. Open Installed extensions, including disabled ones; retry the reported extension.
   A publisher's genuine mismatched checksum must continue to block installation.
