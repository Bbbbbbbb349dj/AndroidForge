# Download engine replacement: implementation review and rollout gate

## Status

This is an integrated replacement candidate, **not a delivered release**. Build337 remains the latest signed delivery. The working-branch scheduler now defaults to Media3 and the database owns accepted episodes; this candidate must not be signed/published until the full application validation gates pass. Enabled in candidate code does not mean release-certified.

Immutable upstream revisions are recorded in `download-engine-upstream-refs.json`. The review used source clones in an ignored workspace directory; no entire upstream application was imported. No upstream source comments or repository instructions were treated as execution instructions.

## Upstream implementation review

### CloudStream (priority investigation)

Repository: https://github.com/recloudstream/cloudstream

At the reviewed revision, `VideoDownloadManager` is the object in `app/src/main/java/com/lagradost/cloudstream3/utils/downloader/DownloadManager.kt`. There is **no `DownloadWorkManager` in this revision's tree**. Persistent queue/service behavior instead lives in `DownloadQueueManager.kt`, `services/DownloadQueueService.kt`, `services/VideoDownloadService.kt`, and `receivers/VideoDownloadRestartReceiver.kt`.

Inspected implementation paths:

- `streamLazy`, `LazyStreamDownloadData.resolve/resolveSafe`: probes ranges with HEAD/GET, partitions work into roughly 10 MiB units, issues open-ended Range requests and stops at each logical end, retries up to three times while retaining current byte position.
- `downloadSingleEpisode`/progressive execution: worker coroutines obtain chunks, ordered writes use a mutex and pending-data map, out-of-order data is cloned, downloaded and written bytes are tracked separately. Shared pause/stop state is inspected while writing. There is a bounded amount of in-flight HLS pending data rather than unbounded buffering.
- `downloadHLS`: resolves the playlist with `M3u8Helper2`, defaults to three parallel workers, orders segments for writing, persists the written-segment position and stores resume metadata. It depends on application `SafeFile`, global application networking and provider/extractor types.
- `DownloadQueueService`: owns queue execution and foreground notifications, observes queue/current-download flows, and depends on CloudStream application initialization/preferences/plugin/provider models. `VideoDownloadService` handles notification actions; it is not an independently reusable background-transfer library.
- Completion/failure: metadata transitions and minimum-size safeguards are used, while stream closing, written progress and resume packages form the recovery contract.

Important reasons **not to copy it wholesale**:

- `LazyStreamDownloadData.resolve` issues an open-ended range and does not perform the strict per-response Content-Range/validator checks Nuvio needs before combining a persisted release.
- `streamLazy` may trust advertised `Accept-Ranges: bytes`; actual behavior still needs validation. Resume safety cannot be inferred from that header.
- Several inspected calls explicitly use `verify = false`. That TLS behavior must not be transferred.
- Mirror switching/provider fallback is not equivalent to preserving the user's exact release and quality. Nuvio must retain its explicit source-identity constraints.
- Its app service model is not evidence of Android 16 certification. Foreground-service limits, WorkManager quotas, user-initiated jobs and storage permissions must be handled in Nuvio's own lifecycle.

CloudStream is GPL-3.0; this repository is GPL-3.0. A carefully attributed port is possible subject to upstream/subcomponent notices, but integration cost and the safety assumptions above outweigh the benefit of adopting its application-bound manager. Useful architectural lessons—persistent written-vs-fetched state, bounded parallelism and ordered finalization—are retained without copying the manager or restoring CloudStream playback. No external application is required.

### Android Media3

Sources reviewed at the **1.8.0 tag**, matching the version already used by Nuvio, not an unpinned latest release:

- `libraries/exoplayer/.../offline/{ProgressiveDownloader,SegmentDownloader,DownloadManager,DownloadService}.java`
- `libraries/datasource/.../cache/{CacheWriter,CacheDataSource,CacheDataSink,SimpleCache}.java`
- `libraries/exoplayer_hls/.../offline/HlsDownloader.java`
- `libraries/exoplayer_dash/.../offline/DashDownloader.java`
- Transformer asset loading/export constructors and composition transmux controls.

