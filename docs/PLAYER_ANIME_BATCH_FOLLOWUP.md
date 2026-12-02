# CloudStream settings, anime enhancement and batch-download follow-up

## Scope and status

This report describes changes for the latest request only. Existing cumulative work in the checkout was preserved. No theme/background redesign, user-preference reset, APK build, emulator session or cloud workflow was performed for this follow-up.

**These source changes are not in the previously supplied v1.28 APK.** Full Android compilation and phone/GPU/provider validation remain outstanding. Full upstream CloudStream UI/settings parity is still not complete.

## 1. CloudStream selection

- Fixed the **active** Settings → Playback → Player → DECODER → Playback Engine dialog. It previously listed only ExoPlayer/libmpv/Auto even though another, older dialog listed CloudStream.
- Current and older dialogs now share `availablePlaybackEngines`.
- Full distribution lists CloudStream (built-in), Nuvio, VLC, libmpv and Auto. Store distribution still excludes unsupported CloudStream.
- Added the missing VLC description mapping and CloudStream description in the active dialog.
- External-player mode must be off for internal-engine selection to be enabled.

## 2. Anime4K / anime upscaling audit and fixes

### What was wrong

Bundled Anime4K shaders and a GL effect implementation existed, but the runtime never passed `isAnimePlayback` into `PlatformPlayerSurface`, and the Android playback engines did not attach the effect. The existing target was also 1440p, not 4K. The Android in-player enhancement panel was unreachable and did not receive live enhancement status. Auto mode normally chose libmpv for anime, which does not attach this Media3 GL pipeline.

### What changed

- Pass anime detection from playback runtime to Android, Nuvio/ExoPlayer and built-in CloudStream.
- Use available matching metadata when deriving anime genres/country.
- Attach Anime4K GL effects to the actual Media3 players; changes to the two enhancement toggles update effects during supported playback.
- In Auto mode, anime enhancement enabled **before playback starts** selects the effect-capable ExoPlayer engine. Explicit engine selections are not silently overridden. Existing engine freezing after playback starts remains intact; reopening playback or switching engine is needed if Auto already selected libmpv.
- Render supported anime to an aspect-preserving UHD envelope: 3840×2160 for 16:9, 2160×3840 for portrait 9:16, 2880×2160 for 4:3. Do not downscale higher-resolution source material as part of this feature.
- The pipeline uses **Anime4K CNN x2 followed by GPU resampling where necessary**. A 720p source therefore receives a CNN pass to 1440p and resampling to a 2160p output frame. This is not multiple neural passes or recovered native-4K detail.
- Keep independent restoration/line-sharpen controls. Sharpening alone does not upscale the image.
- Reuse scratch textures after their final consumer rather than allocating a separate texture permanently for every restore/CNN pass. This avoids making the combined sharpen/upscale chain prohibitively large at common source resolutions.
- Add GPU texture-dimension and 256 MiB texture-pool budget checks. Unsupported paths fall back without reporting successful enhancement.
- Publish the active status only **after a frame completes GPU drawing**, not merely after configuring a plan. Clear status on shader failure/release.
- Enable the Android anime enhancement panel for detected anime and pass live source/output resolution status to it.
- Correct misleading decoder-option availability: libmpv-specific options no longer appear as applicable to CloudStream/VLC, and Exo-specific options are limited to Auto/Nuvio. Anime settings are enabled for Auto/Nuvio/CloudStream, not unsupported engines.
- Update English UI descriptions to state the actual pipeline and limitations.

### Important limits

This pipeline currently targets supported **SDR** anime on **Nuvio/ExoPlayer and built-in CloudStream**. It does not run on VLC/libmpv, tunneled Nuvio playback, unsupported GPUs or HDR processing. A phone's physical display resolution does not become 4K. These are playback effects: they do not rewrite the downloaded video or change its encoded resolution. Successful isolated planning tests do not prove on-device visual quality, frame rate, compatibility or GPU execution.

## 3. Batch “same source” action

- Replace the picker action “Use [extension] for season” with **“Use same source for all episodes.”**
- Apply to all selected episodes across seasons, including seasons whose sources have not loaded yet.
- Match the provider identity, source label, normalized release label, quality and audio variant. When the source label is absent, also match the media hostname.
- Strip episode markers such as S01E02/1x02/Episode 2 from release labels; do not strip source/codec/quality distinctions.
- Resolve/select each episode from **its own** result list. Never copy episode 1's URL to other episodes.
- Leave unavailable matches unselected rather than silently choosing another source from the same extension.
- Preserve individual manual overrides and source-rule choices when search/filter text changes or additional source results arrive.
- Keep downloads already running/completed untouched.

Matching is deliberately conservative; provider metadata or hostname changes may leave an episode without a match. That is safer than silently choosing a different release or duplicating a URL.

## 4. Batch progress returning to 0%

### Problems addressed

The HLS transfer path accepted a checkpoint only when its byte count matched the partial file exactly. Missing/corrupt/stale checkpoints, refreshed playlist identities or a crash after writing bytes could make the code reopen the partial file with append=false, truncating it. HLS also published a null total at restart, and the Android scheduler replaced the saved total with null, making percentage displays return to zero.

