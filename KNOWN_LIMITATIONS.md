# Open limitations — overall task incomplete

- All36 requirements apply. Most overhaul phases are not implemented yet; see manifest.
- No physical MotoG85, emulator, Android SDK or JVM in this local sandbox.
  CI can compile/run host tests; hardware/codec/thermal measurements require a device.
- Internet from sandbox is restricted to GitHub/npm/PyPI hosts; provider fixtures must
  be local/controlled, not random live streaming sites. CI logs/artifact redirects may
  require runner-side recovery through API checks.
- Existing v1.31 has66host failures; must distinguish current-contract changes from
  actual regressions without hiding either. No before/after latency figures exist.
- Do not claim deferred MKV Cues, parallel media downloading, automatic conversion,
  full engine removal or adaptive controls until real code/API/fixture evidence exists.

## Current verified boundaries / remaining mandatory work
The updater/engine removals, validation/native-quality and startup-tracker code
have compiled at the checkpoints in TEST_RESULTS.md. Only narrow common/source/
server tests have functional evidence; the full host suite remains60failures.
No overall requirement is promoted to VERIFIED on compile-only evidence.

Open: actual P0–P6 scheduler; unified all-engine/probe/preview HTTP; validator-safe
persistent cache; Cues/MP4 index optimization preserving seek accuracy; fully bounded
cross-engine HLS inspection/dedup; runtime codec-profile+thermal ABR/database;
adaptive disk/memory buffers; measured parallel ranges/prefetch; resolver/index/
all-engine state integration and settings; circuit breakers/comprehensive recovery;
real Android local remux/audio/video conversion; metadata/subtitle/preview priority
integration; full diagnostics export/audit; all regression repairs and repeated
Android/device before/after tests; independent36-item acceptance and signed APK/
source ZIP delivery. The new fixtures/tools are not substitutes for those changes.

Deadline handling now stops Media3 loading and cancels its session-owned pooled
OkHttp calls rather than merely pausing. Real delayed-header cancellation test is
added but not yet run; legacy URLConnection/YouTube/libmpv/resolver/side channels
are still outside that scope. A stopped source can be retried explicitly; cancellation
of a disposed session remains terminal. No all-engine cancellation claim.
