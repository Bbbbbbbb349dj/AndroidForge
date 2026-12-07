# Current implementation boundaries

- **Build320 remains a known-broken published APK.** The reproduced default Media3
  callback crash is fixed in9c32dd4;73bf52a also fixes a libmpv wrong-thread UI
  update and lost early controller delivery. API36 run47724011327 passes7/7
  startup/lifecycle/default-engine playback tests. No corrected release exists yet.
- **Build321 signing is blocked:** the original CI-cached release key is missing.
  Attempt47721200423 stopped before assembly. No new signer was generated. Checked
  remaining caches and153 artifact names yielded no signing-key backup. Changing
  signing/app identity requires an explicit delivery decision; do not imply upgrade.
  The user authorized a separate-install recovery package `com.nuvio.enhanced.recovery`;
  its packaging is configured,not yet built. The original app/data remain separate.
- Full host47724014117 executed2552 tests with45 failures. New targeted regressions
  pass; Android lint passed. Focused protocol/state47715474584 passed24.
  Earlier run47717209410 measured24 custom-buffer Exo first-frame samples on API36,
  not all-engine/device proof. No claim of zero crashes or complete coverage.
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
- Requirements3,28–30 and34 are in progress, no longer blocked by the obsolete
  no-testing instruction. Remaining failing host tests and missing runtime/device
  coverage are not waived. No claim of crash-free operation or full acceptance.
- Native decoder/renderer timing callbacks differ by engine. No fabricated physical
  link capacity, per-frame platform A/V clock or libmpv presentation timestamp is
  reported. Original subtitle/chapter metadata is retained alongside prepared A/V;
  MP4 export is not advertised as an archival copy of every source track.
