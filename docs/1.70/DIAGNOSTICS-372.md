# Nuvio 1.70 (372) diagnostics — first integrated increment

Base: `ef52fb80e1b83cab80fb118fc13be10ca93aa85c`, branch `fix/nuvio-170-372-runtime`.
No build/version/package changes, release uploads, database migration or data reset. Existing Settings > System > Diagnostics is extended; no other UI redesign.

## User workflow

1. Select Debug or DeepProfiling under Recording mode, start a test session.
2. Reproduce with an authorized local or test stream; mark an issue as soon as it happens.
3. Stop the session and export a ZIP through Android's share sheet. Review before sharing.
4. Run diagnostic self-checks separately. They test storage and the privacy-counter schema only, not the whole app.
5. For a crash, reopen the app and export; on Android 11+ process exit metadata is recovered at next launch.

## Evidence and boundaries

- Event records have wall and monotonic timestamps, process/session/event/thread IDs, severity, subsystem, code, numeric metrics and optional correlation ID. Diagnostic I/O uses a bounded 512-item queue and a 4 x 512 KiB ring in noBackupFilesDir. Retains latest incident (4 ring copies plus stack) and crash (64k text); drops and IO failures are counted. Last queued records can be lost on sudden death. Only the latest incident is retained. Export copies a consistent ring on its writer, shares via the dedicated FileProvider cache path, keeps three ZIPs.
- Standard records essential events and approximately six-second foreground frame/heap/CPU samples. Debug/active sessions include detailed events and network calls. Deep and Automated QA currently add the same detailed measurements, not a system CPU profiler or complete QA runner. FrameMetrics counts window frames, not decoded video FPS; the resume milestone is not a cold-start first-frame benchmark. Frozen frames >=700 ms; Jank deadline where available.
- Shared OkHttp, NiceHttp CloudStream host, and independent download client are observed without changing headers, caching, retries or source selection. Call duration, DNS, TCP, TLS, first headers, status, received bytes, attempts, cache event and cancellation measured as available. Byte counts may reflect multiple body callbacks. Per-process keyed request fingerprint and correlation ID identify repeated/concurrent identical URLs without exporting raw URLs. Request phase metrics of pooled connections can be zero; first headers is not wire-level TTFB. Native VLC, arbitrary plugin HTTP clients and other standalone clients are not covered.
- CloudStream records existing stages, package validation/version, class load, registration counts, missing/disabled/unverified/unsupported provider reasons, provider duration, settings/initialization exception class, link counts and cache/coalescing markers. Plugin fingerprints are non-secret public plugin-ID hash codes, not cryptographic identity. Full host API compatibility scanning, exact missing symbols and extractor-by-extractor validation not implemented.
- Media3 measures reported video size, available/selected tracks, formats, decoders, first frame, error codes, dropped frames and cue delivery counts. VLC reports track size, decoded/displayed/lost frame counters, audio and subtitle selection, and failure/recovery events. VLC track dimensions are not proof of actual surface dimensions. Quality selection records requested dimensions and warns when reported height differs; this is diagnostic evidence, not a verified playback fix. No subtitle text or media identity logged.
- Download transfer start/end/failure plus observed HTTP, queue counts at export; no per-file metadata/title/poster trace. TMDB disk-cache hits and fetch starts plus network counts, not full database/cache tracing. Navigation records route types, not route arguments.
- App lifecycle, foreground main-loop heartbeat stall snapshots, manual marker, crash structural stack, and historical exit reasons. Not a privileged ANR detector. Stack traces are bounded and omit exception messages. System logcat, ANR/tombstone raw traces, system Perfetto and GPU diagnostics are not claimed. Ordinary Android apps do not have universal access to these sources. No automatic background upload.
- Device report includes version/build, GitHub Actions SHA when supplied, package, debug flag, Android/API/device/ABIs/CPU cores, RAM, storage, display pixel dimensions, extension versions and aggregate download states. Battery level, exact build variant, hardware codec inventory, GPU driver, full settings, schema/migrations and device-wide network details remain missing. Private account details, URLs, headers, bodies, titles and filenames are deliberately excluded.
- Existing in-app debugging logs remain process-local; new durable events use controlled codes and allowlisted counters. Legacy human-readable copy uses best-effort redaction; review it before sharing. Old already-stored crash reports are not migrated or deleted.

## Verification

`ObservabilityRuntime372Test` adds pure privacy/stage tests to the existing `*Runtime372Test*` CI filter. The existing runtime372 workflow compiles and runs host tests, does not publish APKs. Local Gradle startup failed at downloading the distribution (network unavailable) and no Android SDK is installed. Until CI and phone validation succeed, compilation and runtime behavior are **unverified**. Test on Moto g85, API 36, with both engines, interrupted network, crashes/ANRs, 120 Hz scrolling and export after restart. Verify zip opens, timestamps and counts correlate, no raw credentials or media URLs, bounded storage after sustained use, and no measurable logging-induced lag.

Precise touch latency, Compose recompositions, leak detection, full automated UI/device tests, long stress test, and live performance overlay are future increments. No unexecuted tests are marked passed.


## Follow-up increment

- Settings diagnostics includes the latest window-frame/jank/freeze, heap and heartbeat sample. This is not a floating overlay.
- Device export now includes sticky battery status, validated network transport, latest observed refresh rate, advertised GLES version, video decoder capability ranges and an allowlisted subset of player config. Width and height capability maxima are independent advertised bounds, not proof a combination is decodable. Some platform queries may be unavailable.
- Added SharedRequests in-memory hit/miss/coalescing counters, local filename parse shape and poster-match/cache decisions (no filename/title), source picker candidate counts and provider fingerprints, queue status transitions, manual/automatic engine-switch decisions and network observation for local metadata.
- ZIP includes summary, manifest, raw ring and categorized views derived from recent event files; they must not be added together when counting events. Missing incident/crash/test artifacts are explicitly listed.
- Extracted bounded disk journal and added host tests for rotation, reopen and oversized records. Diagnostic self-checks additionally check journal rotation and ZIP round-trip. Full device UI, playback and extension QA remains unexecuted.

## Build-only increment (user requested no tests)

Floating performance overlay is optional and off by default, with window metrics (not screen/video FPS). Deep profiling opt-in starts a bounded 30-second, 2 MiB Java wall-clock thread stack sampler; no raw native method trace/thread names, no system Perfetto. Deep incidents include bounded anonymous thread stacks. Touch down/up queue delay and dispatch duration are measured, not end-to-end touch-to-present latency. GPU frame duration is captured only when FrameMetrics supplies it; ART GC/allocation counters and destroyed-activity reachability hints are not proven leaks. Download SQLite schema/load/write timing, subtitle fetch/parse counts, and additional host clients are instrumented. All features retain normal app behavior and no functional tests are requested in the new build workflow.

Remaining limitations: Android cannot expose arbitrary other-process logcat, whole-device system traces, raw native tombstones, or arbitrary plugin sockets via ordinary app APIs. Compose recomposition counts need compiler/debug instrumentation, exact surface-present timestamps and native VLC decoder identity need engine/system hooks. Diagnostic data covers observed code paths only, not every SDK/internal library callback. Existing comprehensive end-to-end suites require dedicated fixtures/device and are not executed at user request. The build-only workflow builds the same performance package with original dedicated signer when configured, or clearly labeled staging requiring original-certificate re-signing; never uninstall existing app to install a staging APK.