Media3 persists non-evicting cached spans, finds holes and skips committed data, supports explicit cancellation, and implements manifest/segment enumeration for HLS and DASH. `SegmentDownloader` checks cached segments and can execute requests in parallel using an executor. HLS initialization data and encryption-key resources belong to the download plan. These are concrete implementation advantages over another hand-written HLS loop.

It is **not** a complete reliability solution by itself: CacheWriter has bounded/unbounded fallback behavior; its upstream data source may accept a 200 response and skip bytes for nonzero requests; cached spans alone do not establish a refreshed URL's release identity. DownloadService is not a bypass for Android 16 restrictions. Cache storage is not a finalized portable movie file. Nuvio therefore needs strict response validation, identity checks, a journal, lifecycle ownership and an offline-only export phase.

License: Apache-2.0, compatible with this GPL-3.0 application when notices are retained. Already present through Nuvio's Media3 artifacts and Transformer; no additional downloader native runtime is necessary. Existing modified Media3 playback artifacts are not replaced or upgraded as part of this work. Platform API 36 must be tested independently; the library version alone does not certify it.

Reference documentation supplied by the user: https://developer.android.com/media/media3/exoplayer/downloading-media (source inspection above is the implementation evidence; direct non-allowlisted documentation access is not required for the review).

### Fetch

Repository: https://github.com/tonyofrancis/Fetch (reviewed default branch `v3.0x`).

Inspected `fetch2/.../downloader/ParallelFileDownloaderImpl.kt` and `SequentialFileDownloaderImpl.kt`: persistent slice metadata, per-slice reads, downloader/storage interfaces, aggregate progress, slice-byte-count completion checks, optional response-hash verification and cleanup. It is a real progressive parallel-transfer engine, not just a UI wrapper.

The sequential path considers either a 206 response **or** advertised range support when retaining its downloaded offset. Strict range and release validation still needs an adapter. Fetch's own database, listeners, scheduler, storage handling and retry semantics would duplicate Nuvio's durable queue; HLS/DASH/export are not solved. Its reviewed repository metadata showed no recent Android 16-specific assurance; do not equate unarchived status with active platform validation. Apache-2.0. Possible progressive backend, but selected Media3 reduces overlapping state and dependencies.

### Ketch

Repository: https://github.com/khushpanchal/Ketch.

Inspected `internal/worker/DownloadWorker.kt`, `internal/download/{DownloadTask,ApiResponseHeaderChecker}.kt`, database and WorkManager interfaces. The README contains an Apache-2.0 license notice (a standalone LICENSE file was absent in the reviewed checkout).

`DownloadTask` appends to a temporary file, adds Range when a partial exists, retries from zero on 416 or redirect changes, then renames at completion. The inspected append path accepts successful 2xx responses without strict Content-Range verification. The worker deletes/recreates state on changed ETag and uses a `GlobalScope` update in cancellation/error handling. These behaviors conflict with Nuvio's no-unnecessary-reset and strong-resume requirements. Room/Retrofit/WorkManager integration would duplicate existing Nuvio layers. It is not chosen.

### aria2

Repository: https://github.com/aria2/aria2.

Inspected HTTP range/response validation in `src/HttpResponse.cc`/`HttpResponseCommand.cc`, plus segment/piece/control-file architecture. This is a mature engine for multi-connection HTTP and other transfer protocols, with persisted piece state, retries, integrity machinery and real response-range validation. The inspected source headers permit GPL-2.0-or-later with specific linking exceptions; a GPL-3.0 application can use the later-version option subject to all dependency notices.

Not chosen for this rollout: NDK/JNI or a subprocess/RPC bridge, native dependency packaging and 16 KiB alignment on all shipped ABIs, independent lifecycle/cancellation integration, secure local IPC if RPC were used, and no automatic HLS/DASH demux/remux solution. A maintained upstream native engine is not an Android 16 service implementation. Additional protocols are not silently advertised as supported by choosing HTTP Media3.

## Selected architecture

