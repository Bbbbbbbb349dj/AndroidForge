# CloudStream playback pipeline repair

## Status and evidence boundaries

Implemented source changes are described below. These are concrete defects found by tracing code, not a reproduction of every reported incident on the user's phone. The full application has not been exhaustively reviewed; this investigation covers the CloudStream extraction-to-player path, its shared subtitle selector/attachment path, Media3 startup and subtitle decoding, and affected lifecycle/recovery code.

Final focused regression results: **207 tests passed, zero failures/errors/skips**, including all **13 new CloudStream test methods**, in run [46855904768](https://github.com/Bbbbbbbb349dj/AndroidForge/actions/runs/46855904768) at source `e9754f93a84c7f5fc4a77420832932125ea90889`. **Release assembly succeeded**, V1/V2/V3 signing/package/alignment and signing-continuity checks passed, and the **exact signed ARM64 APK installed successfully on the Android 16/API 36 Google APIs emulator**. Total repaired-APK job time: 15m58s. The first run, [46852426258](https://github.com/Bbbbbbbb349dj/AndroidForge/actions/runs/46852426258), compiled the Android full-flavor source and executed 202 host tests: 200 passed, two failed. All 10 new CloudStream tests passed. The two failures were older download tests expecting behavior explicitly superseded by earlier source changes: rejecting complete chunked framing, and destructively replacing changed HLS partial data. Their assertions were corrected and additional framing checks added; download production code was not changed for this repair.

**Not verified:** playback from real CloudStream extension sources, physical-device A/V timing, visual subtitle output, Android orientation/PiP behavior, decoder performance, provider authentication/expiry in production, or absence of memory leaks over long sessions. The workspace has no attached Android device or real-extension playback fixture, and outbound access is restricted to development hosts. A successful emulator installation is not playback testing. None of the user's real-source playback checklist should be considered passed solely from these code tests.

## 1. Traced data flow

1. `CloudStreamPlatformRuntime.android.kt`: extension `loadLinks` callbacks produce `ExtractorLink` and `SubtitleFile` objects, including incremental subtitle/link updates.
2. `CloudStreamNuvioAdapter.kt`: shared `CloudStreamPlaybackSource` becomes a Nuvio `StreamItem`; header suffixes are decoded without rewriting signed media query strings. Extension subtitle URLs, headers, names and language identifiers become `StreamSubtitle` entries.
3. Shared stream launch/source-switch paths supply media headers, stream type and external subtitles to `PlayerScreenRuntime`.
4. `PlayerStartupSubtitles`, track actions and `SubtitleModal` merge extension/external entries with discovered embedded tracks in the **existing** subtitle selector.
5. Android `PlayerEngine` selects the full-flavor `CloudStreamPlayerSurface`, which instantiates the real in-process `CS3IPlayer`.
6. `CS3IPlayer` constructs HLS/DASH/progressive sources, optional DRM/playlist/separate-audio sources, Media3 track selection and renderers. The host attaches the session's actual `PlayerView` before preparation.
7. Video readiness is driven by an attached valid surface, Media3 READY, and a real first-frame callback. Media3 retains ownership of timestamps, decoder scheduling and the common A/V clock.
8. Embedded subtitles use CloudStream's custom TextRenderer/decoder and the PlayerView SubtitleView. Selected external/extension subtitles use the existing Nuvio sidecar parser/controller on that same view, with cues scheduled against the active player's media position.

## 2. Root causes and implemented repairs

### P0: Audio starts while video is absent/loading

**Defects found:**

- A remembered CloudStream session could change while Compose reused the previous `AndroidView`. The `factory` is not rerun merely because it captures a new session: the new session's player could therefore prepare against an unhosted view.
- Startup treated READY as proof that video had rendered. READY can describe a playable audio track without video output.
- Upstream `onIsPlayingChanged(true)` called `onRenderFirst()`, conflating audio clock advancement with first video output.
- Lifecycle disposal was keyed to both session and lifecycle owner; changing only the lifecycle owner could close a session still retained by `remember`.

**Changes:**

- Key the hosted AndroidView by session; bind that exact view to the attached player before `prepare()`.
- Separate session lifetime cleanup from lifecycle-observer cleanup; include Context in session identity.
- Prepare paused. Only allow `playWhenReady` when the user wants playback, the session is foreground/PiP-eligible, the surface is valid, Media3 is READY, and the current video initialization has produced a real frame. Media3 can preroll the first video frame while paused.
- Remove the synthetic first-render call from `onIsPlayingChanged`.
- Invalidate frame readiness on an explicit seek or surface loss, and pause the player clock until readiness returns. Ordinary rebuffering pauses until READY without demanding an event Media3 does not emit on every rebuffer.
- Keep the user's desired Play/Pause state independent from temporary renderer suppression.

There is no fixed startup sleep, audio timestamp rewrite, fabricated frame event or timer that merely hides the spinner.

### P0: Video stuck loading, silent failures and stale sessions

- Detect READY with no selected video group and report either missing video or unsupported video decoding rather than allowing indefinite audio-only playback. Also report an existing but unsupported/unselected audio group instead of silently dropping sound; genuinely silent videos remain allowed.
- Add a 45-second initialization/rebuffer watchdog. It attempts at most one real same-source reinitialization with saved position, then pauses and reports an error. Background time is excluded by resetting the watchdog on foreground/surface reentry. This is a failure/recovery timeout, not a startup delay.
- Decoder initialization/decoding errors get at most one host reinitialization; terminal errors include Media3's error-code name where available. This does not invent support for unavailable codecs.
- Bound the engine's previously unbounded network/live-window/playlist-stuck prepare retries.
- Guard host callbacks by attached player identity and core callbacks/text output by player identity/generation; remove listeners and cancel sidecar/recovery jobs during release.
- Report opening/loading from actual video readiness rather than READY alone. A terminal failure pauses playback and leaves an error, not silent indefinite loading. Manual Retry clears the previous error and performs actual preparation again.

### P1: Extension subtitles missing from the selector

**Defects found:** English-only filtering at discovery, registration, runtime visibility, attachment, AutoSync preparation and modal layers; host subtitle mapping hardcoded `en`; language tags and source provenance were lost. Local subtitle files were excluded from the merge, and duplicate detection depended on provider IDs rather than playback identity.

**Changes:**

- Preserve all supplied subtitle languages through the shared selection and attachment pipeline. The current request explicitly supersedes the prior English-only policy. The built-in English internet search remains English; it no longer filters extension/external discovery.
- Prefer an extension's `langTag` when supplied, otherwise retain its language name/code. Existing language normalization/display functions supply readable selector names.
- Mark extension entries `CloudStream Extension`, keep external entries marked `External`, and label CloudStream embedded tracks `Embedded` in the existing selector. No new subtitle interface or fabricated track is introduced.
- Parse subtitle URL header suffixes and preserve subtitle-specific headers. Keep local file entries and deduplicate by URL/selection identity.
- Restore real preferred-language filtering instead of unconditionally forcing English. Existing stored settings are not reset or migrated.

### P1: A selected subtitle does not render

**Defects found:**

- `loadPlayer` accepted a subtitle set without registering it with the subtitle helper before source construction.
- Remote subtitles were merged into the media graph; adding a subtitle required video-player reload, and an unused broken subtitle could hold up media preparation.
- Text parsing read the entire input array instead of the specified sample slice, then supplied the original byte length after converting text to UTF-8. Non-ASCII cues could be truncated. Fixed-length preview/sniff substrings could throw on short samples, and exceptions were swallowed.
- Binary subtitle packets were passed through text decoding/re-encoding.
- Subtitle renderer position reset used milliseconds where Media3 requires microseconds. Positive delay moved cues in the opposite direction to Nuvio's sidecar convention.
- Subtitle renderer/decoder references lived in a companion object, allowing different player instances to overwrite them.
- Embedded selection was applied only at first-render time, which could precede track discovery; tracks lacking language metadata were discarded.

**Changes:**

- Register subtitle sets before media construction in the core.
- For host extension/external subtitles, download/cache/validate the selected file only, then use the existing sidecar controller and robust Media3 parsers. Switching does not reload the video or reset its buffer. Polling is based on media position, so pause/speed/seek affect cues through the same clock, not wall-clock guesses.
- Only one cue producer owns the shared SubtitleView at a time. Suppress core cue writes while a sidecar is active; selecting Embedded or Off cancels the sidecar and clears its cues. Subtitle style continues to target the same SubtitleView.
- Preserve sample byte boundaries; parse the full converted UTF-8 array. Avoid unsafe substring lengths. Preserve binary packets for their actual parsers. Surface parsing exceptions instead of swallowing them.
- Opt out of extraction-time subtitle transcoding for CloudStream's legacy custom decoder path, and delegate otherwise supported subtitle formats, including CEA, to Media3's decoder factory.
- Reset in microseconds through a Media3 playback-thread message rather than invoking renderer methods from the UI thread; use consistent positive-delay semantics; keep mutable renderer references per CS3IPlayer instance.
- Reapply pending embedded selection when tracks arrive, retain unlabeled-language embedded tracks, and avoid reclassifying preloaded external tracks as embedded.
- Validate downloaded subtitles with the same robust parser family used for playback. Download/parsing failure reports a toast; runtime preparation failure clears the failed selection rather than leaving a fake selected label. Sidecar parse failures also report a toast. The selector still does not offer a separate persistent per-track failure badge.

## 3. Extractor compatibility and codecs

- Forward explicit `streamType` from PlayerEngine to CloudStream. Extension URLs without `.m3u8`/`.mpd` suffixes no longer lose their HLS/DASH classification at the host boundary.
- Retain original ExtractorLink objects in a bounded 128-entry, 30-minute Android store keyed by URL and case-insensitively normalized request headers between extraction and player creation. For exact URLs this preserves DRM subclasses, playlist slices, per-audio headers and provider/interceptor identity instead of reconstructing everything as a generic `Nuvio` link. The active core retains its link for subsequent retry. For pipe-suffixed URLs requiring reconstruction, generic type, source name, media headers and separate audio tracks are carried forward; DRM/playlist subtype reconstruction in that uncommon path remains a limitation.
- Enable hardware decoder fallback to other compatible MediaCodec candidates even when extension renderers are disabled. Existing software-decoding preferences and FFmpeg audio extension behavior remain in place. There is no new transcoder or universal software-video codec implementation.
- Merge separate media sources with period-time-offset adjustment. Original PTS and Media3's common clock remain authoritative.
- Retain the shared OkHttp client, extension-provided HTTP headers, referer handling and provider interceptor on original links. Existing HTTP redirects are not replaced with a bespoke HTTP stack.

**Codec qualification:** H.264, HEVC, AV1, VP9, AAC, Opus and AC3/EAC3 still depend on device MediaCodec availability and installed compatible extension renderers. Hardware fallback is not proof of support for a profile, level, bit depth or codec. DRM still depends on the upstream supported scheme, device capability and valid license metadata. Expired URLs require provider/source refresh; retrying the same URL cannot mint a new token. Long-lived/restarted sessions can outlive the bounded metadata store. These flows require live testing.

## 4. Tests and build

New CloudStream tests (13 methods in the final source):

- `CloudStreamPlaybackRepairTest` in the player package: READY-without-frame rejection, unsupported-video/audio detection, readiness truth table, seek/surface invalidation, pause/rebuffer/recovery user intent, en/hi/ja metadata/header/provenance preservation, embedded/local/extension coexistence, URL deduplication and Off options; case-insensitive subtitle header overrides and header-injection rejection.
- `CloudStreamSubtitleRepairTest`: actual custom decoder parsing of non-ASCII SRT, sliced samples, WebVTT with positive delay, short input and ASS Japanese cues under Robolectric; original metadata isolation across two credential sets for the same URL.

These are deterministic logic/parser tests, **not** extractor network, codec, SurfaceView or rendered-pixel tests. Two additional download framing tests cover complete chunked framing and truncated framing. Existing changed-HLS tests now assert retained bytes/checkpoint and nondecreasing progress, matching the previous non-destructive download repair.

The final source passed all 207 focused host tests. Three local Python signing-verifier tests also passed. These Python tests exercise certificate comparison logic; they are not the APK signing check. The release build, signing/package/native-alignment checks, signing-continuity check and exact-APK Android 16 emulator installation all passed in run **46855904768**. No physical-device or actual playback test was performed.

- Build source: `e9754f93a84c7f5fc4a77420832932125ea90889`.
- APK: full ARM64, version 1.28 / code 280, package `com.nuvio.enhanced`.
- Size: 107,455,989 bytes (102.48 MiB).
- SHA-256: `be85ecccc38b3212613e5c0abddea7921bdc059545188645a5b047ddc66b491b`.
- Signing certificate SHA-256: `2889c9fbd51510cacb65f870abce2cb625fdbbd75c357348b435647c72ecc328`.
- [Download APK](https://github.com/Bbbbbbbb349dj/AndroidForge/releases/download/nuvio-enhanced-v1.28-apk/Nuvio-Enhanced-v1.28-full-arm64-v8a-release.apk).
- [Matching build-source ZIP](https://github.com/Bbbbbbbb349dj/AndroidForge/releases/download/nuvio-enhanced-v1.28-apk/Nuvio-Enhanced-v1.28-source.zip) (65,906,342 bytes).
- The version code remains 280; these assets replace the earlier v1.28 files.
- Report/release-note-only updates after the build do not change the APK source revision.
- Intermediate runs 46854056151 and 46854593239 were cancelled/superseded during the final metadata/threading audit; their partial results are not release acceptance evidence.

## 5. Modified files

The final file list is generated from the repair diff against previously published source `7d41933`. It includes the full/stub surface signatures, core engine and decoder, extraction metadata store/runtime/adapter, common subtitle models/selector/attachment/AutoSync paths, Android subtitle cache, focused tests and documentation. See the file list appended below for exact paths.

## 6. Remaining acceptance work

- Run multiple real installed extensions with their required authentication and HLS/MP4/DASH outputs, including a separate-audio source and an expiring source.
- On the target Moto G85/Android 16, observe actual first-frame/audio start, seeking, long buffering, recovery and source switching. Measure A/V drift rather than infer it from readiness flags.
- Visually test embedded and external SRT/VTT/ASS tracks in multiple languages, including delayed downloads, errors, Off, rapid switching, episode changes, speed changes, recreation, orientation, fullscreen and PiP. Verify authenticated redirects with real provider endpoints. ASS uses supported Media3 styles, not guaranteed full libass/font parity.
- Qualify unsupported-codec behavior and hardware/software fallback per device and codec profile; perform prolonged resource/leak checks.
- No claim of complete upstream CloudStream UI/gesture/provider parity is made.

## Exact changed-file list

- `composeApp/src/androidFull/kotlin/com/lagradost/cloudstream3/ui/player/CS3IPlayer.kt`
- `composeApp/src/androidFull/kotlin/com/lagradost/cloudstream3/ui/player/CustomSubtitleDecoderFactory.kt`
- `composeApp/src/androidFull/kotlin/com/nuvio/app/features/cloudstream/CloudStreamExtractedLinkStore.kt`
- `composeApp/src/androidFull/kotlin/com/nuvio/app/features/cloudstream/CloudStreamPlatformRuntime.android.kt`
- `composeApp/src/androidFull/kotlin/com/nuvio/app/features/player/CloudStreamPlayerSurface.android.kt`
- `composeApp/src/androidHostTest/kotlin/com/nuvio/app/features/downloads/DownloadCompletionRepairTest.kt`
- `composeApp/src/androidHostTest/kotlin/com/nuvio/app/features/downloads/TransferIntegrityV125Test.kt`
- `composeApp/src/androidHostTest/kotlin/com/nuvio/app/features/player/CloudStreamSubtitleRepairTest.kt`
- `composeApp/src/androidMain/kotlin/com/nuvio/app/features/player/InternetSubtitleCache.android.kt`
- `composeApp/src/androidMain/kotlin/com/nuvio/app/features/player/PlayerEngine.android.kt`
- `composeApp/src/androidPlaystore/kotlin/com/nuvio/app/features/player/CloudStreamPlayerSurface.android.kt`
- `composeApp/src/commonMain/kotlin/com/nuvio/app/features/cloudstream/CloudStreamNuvioAdapter.kt`
- `composeApp/src/commonMain/kotlin/com/nuvio/app/features/player/AddonSubtitleLoader.kt`
- `composeApp/src/commonMain/kotlin/com/nuvio/app/features/player/CloudStreamVideoGate.kt`
- `composeApp/src/commonMain/kotlin/com/nuvio/app/features/player/EnglishSubtitlePolicy.kt`
- `composeApp/src/commonMain/kotlin/com/nuvio/app/features/player/PlayerRuntimeAutoSync.kt`
- `composeApp/src/commonMain/kotlin/com/nuvio/app/features/player/PlayerScreenRuntimeTrackActions.kt`
- `composeApp/src/commonMain/kotlin/com/nuvio/app/features/player/PlayerStartupSubtitles.kt`
- `composeApp/src/commonMain/kotlin/com/nuvio/app/features/player/PlayerTrackSelection.kt`
- `composeApp/src/commonMain/kotlin/com/nuvio/app/features/player/RuntimeAddonSubtitleAttachment.kt`
- `composeApp/src/commonMain/kotlin/com/nuvio/app/features/player/SubtitleModal.kt`
- `composeApp/src/commonMain/kotlin/com/nuvio/app/features/player/SubtitleRepository.kt`
- `composeApp/src/commonMain/kotlin/com/nuvio/app/features/player/SubtitleSelectionModel.kt`
- `composeApp/src/commonMain/kotlin/com/nuvio/app/features/streams/StreamModels.kt`
- `composeApp/src/commonTest/kotlin/com/nuvio/app/features/player/CloudStreamPlaybackRepairTest.kt`
- `composeApp/src/commonTest/kotlin/com/nuvio/app/features/player/EnglishSubtitlePolicyTest.kt`
- `docs/releases/1.28.md`
- `docs/CLOUDSTREAM_PLAYBACK_REPAIR.md` — this evidence report.
