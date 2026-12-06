# Current implementation boundaries

- Latest production source is functionally integrated but untested. Verification
  requirements have been explicitly deferred by the user; no all36 verification
  or device/performance claim is made. Latest follow-up needs compilation.
- Run47705678262 assembled ARM64 release source bd6532c, then failed APK collection.
  A working current APK download has not been published.
- No tests, benchmarks, device runs or repeated audits are being executed, per the
  latest user instruction. No Moto G85/Android16 playback certification or measured
  performance/reliability claim is made.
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