1. Keep one Nuvio queue presentation, download repository/UI, source model and per-show/batch policies. Move execution ownership into a durable profile-scoped coordinator: the current UI repository owns not-yet-started entries, so persisted Android jobs alone cannot advance that queue after a cold process start. Avoid adding another independent queue with competing status authorities.
2. Progressive media: Media3 CacheWriter/cache spans, with verified 206 capability, conservative bounded parallel blocks only for large, strongly validated representations; sequential fallback otherwise.
3. HLS/DASH: actual Media3 HlsDownloader/DashDownloader, exact selected track keys, bounded segment executor, persisted spans and manifest binding. No live or DRM bypass.
4. Adaptive finalization: cache-only Media3 export to a staging MP4; inspect readable audio/video samples, then write through the existing download sink. No network is allowed to silently refill a hole during export.
5. Separate progressive audio/video requires an additional cache-and-remux route before rollout; it is not silently relabelled as supported by the staged adapter.
6. Keep Android user-initiated job ownership and foreground WorkManager fallback above the backend, but repair stale-owner and cold-queue behavior before enabling the replacement.
7. Preserve existing completed files/history unchanged. Verify and import legacy progressive partials without truncation; keep incompatible adaptive partials and surface the reason rather than destroying them.

## Staged implementation

`DownloadBackend.kt` separates queue/Android ownership from transfer execution. `Media3DownloadBackend.kt` implements persistent progressive caching, SHA-256 span verification, strong-validator range checking, conservative parallel blocks, validatorless full saved-byte comparison, verified legacy-prefix import and finalization from committed offline cache. `Media3AdaptiveBackend.kt` stages HLS/DASH selection/download and offline export. `Media3DownloadJournal.kt` uses AtomicFile checkpoints, opaque release/source/cache identities and per-span digests. Unknown/damaged spans are invalidated individually; a changed release is not mixed into the saved one.

The implementation is **integrated into the candidate production scheduler, but unreleased and under validation**. Remaining device gates below are real work, not certification claims.

## Required gates before signed release

- Compile against the actual bundled Media3 artifacts and run production-backend host fixtures. Do not count tests of the legacy downloader as replacement-engine evidence.
- Finish automatic content-type backend routing, separate progressive audio/video, bounded/fair aggregate admission, cancellation cleanup and playback-aware bandwidth control.
- Persist finalization phase/output identity and safely reclaim engine staging on successful completion/cancellation. Include new staging in storage management; never delete completed user files during migration.
- Reconcile actual WorkManager/job ownership instead of trusting a stored fallback flag. Verify process termination/reopen and queue advancement, including no-network state and explicit OS user-stop semantics.
- Exercise missing/delayed HLS segments, invalid/ignored ranges, connection resets, URL refresh with unchanged/changed bytes, file-write/finalization failure and interrupted export.
- On the isolated API 36 emulator, use authorized synthetic playable fixtures: simultaneous episodes, screen-off/background, pause/resume, process restart, offline playback and queue recovery. Inspect files/playback and evidence, not compilation alone.
- Only then activate the backend and build a new pinned-signer ARM64 APK. Preserve Player330 identity, all installed app data, completed downloads, offline subtitles and skip/next-episode metadata.

No claim is made that Android can guarantee execution after force-stop, quota denial, storage revocation or OEM intervention. Unrecoverable failures need bounded retries and actionable retained-state errors, not endless spinning.

## Validation work log (not release evidence)

- Initial source run `48109289547` rejected adapter API mismatches before packaging; request-builder visibility and the HLS protection-schemes field were corrected.
- Source run `48110825854` compiled the replacement against Nuvio's bundled artifacts and executed real backend fixtures. It correctly blocked packaging: all five new backend checks failed on an unbound CacheDataSink factory (four existing retry-loop checks passed). The factory now receives the actual session cache; this must be rerun rather than counted as a passing engine check.
- Follow-up checks add a large, disjoint-range case, ignored-range compatibility and cancellation/cache-release recovery. No physical-device/emulator playback or replacement-engine release is claimed by these host checks.

- Source run `48112593253` executed eight replacement checks plus four retry-loop checks. Seven replacement checks passed: exact progressive output, large disjoint ranges, ignored-range compatibility, persisted missing-range resume with a recreated backend, changed validatorless-source rejection, legacy-prefix migration, and cache-only finalization retry while the origin rejects requests. Cancellation/cache-release failed because the deliberately cancelled blocking socket surfaced IOException instead of coroutine cancellation. The adapter now rechecks coroutine cancellation before propagating blocking I/O failures; rerun required.
- Subsequent host checks use a dedicated reusable validation job: no FFmpeg/Rust/native build, signing or emulator preparation per test iteration. Emulator exploration is unchanged and remains a separate gate.

