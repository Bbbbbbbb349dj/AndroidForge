# Build332 follow-up — exploratory work in progress

## Verified on the corrected fixture (build331 app)

Session `48016140836` reused application source `53c315ef3db6f6f1e67398629b1961a88cc5572b` and the existing APK cache. Only QA fixtures/interaction tooling changed:180s MP4 with two chapters, matching duration metadata, longer synthetic English subtitle cues, chapter display enabled.

- Eight applicable primary actions are visible together: Sources, Fit, Subtitles, Audio, Quality, Episodes, Speed, Chapters. A separate three-dot menu remains reachable. The menu retains the disabled Local file download entry for already-downloaded content.
- The English SRT cue is visibly rendered, not merely listed/selected in logs.
- With Wi-Fi and mobile data disabled, the episode exposes Skip Intro at approximately7s. Grouped adaptive taps activated it; the next image and hierarchy report00:12/03:00 and the Main feature chapter. The synthetic interval ended at12s, so the observed seek matches it. This validates the generated offline fixture, not remote skip-provider accuracy.
- A transient black capture during seek/buffering recovered to the generated video. No persistent black-screen regression or app crash was established.

Evidence is in `evidence/player331-after/offline-skip-intro-visible.jpg`, `offline-intro-skipped-to-twelve.*`, and `eight-primary-actions-overflow.jpg`.

## Newly observed caption collision

**Before:** With eight controls visible, the bottom-aligned English caption was drawn across their icons/labels. The visible Playback speed label also truncated. Screenshot and hierarchy: `evidence/player332-before/eight-actions-caption-collision.*`.

**Cause:** StyledSubtitleOverlay computed bottom placement from the saved subtitle offset alone; it had no information about the live bottom action row's position. The compact row displayed the full accessibility description as its visible label.

**332 source change:** Report the measured action row's distance from the Compose root bottom (including surface padding and safe-area offset). While controls are visible, set a transient minimum bottom clearance for bottom-aligned styled captions, with8dp separation. Controls hidden/locked, mini playback and PiP keep the user's original positioning. Top/middle authored subtitle blocks are untouched. No subtitle preference is rewritten and no video/decoder/source key is changed. The speed action uses its current speed as the compact visible label and keeps its full description in primary/fold accessibility semantics and overflow.

The custom StyledSubtitleOverlay paths are covered by this change; native ASS/libass positioning is not claimed to be fixed or verified by it. Multiline/large-font, portrait, different safe areas and non-ExoPlayer renderers still need representative runtime inspection.

## Build/revisit status

- Source `3c97bdf09c5cd1e56a7ef23c11f746a8361c82ba`, versionCode332, versionName1.33.
- Compile-only x86_64 run `48018990714` is running. Earlier run `48018892257` was canceled during cache restore, before APK compilation, to preserve full fold accessibility descriptions in the same update.
- Next: install the cached-signer QA APK into the same live session with data retained; revisit the caption/control collision and speed label. No332 runtime or signed-release success is claimed yet.
- Signed331 remains published and immutable. A332 release will use a new release tag and the same pinned Player330 package/key after the revisit.

## User-prioritized spacing correction

The user specifically reported too much space between the bottom actions and seekbar and asked to spend effort only on noticeable annoyances, not invisible/minor cleanup.

Source `a1714ec97aef93b02601c8e164cb89cb2fa4ece0` centers the visible modern seek track within its existing48dp touch target (previously drawn at8dp, leaving40dp beneath) and reduces the explicit seekbar/action spacer from16dp to4dp in both layouts. Modern track-to-actions spacing is reduced by28dp without overlapping or shrinking touch regions. Saved action-row appearance preferences and playback logic are untouched. Compile-only run: `48020641042`; runtime spacing revisit pending.

The caption-only APK from successful compile run `48018990714` could not replace the old cached QA application in live session48016140836: `adb install -r` exited1. The existing console did not retain installer stderr, so a signature mismatch is plausible but **not confirmed**. No uninstall/data-clear workaround was attempted. That finite session was asked to stop cleanly (`52548c25`) to retain artifacts; the spacing build will be visited with a fresh isolated fixture session using its cached APK. Do not claim the332 changes are runtime-verified yet.

A category-edit attempt on331 did not establish an app defect: the text-based Save matcher first hit the explanatory sentence instead of the Save button. A second batch did not yield its final record before the session stopped. Existing storage still showed Watching; this is not evidence of category resets without a confirmed successful Save.

