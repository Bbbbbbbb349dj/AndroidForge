# Build342: HEVC Main10 + AAC multichannel implementation (build-only)

## User-provided episode characteristics

HEVC/H.265 reported 10-bit, 1920x1080, 23.976 fps; MPEG AAC, six channels
(5.1), 48 kHz, multiple language tracks. The exact episode and phone codec logs
were not supplied. These characteristics do not prove a corrupt download or
identify which renderer failed.

## Implementation review and changes

1. **HEVC Main10**: streaming and local playback retain the shared MediaCodec
   renderer/selector, format initialization data and `enableDecoderFallback=true`.
   Local playback uses file/content data sources rather than HTTP wrappers and
   disregards stale remote adaptive MIME hints. Downloads document-provider URIs
   are local regardless of their authority. No profile is rewritten to Main8.
   Actual video decoder errors get a finite bundled-software-first rebuild, then
   a framework-software-first rebuild, without changing saved media or deadlines.
2. **Bundled software decoding**: earlier investigation found an actual ABI
   mismatch (shipped FFmpeg 63/61/10 vs bridge headers 62/60/9), which disabled the
   fallback at its safety check. Public headers are now pinned for the shipped
   ABI; strict major-version and symbol checks remain enabled. This corrected
   implementation has not been playback-tested after the user's stop instruction.
3. **AAC 5.1 / downmix**: keep the existing initial audio policy and stereo PCM
   processing for non-passthrough playback. On an audio renderer/codec or sink
   initialization/configuration/write failure, make one separate audio recovery
   attempt: prefer the app FFmpeg audio decoder, request normalized stereo output,
   disable encoded passthrough and tunneling, and rebuild the sink. The existing
   PCM16 processor also handles 6/8-channel-to-stereo mixing when MediaCodec is
   selected. Input sample rate is not relabeled or forced; 48 kHz remains 48 kHz.
4. **Audio sink**: record actual audio input channels/rate and the sink's position-
   advancing callback. Decoder initialization is not treated as proof that
   AudioTrack started. Audio failures cannot consume video decoder retries.
   If a local startup watchdog sees initialized video but multichannel audio that
   has not started advancing, it can make the same one-time stereo recovery before
   trying a video rebuild. The diagnostic describes observations, not a proven
   hardware-decoder failure.
5. **Multiple languages**: capture the chosen audio track before audio/video
   rebuilds, restore by identity/language/technical metadata, and only discard the
   pending selection after successful restoration. Explicit selection re-enables
   the audio track type. Do not automatically switch to another language to hide
   a decoder or sink failure.
6. **Watchdog / first frame**: a video decoder initialized callback now advances
   to WAITING_FOR_FIRST_FRAME, not a still-initializing decoder label. A late audio
   callback cannot regress it. No frame is fabricated, no startup setting/cap is
   increased, and rebuilds retain the original hard deadline. Source/buffering
   failures do not enter the video ladder merely because an error message contains
   the word 'renderer'.

## Added regression — deliberately NOT executed

`qa/generate_local_playback_fixtures.py` now defines
`hevc10-aac51-multi.mkv`: 1920x1080 at 24000/1001 fps, HEVC Main10/YUV420P10,
and two distinct AAC 5.1 48 kHz tone tracks tagged English and Hindi. The recipe
uses real six-channel tones, not stereo placeholders. No generated media binary
is committed or included in the APK.

`LocalPlaybackMatrixTest` adds file/content/HTTP cases using identical fixture
bytes, checking actual first frame/progress, HEVC Main10 codec string, resolution,
frame rate, AAC input channels/rate, language-track switching and actual audio
sink advancement. A startup-state regression covers late multichannel audio
initialization without inventing a video decoder failure. The fixture generator,
regressions, emulator and host tests were NOT run after the user said not to test.

## Build and preservation

The user explicitly requested a signed APK with no more tests. The build-only
workflow skips host/instrumentation/runtime acceptance gates and labels the
prerelease unvalidated. APK assembly still requires compilation, original signing
identity, package/version extraction and archive/alignment checks; none establishes
successful playback. No VLC integration, timeout increase, download-engine change,
data reset, uninstall, live preview or screen capture is part of this update.