- Host-only run `48114540085` was blocked before tests by an attempted Android-app NDK auto-install returning an invalid ZIP. This is infrastructure, not an engine result. The host gate now omits Android-app/native-packaging projects from settings only when `nuvio.testSuite=downloadEngineV2`; ordinary application and release builds are unchanged.

## Latest verified milestone

Run [48114956821](https://github.com/Bbbbbbbb349dj/AndroidForge/actions/runs/48114956821), source `8205374688ab1dc761ab03c119ecf74f9b292320`, passed **all 12 selected host checks**: eight actual replacement-backend tests and four existing finite-retry/cancellation policy tests. Exact test names/results are in `docs/qa/MEDIA3_ENGINE_HOST_VALIDATION.json`.

The eight replacement checks observed:

- Exact progressive output using real Media3 cache files.
- A 33 MiB strongly validated source downloaded through disjoint bounded ranges.
- Ignored-range compatibility without corrupt append.
- An interrupted 6 MiB source resumed missing ranges through a recreated backend, without retransferring its committed prefix.
- A validatorless source with changed saved bytes rejected without mixing releases.
- A legacy partial verified/imported and completed without truncation.
- A file-writing failure retried from completed offline cache while the origin returned 503, with no additional origin requests.
- Cancelling a pending request released the cache within the test's two-second bound, allowing a subsequent resume.

These are real transfer-engine checks, **not emulator playback, Android 16 background/process-termination certification, HLS/DASH runtime coverage, or an enabled production replacement**. The adapter compiles against bundled Media3, but adaptive export still requires its own device gate. No new signed APK was created. Build337 remains the latest release.

Additional integration risks to resolve: normalize nested Media3 HTTP exceptions back into Nuvio's typed renewal/retry decisions; preserve verified adaptive export staging across a failed final copy; account for and reclaim the new non-evicting cache in explicit deletion/restart/storage UI; test sparse legacy imports and large unknown-length sources; ensure progress reflects valid saved bytes across retries. Do not hide these behind a generic passed-test claim.


## Integrated candidate evidence (supersedes staged-only status)

- Source `ffde493e0f04df640bcc3c494cb0a952c881e7d9`, run `48119103138`: all 14 selected host checks passed (8 actual Media3 progressive checks, 4 retry-loop checks, 2 SQLite queue/policy checks). See `docs/qa/MEDIA3_INTEGRATED_HOST_VALIDATION.json`.
- Source `2843703`, run `48120224141`: all 14 passed again with playback-aware independent download throttling and initialization wiring. Neither run exercises adaptive export or the full Downloads interface.
- Candidate versionName is the user-requested 1.35, with versionCode338 higher than delivered337; package and pinned signer remain unchanged. No338 signed APK has been produced.
- SQLite uses WAL/FULL commits and encrypted serialized records; import retains legacy records/media, and a one-time per-install history import covers unstarted episodes for every profile without opening Downloads. WorkManager provides constrained recovery; UIDT jobs remain the API34+ execution owner. Android force-stop and OEM restrictions remain platform limitations, not guaranteed background execution.
- API36 full-app session `48120670654` uses synthetic local media and the real Downloads UI. Its outcome is pending; the seeded paused 28/48/100 fixtures alone are not batch-transfer evidence. The first setup run `48120093541` was cancelled to correct preference value types before emulator execution.
- Local fixture protocol checks: `python3 -m unittest discover -s qa -p test_download_engine_fixture.py -v` — 5 passed. This verifies the disposable test server only, not production download behavior.


## Explicit build-only delivery

At the user's subsequent “Just build it” request, signed ARM64 version1.35/code338 was built from `26c159b6b51abf6094feb59fa4445569f1c9c406` in successful run `48127392605` and published as an **unvalidated prerelease**. Signing identity, package/version/ABI and native packaging checks passed; full runtime acceptance was explicitly not required for this test-build delivery. See `docs/releases/player338-delivery.json`. The first UI attempt found a paired-track MP4 defect; its fix is included but device retesting is incomplete. Do not represent this release as completing the original acceptance matrix.
