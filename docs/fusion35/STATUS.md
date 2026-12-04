# Nuvio Fusion 1.35 candidate implementation and audit

The baseline is AndroidForge's `nuvio-fusion` branch at `c394e3bd98aa9f4f2c628c478cf2a7ce4c6e3fac`. The last successful baseline release was 1.34, run 47187369450. The 1.35 build overlay contained invalid Python quoting and failed to materialize. The baseline digest manifest and each applicable overlay were checked and the resulting Android, common Kotlin, and native sources are committed directly. The former overlay files remain as historical build inputs.

## Playback and native code

- Compose player state owns source identity, playback controls, track preferences and recovery attempts. The Android engine dispatches to Media3, libmpv, VLC or the plugin player. Explicit engine settings and the HDR-first heuristics remain. General source routing can still depend on provider text. File playback has a bounded alternate-engine path and Media3 first-frame monitoring.
- The libmpv loader only converted file URLs into native paths. Android document-provider URIs now start in Media3 and libmpv can open them through a provider-owned read-only file descriptor. The player keeps that descriptor valid until native teardown and reports provider failures to the existing player error callback. Local preview warm-up is suppressed. There was no device tombstone to establish the original crash mechanism.
- Native FFmpeg decoder discovery resolves the actual decoder registration after checking the three full library versions. Initialization is serialized with pthread_once and partial loader failures release their handles. JNI decoder creation validates string acquisition and tracks cross-thread frame dataspace atomically.
- The v1.34 release contains separate libmpv/FFmpeg and libVLC stacks, Media3 FFmpeg and gav1 extensions, libass, and standalone FFmpeg/ffprobe. The last two are used for compatibility conversion. They do not replace the FFmpeg libraries linked to libmpv. Files in the APK and exported symbols are build evidence. The baseline APK's own ELF codec pointer table contains 535 decoder entries, including VVC and dav1d. The actual exported ABI majors are 63/61/10; the Media3 software-video bridge's headers declare 62/60/9. The baseline bridge therefore rejected this library set. The candidate uses public headers from the FFmpeg revision embedded in the APK, f8bb61cd57a714b4eb8a9f8002dbb5214eed48c7, and validates complete avcodec/avutil/swscale version numbers. Encoded packets are copied into FFmpeg-owned padded buffers before decode. libmpv uses its linked libraries directly. Actual Android decode, HDR display, passthrough and per-profile support require device fixtures.

## Cinema Studio and player UI

- Toolbar entry and customization are preserved. Regular controls hide while player menus are active. Overlay menus use their own opaque surface. Earlier player-wide gradients and the floating Cinema action are removed. Intentional letterboxing stays part of the video layout.
- The output-stage GPU-next hook grades managed SDR pixels using a luma curve, gamma, a highlight-preserving gain, independent shadow/highlight weights, a luma-neutral warmth offset, and gamut-constrained chroma. It uses native grade properties when the custom shader cannot be configured. HDR and unknown transfer are guarded. The SDR correction requests a BT.709/sRGB target and BT.2390 tone mapping. No renderer readback is presented as evidence that Android rendered the shader.
- The output-grade shader computes both sides of a split from the same frame. The left side skips the grade. Global anime/neural shaders are suppressed during this comparison. Both halves share native decoding, scaling and output colour management. Profile-scoped preferences save the current picture and sound settings and a grade bypass. The named presets are bundled values.
- Earlier Cinema sounded and looked different only if libmpv loaded the intended pipeline. Native values could be accepted without the expected pixel stage running. The split marker comes from the shader itself. A host Mesa test read back changed pixels from every grade control; Android GPU-next integration and neural hook execution remain pending.
- Existing mpv EQ, dialogue and headphone filters and 300% software volume path are included. Software gain is not equivalent to additional panel luminance or native spatial audio. Hardware brightness gestures remain hardware-limited.

## Streaming, conversion, and downloads

- Progressive range readers are gated by strict Content-Range validation and a strong ETag. Media3 uses the reader directly and libmpv uses a per-session loopback HTTP endpoint on eligible progressive sources. If a validated read fails after playback starts, sequential fallback requires the exact remaining byte range, the same strong ETag and final URL, and the same source size. HLS/DASH and other sources retain their existing paths. Cache and governor policies bound lookahead and use playback observations. No startup or rebuffer baseline has been measured on Android.
- The materialized compatibility paths include local remuxing, offline FFmpeg conversion and a bounded on-device FFmpeg-to-HLS conversion path with an encoder benchmark. Real-time conversion is restricted to eligible local inputs and wired as a playable HLS source. There is no remote service. Independent Android testing is still required for timing, seeking, thermal behavior, cancellation and cleanup.
- The persistent batch journal stores source resolution work. Android transfer ownership is generation-scoped, HLS downloads have parallel fetching and disk checkpoints, and WorkManager is available when the OS job quota blocks the normal transfer route. Physical interruption, cancellation, renewal, restart and large batch acceptance tests were not run.

## Verification and scope

- Kotlin 2.3.21 and Java 21 host tests passed the production policy harnesses with 82 playback assertions and 60 governor assertions. Two additional source-wiring tests passed.
- Host Mesa llvmpipe rendered the GLSL grade and read back eight-bit pixels. Brightness, contrast, saturation, gamma, shadows, highlights and temperature changed the sample. Split left matched the neutral RGB value (74, 107, 151), and the right measured (56, 89, 133) at contrast 30. Maximum digital brightness preserved black and white endpoints on the test patches. This test does not exercise libplacebo's hook integration.
- Compatibility is conditional on the actual built decoder, media profile, renderer and hardware. Registered decoder or demuxer metadata is insufficient to claim frame correctness. VVC, Blu-ray navigation, high bit-depth output, all Dolby Vision profiles, and licensed Atmos/DTS:X output are not certified. The Media3 software bridge presents 8-bit YV12 and is not a full HDR color pipeline. APK installation does not by itself exercise this fallback decoder.
- Comprehensive native crashes, frame freezes, rendered FPS, synchronization, thermal/performance comparisons, third-party extension reliability, finishing the entire diagnostics list, full LUT and custom shader management, named custom preset library, full audio suite, device-specific tuning, watching statistics and release calendar are open. Physical Android and Moto G85 verification were unavailable.

## Build and delivery

The baseline APK carried 31 ARM64 ELFs. Its Conscrypt 2.5.2 JNI library was the only entry with 4 KiB load alignment. The full distribution now uses Conscrypt 2.10.0, whose published ARM64 ELF has 16 KiB-aligned load segments. AndroidForge checks every packaged ELF and verifies the APK ZIP alignment. This is an Android 16 packaging check. Device installation and TLS compatibility remain separate tests.

Use the AndroidForge workflow `.github/workflows/build-nuvio-fusion.yml` on the dedicated branch. It stages the pinned upstream FSRCNNX 1.1 files and corresponding source, builds the independently pinned FFmpeg/x264 tools, and assembles the full ARM64 Android candidate with Java 21, Android SDK/NDK, CMake and Rust. Its Gradle command is:

```sh
./gradlew -Pnuvio.android.distribution=full -Pnuvio.apk.abis=arm64-v8a \
  -PreleaseMinifyEnabled=false :androidApp:assembleFullRelease \
  --no-daemon --stacktrace --max-workers=2
```

The workflow publishes signature and SHA-256 evidence, native corresponding source, and build logs. An in-place upgrade requires the existing package ID and the same signing key. CI can use the configured Nuvio release secrets. If it falls back to a generated debug key, compare the SHA-256 signing certificate before expecting an in-place upgrade. The v1.34 baseline used a debug certificate.
