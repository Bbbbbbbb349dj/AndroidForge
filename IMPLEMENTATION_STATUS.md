# Playback integration — in progress, not final delivery

## Active crash investigation

The reproduced default Media3 LoadControl crash is fixed by9c32dd4. Deeper API36
checks then exposed a libmpv UI-thread exception and early controller-delivery loss;
73bf52a fixes both. Run47724011327 now passes all7 tests:three complete PlayerScreen
startup/re-entry/lifecycle cases and four default-profile playback cases (Exo remote
and local,libmpv remote,AndroidNative remote). These are synthetic fixtures on an
API36 x86_64 emulator,not all-title/provider or physical ARM64 certification.

Full host47724014117:2552 tests,45 failures; new default-load-control,subtitle
restore/cache,language and controller-delivery regressions pass. Android lint passed. Python QA30/30; focused protocol/state24/24 previously.

**Corrected signed APK blocked:** build321 attempt47721200423 stopped before assembly
because the original release signing key is absent from CI. Remaining cache inventory
and153 artifact names contain no signing-key backup. No new identity was generated;
no build321 release exists. Build320 remains the known-broken published binary.

The user subsequently authorized a **separate-install recovery APK**,not an upgrade.
Opt-in `nuvio.recoveryApk=true` uses `com.nuvio.enhanced.recovery` and the launcher
name Nuvio Enhanced Recovery. A new signing identity gets an encrypted offline
backup; its private recipient key stays out of Git/CI/public artifacts. Packaging
is configured but not assembled or published at this recording.

The remaining content below is historical implementation/delivery history, not
current acceptance evidence.

- Committed/pushed bd6532c: shared scheduler, sparse versioned cache, adaptive
  load control/quality, independent Android-native engine, libmpv shared HTTP,
  local offline preparation, subtitle/preview/metadata and diagnostics integration.
- Build-only run47705678262: `assembleFullRelease` succeeded; APK collection failed.
  No successful current artifact/publication, no tests executed.
- Latest worktree: explicit native failure reporting/cancellation, local AutoSync
  input, bounded HLS inspection, server embargo/circuit breaker, native focus/
  MediaSession/preview integration, strict remux and bundled FFmpeg audio conversion.
  This follow-up still needs compilation and packaging.
- Remaining functional items include fully configurable stage deadlines,
  comprehensive frozen-video/AV-divergence recovery, and faithful embedded-track/
  chapter preservation for prepared conversion copies. Original media stays intact.
- Final all36 statuses and source/APK links are not yet ready. See the manifest for
  implementation paths. No latency, device compatibility or reliability result is claimed.

Latest production stage: persisted stage/hard-cap controls; bounded renderer freeze
and libmpv AV-sync recovery; original local embedded text/chapter merge alongside
prepared primary A/V; network-change cancellation; stateless authenticated HLS
routes. Version1.32/code320. Build47706999605 found one FFmpeg MIME smart-cast
compiler error, fixed. Prior packaging failure identified as unaligned
Conscrypt2.5.2; dependency upgraded to published2.10.0 (upstream Android16KB flags).
Latest source still needs release compilation. No tests or benchmarks run.

Production follow-up: DASH addressing now routes through native shared HTTP bridge
(BaseURL, segment templates, segment URLs, timing and relocation); YouTube chunks
use the playback call scope, count chunk-boundary bytes, reject ignored ranges and
propagate errors instead of false EOF. Log sink strips URL paths and credential
fields. Provider credential refresh no longer handles decoder errors. Corrected
47707925644 compiler failure (missing mutableIntStateOf import) using the already
imported mutableStateOf API. No tests/benchmarks executed; release rebuild needed.

Build policy correction: user requested implementation first, one final APK build.
Cancelled47709184701; no replacement build started. Further source work closes
shared-flight priority inversion, native retry preference/position loss, diagnostics-
only memory sampling, stale codec outcomes, orphan sparse-cache storage and
post-start recovery deadlines. This stage is uncompiled and untested. Do not start
intermediate APK builds or claim100% correctness from source inspection.

Production integration stage closed: secondary audio attaches only after native
FILE_LOADED; audio capability queries include channel count and sample rate.
Final release-only compilation/packaging is next; no tests, benchmarks, duplicate
push-trigger builds or additional architecture audits. Source manifests/limitations
will ship with the APK. Production functionality is unverified, never100%-certified.

Release47710543451 failed before compilation: Gradle could not resolve the existing
Compose1.13.0-beta01 plugin. Upstream release/tag component coordinates confirm
stable1.13.0; switched Compose/Material3 to that published stable patch line without
UI changes. Diagnostics-only recovery performed no current APK assembly/tests;
the historical job's default trigger is now explicitly excluded for diagnostics.
Release compilation still required; no successful APK yet.

DELIVERED: full release build47711022923 at8158b8ab613b706de90d0a84fedef30c00dc6407
succeeded. Publication47713195276 succeeded without APK rebuild. Verified APK
v2/v3 signature, prior certificate2889c9fb…ecc328, com.nuvio.enhanced, ARM64-only,
code320, SHA256 and16KiB ELF alignment. Actual versionName1.29 comes from the
existing Gradle override; release is honestly named build320. APK103465855bytes;
SHA256c5da525ba060efc534761c53d81b22c9ead56ec9510e7f362219760c1efcd114.
Exact compiled source ZIP, optional20MiB parts and packaging metadata published:
https://github.com/Bbbbbbbb349dj/AndroidForge/releases/tag/nuvio-enhanced-build320-apk
All production statuses remain IMPLEMENTED_UNVERIFIED. Requirements3,28–30,34
are BLOCKED by the explicit no-testing/benchmarks/repeated-audits instruction.
No runtime, device compatibility, latency, reliability or performance claim.