### Changes

- Never truncate an HLS partial file just because a checkpoint is missing or stale.
- Add `VerifiedDownloadAppender`: replay/decrypt segments, compare the retained prefix in bounded chunks, then append only unseen bytes.
- Stop safely on a changed/unreadable/shortened prefix, preserving partial data.
- During prefix replay, retain the saved byte count/total rather than publishing zero or lower validation progress.
- Commit checkpoints using a temporary file, file sync and rename after output bytes are synced. Do not replace checkpoints with replay positions behind retained data.
- Treat corrupt/unreadable checkpoint text as a replay case, not permission to erase data.
- Preserve known totals when header/progress callbacks do not supply a new total.
- Merge saved Android transfer progress when resuming from stale repository state.
- Pin each existing transfer to its original download location/partial document. Changing the default destination affects new transfers, not the bytes already being downloaded.
- If the actual partial file is missing or shorter than recorded, fail with an actionable message instead of silently starting from zero.

These changes preserve data, not a fabricated completion percentage. HLS sizes are still estimates and can change. Sources that change data or cannot be safely verified may fail and require a fresh source or explicit restart. Physical-device interruption/storage-provider tests are outstanding.

## Validation performed

- `git diff --check`: passed.
- English resource XML parsing: passed.
- `tests/test_latest_player_batch_fixes.py`: 2 tests passed, including **54 isolated Kotlin checks** (15 existing shader test methods plus 39 focused cases) and runtime-wiring source assertions.
- Actual production parser, planner methods, shader-status logic, shader-code generation, engine resolver/choice helper, batch-source matcher and prefix appender were compiled/executed in an isolated JVM harness. Android/Compose/service dependencies were stubbed or excluded at the boundary.
- Covered 360p/720p/1080p/1440p/1800p to UHD planning, portrait/4:3 aspect, native 4K/8K preservation, combined shader scratch-pool planning, settings gating, Auto routing, source-vs-extension matching, per-episode URL preservation, missing-checkpoint replay, prefix mismatch, premature EOF, resumed append and multi-buffer comparisons.
- **Not performed:** full app compilation, Android integration tests, real GPU rendering, phone playback, network/provider certification, a new signed APK or cloud workflow.

Reproduction (with a JDK and Kotlin compiler installed):

```sh
JAVA_HOME=/path/to/jdk KOTLIN_HOME=/path/to/kotlin python3 tests/test_latest_player_batch_fixes.py
```

The local test tools were installed only under ignored `.cache/`; they are not app dependencies or release artifacts.

## Complete file list for this request

Paths below are relative to `composeApp/src/` unless stated otherwise.

### Settings and shared playback
1. `commonMain/kotlin/com/nuvio/app/features/settings/PlaybackPlayerSettings.kt`
2. `commonMain/kotlin/com/nuvio/app/features/settings/PlaybackSettingsModel.kt`
3. `commonMain/kotlin/com/nuvio/app/features/settings/PlaybackSettingsPage.kt`
4. `commonMain/kotlin/com/nuvio/app/features/settings/PlaybackVideoSettings.kt`
5. `commonMain/kotlin/com/nuvio/app/features/player/AutoPlaybackEngineResolver.kt`
6. `commonMain/kotlin/com/nuvio/app/features/player/PlayerScreenRuntimeState.kt`
7. `commonMain/kotlin/com/nuvio/app/features/player/PlayerScreenRuntimeUi.kt`
8. `commonMain/composeResources/values/strings.xml`

### Android anime pipeline
9. `androidMain/kotlin/com/nuvio/app/features/player/PlayerEngine.android.kt`
10. `androidMain/kotlin/com/nuvio/app/features/player/anime/AnimeShaders.kt`
11. `androidMain/kotlin/com/nuvio/app/features/player/anime/AnimeShaderEffect.kt`
12. `androidFull/kotlin/com/nuvio/app/features/player/CloudStreamPlayerSurface.android.kt`
13. `androidPlaystore/kotlin/com/nuvio/app/features/player/CloudStreamPlayerSurface.android.kt` (matching signature only)

### Batch downloads and resume
14. `commonMain/kotlin/com/nuvio/app/features/details/components/BatchDownloadDialog.kt`
15. `commonMain/kotlin/com/nuvio/app/features/downloads/BatchDownloadCoordinator.kt`
16. `commonMain/kotlin/com/nuvio/app/features/downloads/BatchSourcePreference.kt` (new)
17. `androidMain/kotlin/com/nuvio/app/features/downloads/AndroidDownloadTransfer.kt`
18. `androidMain/kotlin/com/nuvio/app/features/downloads/AndroidDownloadScheduler.kt`
19. `androidMain/kotlin/com/nuvio/app/features/downloads/AndroidDownloadStore.kt`
20. `androidMain/kotlin/com/nuvio/app/features/downloads/VerifiedDownloadAppender.kt` (new)

### Tests and report
21. `androidHostTest/kotlin/com/nuvio/app/features/player/anime/MpvUserShaderTest.kt`
22. Repository-root `tests/test_latest_player_batch_fixes.py` (new)
23. Repository-root `docs/PLAYER_ANIME_BATCH_FOLLOWUP.md` (this report)
