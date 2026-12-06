# Alternative-engine source assessment — no engine adopted

No new dependency/adapter is claimed implemented from this investigation. Existing
primary Media3 and existing libmpv remain. No alternative is certified for MotoG85/
Android16; that requires compiling the exact native artifacts and device tests.

## Sources actually inspected

| Candidate | Pinned inspected revision | Observed evidence | Adoption decision / open checks |
|---|---|---|---|
| FSPlayer `debugly/fsplayer` | `3bfb5f5ecccb418967806cb5e4c7b11ed5996588` | Root README, Android guide, LGPL2.1 declaration and actual `ijkmedia/wrapper/android/fsplayer/src/main/java/com/debugly/fsplayer/player/FSPlayer.java`: real Surface/SurfaceHolder, URL+headers, IMediaDataSource and JNI entry points. Guide documents API21+, ARM64 AAR and dependency example1.1.2; explicitly warns APIs differ by release. | Plausible native candidate, **not integrated**. Need pin an actual built AAR/source revision, verify JNI read/seek/cancellation and custom HTTP adapter, all native/dependency licenses, Android16/16KiB, subtitle/speed/render APIs and measured comparison. README performance claims are not our results. |
| KitePlayer `yuroyami/KitePlayer` | `16b92720a089e44646b57e475daa044663adcaa3` | Actual `kiteplayer-core/src/io/github/yuroyami/kiteplayer/KitePlayer.kt` has suspend open/seek, StateFlow cues and playback-core delegation. LICENSE is Apache2.0 and explicitly notes separate LGPL FFmpeg/KiteFFmpeg obligations; README advertises Kotlin2.5/Compose1.13 and0.4.0 API, pre1.0 instability. | **Not integrated**. A Kotlin API is real, but full exact-version network IO/ARM64 native artifact/render/codec/cancellation audit and dependency/toolchain compatibility remain. No claim it outperforms Media3 or runs the target hardware. |
| GStreamer `GStreamer/gstreamer` | `6398c43f13f440f52d48e546ac6bb6ce16c87806` | Actual `subprojects/gstreamer/COPYING` is LGPL2.1; inspected Android tutorial3 C/JNI source and build-file inventory. Real GstBus state/error handling, gst_element_set_state and gst_video_overlay_set_window_handle are present. | **Not integrated**. Complete SDK/plugin/license selection, actual ARM64 Android16 build and pipeline/custom-source/seek/subtitle/zero-copy/power validation remain. A tutorial is not a production adapter. |
| MDK `wang-bin/mdk-sdk` | `255d30478fd144eb8923728f044f2bf590475a97` | README and README.Android describe C/C++ SDK, FFmpeg/MediaCodec/AMediaCodec, AudioTrack and surface rendering. Root license text requires obtaining an application key for several usage classes; no blanket open-source SDK license was found at repo root. | **Not adopted**. Cannot assume redistribution/key rights or silently embed a keyed binary; exact SDK/API/binary licensing and headers need verification. No invented Maven dependency. |

Links: https://github.com/debugly/fsplayer ; https://github.com/yuroyami/KitePlayer ;
https://github.com/GStreamer/gstreamer ; https://github.com/wang-bin/mdk-sdk .
Only GitHub-hosted sources were consulted; external documentation/assets advertised
by those READMEs were not downloaded or treated as verified.

## Actual Matroska API check

Inspected the classfile constant pools and method/field descriptors in the
**currently bundled** `nuvio-libass-release.aar` and `lib-extractor-release.aar`:

- AssMatroskaExtractor has a public `(SubtitleParser.Factory, AssHandler, int)`
  constructor and Kotlin default-constructor bridge.
- MatroskaExtractor exposes `FLAG_DISABLE_SEEK_FOR_CUES`, parser+flags constructors,
  `maybeSeekForCues`, plus bundled-specific estimated-seek and recursive-SeekHead
  members not present in the inspected upstream1.8 source.
- Upstream androidx/media tag1.8.0's MatroskaExtractor documents Cues pre-seeking and
  seek-back behavior. This is not sufficient to prove the bundled patch's accuracy.

**Do not flip FLAG_DISABLE_SEEK_FOR_CUES to claim a fast-start fix.** No verified
asynchronous index-injection API was found in the inspected descriptors. The flag
can sacrifice seek-map behavior; the sparse tail fixture now enables a real
controlled comparison. Baseline/updated Media3+libass index/seek tests and a safe
index strategy remain mandatory. Existence of the flag is not completion of req9.