## Spacing runtime revisit and native-caption follow-up

- Compile `48020641042` succeeded for application source `a1714ec`.
- Fresh cached-APK session `48022118136` (infrastructure `bcf63a5`,35min) actually played the downloaded180s episode offline. Current profile name is QA Spacing. Screenshot/hierarchy in `evidence/player332-after/tighter-spacing-native-caption-still-overlaps.*` show the track visibly closer to the action surface; touch targets retain their sizes. This revisit showed six primary actions under the current/default toolbar setup, not the earlier eight-action configuration. Do not claim an eight-action332 comparison yet.
- Native SRT selected through the visible subtitle picker still overlapped the toolbar. Thus the styled-only fix did **not** address the observed Media3 path. This failed revisit is retained deliberately.
- Source `adcb69f94d3e4fa8b317d7f747bf987a8fb79859` additionally reads the transient measured-clearance CompositionLocal in ExoPlayerSurface and applies it as native SubtitleView bottom padding in AndroidView.update. Saved style/video geometry remain unchanged; hidden controls yield0padding. ASS/libass coverage still not claimed. Compile-only build `48024839331` running; **native correction not yet compiled/revisited** at this writing.
- The native-build watcher is running locally; its log is `.cache/qa332-native-build.log`. After success, try `install_from_run` into48022118136 (the fresh APK now uses the shared QA debug key). Never uninstall/clear user data. Revisit both visible and hidden controls with the selected English SRT. If the session expires first, reuse the exact-source cached APK in another finite environment.
- Current session's stored `shared_prefs/nuvio_player_settings.xml` is an empty map. Earlier fixture settings must not be assumed active here. No user-settings-loss defect is inferred from synthetic seeding alone.
- Signed331 unchanged;332 not yet released. Prioritize this spacing/caption usability work over cosmetic/invisible cleanup, per the user's explicit instruction.

## Streamplay report and included app-side recovery correction

User reports intermittent blocked/nonplaying/excessively buffering Streamplay sources and explicitly requests the APK containing all accumulated work plus this issue.

Code inspection found auth-refresh eligibility required a recognizable expiring URL query (or the reuse-link cache). CloudStream extractors can instead use opaque paths and refreshed Cookie/Referer headers. Also, both candidate selection and final validation rejected an unchanged URL even when its request credentials changed.

The332 update now permits CloudStream access-error re-resolution on observed HTTP401/403/410, accepts changed sanitized request headers at the same URL, retains the pending resume position/fraction before playback starts, and updates external subtitles with the refreshed stream. Retry memory survives engine/header resets: at most one refresh per failed video/URL and at most three distinct failed URLs per video during that player-screen lifetime. Unchanged credentials, manual source changes, other providers and decoder/throughput errors do not trigger indefinite refresh. Existing rate-limit/Retry-After behavior, cross-origin credential isolation, TLS validation, buffer sizes and decoder selection are not loosened.

A focused existing test file has a new same-URL/changed-cookie candidate case (not executed by the release-only build). No exact Streamplay provider URL, real extension or provider account was supplied or available in the isolated emulator; this is **not** a confirmed reproduction/fix of all reported upstream failures. Insufficient CDN bandwidth and external restrictions can still cause buffering or blocks. Do not claim blanket Streamplay playback success.

Native-caption correction compile `48024839331` succeeded; the previous session expired successfully before its final native-caption revisit. Signed332 is now being requested with honest release notes; final native-caption/real-provider runtime coverage remains limited.

## Signed delivery

Signed build `48029788041` completed successfully for source `249bde0897773e9332648e838bc91e5bffe3edfe`. Release: https://github.com/Bbbbbbbb349dj/AndroidForge/releases/tag/nuvio-player330-build332-apk . Package/signing identity remains Player330; versionCode332. Delivery URLs, asset sizes and GitHub SHA256 digests are recorded in `docs/releases/player332-delivery.json`. No local independent APK download/hash is claimed.

A cached native-caption-source session `48029793776` was also used (app `adcb69f`, not the final Streamplay change). Guest profile QA Native Caption reached downloaded episode playback offline, and logs showed selected English SRT and playback advancing without terminal errors. However screencap/hierarchy operations timed out during the final comparison; no after-image sufficient to verify native-caption positioning was obtained. Thus the release notes deliberately retain that runtime limitation. This is not physical-device or real Streamplay certification. Session requested to Back/stop cleanly; no personal data/accounts were used.
