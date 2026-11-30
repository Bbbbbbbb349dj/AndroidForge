# Player reliability source repair

This is a complete, modified standalone Nuvio Enhanced fork, not an APK or a claim of universal media compatibility. Existing fork features and the supplied Player Core v2 changes are retained.

## What changed / where to find it

| Change | In the app | Main implementation |
| --- | --- | --- |
| Original Nuvio timeline appearance | Player, both modern and legacy layouts | `PlayerTimeline.kt`, `PlayerControls.kt` |
| Reliable drag release | Drag the seekbar; release commits the last requested position rather than a stale parent value | same files |
| Rapid repeated skip taps | Player rewind/forward and double tap | `PlayerScreenRuntimeGestureActions.kt` |
| Seek acknowledgement | Timeline no longer immediately jumps back on an old engine poll; unsupported/rejected seeks time out rather than displaying fake progress indefinitely | `PlayerSeekPolicy.kt`, `PlayerScreenRuntimePlaybackActions.kt` |
| Centered controls | Fixed Sources/Audio/Quality row and three-dot menu for extras; the row does not scroll | `PlayerControlActions.kt`, `PlayerControls.kt` |
| Back-arrow corner | **Settings → Playback → Player → Back arrow on the right**. Off = top-left, on = top-right. Saved independently of PiP/chapters/themes | `PlaybackPlayerSettings.kt`, `NuvioEnhancedSettingsRepository.kt`, `PlayerControlActions.kt` |
| Non-blocking local startup | Opening file:// or content:// media, including downloaded containers with misleading extensions | `PlaybackMediaItems.android.kt`, `PlayerEngine.android.kt` |
| CloudStream header compatibility | StreamPlay and other extensions that return URL-suffix headers, cookies, referrer or user-agent | `CloudStreamNuvioAdapter.kt` |
| Signed-link format detection | Tokens containing "hls"/"dash" no longer override a direct file's format; explicit manifest flags and format query parameters remain supported | same adapter |
| Refreshed extension links | Updated signed URLs, headers and subtitles are published even when the source count stays the same | `CloudStreamLiveLinkHub.kt` |
| Extension cancellation | Leaving/cancelling an extension load no longer swallows parent coroutine cancellation | `CloudStreamPlatformRuntime.android.kt` |

## Original seekbar
The visual reference is the original clean Nuvio snapshot already present in this repository (`8738133`): modern 6 dp resting / 10 dp interacting track without the added round thumb, and the original Material slider thumb/4 dp legacy track. The fork's player theme colors and chapter marks remain. Seek state handling is intentionally fixed rather than restoring the original stale-value bug.

## Build the actual supplied source
Do **not** run the historical `scripts/nuvio_support.py` archive-reconstruction helper over this prepared tree. The project files are already complete; that helper reconstructs older release deltas and is not the build entry point for this source repair.

Requirements: JDK 17+, Android SDK/platform matching `gradle/libs.versions.toml`, accepted Android SDK licenses, sufficient RAM/disk. Android packaging of native code also requires the configured NDK and Rust/cargo-ndk toolchains. Gradle downloads dependencies from Google/Maven/JetBrains repositories. Network access to those repositories is required.

```sh
chmod +x gradlew
./gradlew -Pnuvio.android.distribution=full -Pnuvio.testSuite=repair \
  :composeApp:testAndroidHostTest :androidApp:compileFullDebugKotlin
```

For a development APK, with Rust Android targets/cargo-ndk and the NDK installed:

```sh
./gradlew -Pnuvio.android.distribution=full :androidApp:assembleFullDebug
```

Release signing keys are intentionally not shipped. Existing signing continuity must be maintained by the owner for install-over updates. Debug packages are not substitutes for signed release updates.

## Validation and limitations
See `PLAYER_REPAIR_VALIDATION.md` for actual results. Regression coverage includes seek acknowledgement/clamping, a Compose seek-drag test with a deliberately non-updating parent, back-arrow preference persistence, local MIME warmup, encoded/header-case handling, signed-token classification and same-count live-link refresh. Existing v1.25 player/download/settings regressions remain enabled.

No honest implementation can promise "any file without lag": DRM, unavailable codecs/hardware, non-seekable servers/live streams, bandwidth, expired provider links and third-party extension ABI/site changes remain external constraints. StreamPlay/CloudStream compatibility paths are preserved and regression-tested synthetically; live extension/provider and physical-device playback must still be tested with real sources. Local MIME sniffing runs before engine creation on an IO dispatcher; a slow document provider can still delay opening its media, but does not block the UI thread.

The broader app review and additional Home/library/subtitle fixes are recorded in `APP_RELIABILITY_AUDIT.md`.

This work is a focused repair, not a certification that every app screen/extension is bug-free. No new APK was requested or published for this source-only delivery.
