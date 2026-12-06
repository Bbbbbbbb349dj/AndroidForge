# Current implementation boundaries

- The all36 task is not complete; latest source is functionally integrated but
  untested, and the newest follow-up has not yet compiled.
- Run47705678262 assembled ARM64 release source bd6532c, then failed APK collection.
  A working current APK download has not been published.
- No tests, benchmarks, device runs or repeated audits are being executed, per the
  latest user instruction. No Moto G85/Android16 playback certification or measured
  performance/reliability claim is made.
- Native MediaPlayer handles progressive eligible sources; unsupported adaptive,
  DRM or rich-subtitle cases route to Exo. libmpv progressive/HLS uses shared IO;
  DASH/provider-specialized transports may still use the engine-owned network path.
- libmpv playback-restart callbacks establish playback, not a video presentation
  timestamp. Unknown first-frame/physical-link-capacity metrics remain unknown.
- Converter is offline and on-device. Remux copies compressed A/V; AAC/video
  conversions use primary A/V. Prepared output does not yet preserve embedded
  subtitle tracks or chapters; originals and external subtitles are retained.
- Stage deadline settings and comprehensive frozen-video/AV-divergence recovery
  are not fully connected. These are implementation gaps, not deferred tests.
- Historical test failures/results are not current validation. The source and
  fixture tools exist but cannot substitute for actual playback testing.
