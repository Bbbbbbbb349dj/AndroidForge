# Current implementation boundaries

- **Build320 remains known broken.** Separate-install Recovery build321 is now
  published with the reproduced Media3 callback,libmpv UI-thread and early
  controller-delivery fixes. API36 x86_64 run47724011327 passes7/7 fixtures;
  physical ARM64 playback and all providers/titles are NOT certified.
- **Recovery is not an upgrade.** Original release signing key remains missing.
  The user authorized `com.nuvio.enhanced.recovery` with a distinct pinned signer.
  It installs alongside the old app,without deleting or automatically sharing data.
  Actual encrypted signing backup restore passed; private decrypt key is never
  public. Original-key upgrade compatibility is not claimed.
- Signed recovery build47738261911/publication47739695818 succeeded. APK source
  `397227145b78a7cc9292615f2b4f263d3f01fad8`; see `docs/releases/build321-result.json`.
- Full host47724014117 executed2552 tests with45 failures. New targeted regressions
  pass; Android lint passed. Focused protocol/state47715474584 passed24.
  Earlier run47717209410 measured24 custom-buffer Exo first-frame samples on API36,
  not all-engine/device proof. No claim of zero crashes or complete coverage.
- Build320 and its exact source ZIP are published on GitHub Release
  `nuvio-enhanced-build320-apk`. APK signature v2/v3, same prior signer, package,
  ARM64 ABI, versionCode320, checksum and16KiB ELF alignment were checked.
  No Android device installation or playback verification was performed.
- The existing `gradle.properties` override makes the APK display versionName1.29,
  despite xcconfig marketing1.32. The current recovery delivery is named build321, not falsely labeled versionName1.32; no cosmetic APK rebuild was done.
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
- Requirements3,28–30 and34 are in progress, no longer blocked by the obsolete
  no-testing instruction. Remaining failing host tests and missing runtime/device
  coverage are not waived. No claim of crash-free operation or full acceptance.
- Native decoder/renderer timing callbacks differ by engine. No fabricated physical
  link capacity, per-frame platform A/V clock or libmpv presentation timestamp is
  reported. Original subtitle/chapter metadata is retained alongside prepared A/V;
  MP4 export is not advertised as an archival copy of every source track.
