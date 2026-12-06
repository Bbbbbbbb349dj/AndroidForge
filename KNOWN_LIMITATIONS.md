# Current implementation boundaries

- **Build320 has a user-reported critical regression:** every playback engine
  immediately crashes on Android16, regardless of title. Root cause has not yet
  been reproduced or fixed. Do not treat the published APK as playback-verified.
- Testing is now explicitly authorized. The first full host run executed2545 tests
  with57 failures; the next executed2546 with56 failures. The latter includes the
  passing Hindi/Japanese offline-cache regression and real deferred-MKV fixture.
  Focused protocol/state Gradle tests passed in47715474584. Android16 runtime
  reproduction is still pending; earlier attempts failed test-harness compilation.
- Build320 and its exact source ZIP are published on GitHub Release
  `nuvio-enhanced-build320-apk`. APK signature v2/v3, same prior signer, package,
  ARM64 ABI, versionCode320, checksum and16KiB ELF alignment were checked.
  No Android device installation or playback verification was performed.
- The existing `gradle.properties` override makes the APK display versionName1.29,
  despite xcconfig marketing1.32. The delivery is named build320 (newer than
  code310), not falsely labeled versionName1.32; no cosmetic APK rebuild was done.
- Native MediaPlayer handles progressive eligible sources; unsupported adaptive,
  DRM or rich-subtitle cases route to Exo. libmpv progressive/HLS uses shared IO;
  DASH now rewrites native addressing into shared IO as well. Provider-specific
  third-party extraction transports are not blindly intercepted. Native MPD
  patch/XLink support remains limited by bundled libmpv/FFmpeg. XML DTDs/entities,
  graphs >2MiB or expanded manifests >8MiB are rejected, not silently bypassed.
- libmpv playback-restart callbacks establish playback, not a video presentation
  timestamp. Unknown first-frame/physical-link-capacity metrics remain unknown.
- Converter is offline and on-device. Remux copies compressed A/V; AAC/video
  conversions use primary A/V. In-app prepared playback merges original local
  embedded subtitles and reads original chapters; the MP4 copy alone does not
  contain those original tracks. Original local media is retained for the session.
- Stage deadline controls, bounded renderer-liveness recovery and libmpv AV-sync
  recovery are now connected but untested. Some platform engines do not expose
  independent A/V presentation clocks; unknown timing metrics are not inferred.
- Historical test failures/results are not current validation. Requirements3,28–30,
  and34 involve reproduction, testing, benchmarks or repeat review and are BLOCKED
  by the explicit instruction not to execute those activities. They are not marked
  verified or silently waived. Production functionality is IMPLEMENTED_UNVERIFIED.
- Native decoder/renderer timing callbacks differ by engine. No fabricated physical
  link capacity, per-frame platform A/V clock or libmpv presentation timestamp is
  reported. Original subtitle/chapter metadata is retained alongside prepared A/V;
  MP4 export is not advertised as an archival copy of every source track.
