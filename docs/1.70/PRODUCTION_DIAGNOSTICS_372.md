# Nuvio Enhanced 1.70 (372) — integrated investigation and APK candidate

Scope: current 372 native CloudStream integration branch; preserve package
`com.nuvio.enhanced.player330.preview170perf`, signer, user data, download engine,
library, settings and UI outside diagnostics. This is an incremental production
investigation implementation, not proof that all requested capabilities or
download defects are resolved.

## How to collect evidence on Moto g85, API 36

1. Open Settings > System > Diagnostics > Diagnostics Center. Select
   **Download and batch download** and **Detailed**. Start session.
2. For a single download: open a title, select the intended provider/source,
   start the download, leave the queue visible long enough to record progress.
   At a failure/stall/missing asset, use **Add incident marker** and select the
   matching problem. Do not delete/restart a failed transfer before export.
3. For batch: select a season and episodes, choose quality/audio/subtitle
   settings, queue the batch, let the queue continue; mark any failed or
   stuck episode. The batch correlation identifies enqueue attempts; actual
   download task transitions report persistent queue outcomes separately.
4. For offline playback: play the completed local file, select subtitles/audio,
   invoke available skip controls. Record missing assets and playback problems
   with markers. If testing without connectivity, start the session first,
   disable network yourself and play a completed download. No automated
   offline-playback success is inferred from a file existing.
5. Stop and choose **Export current / crash diagnostic ZIP**. Share the ZIP
   using Android's chooser. A previous retained session can be exported separately.
6. If the app crashes, reopen it and export the recovered session. The latest
   incident and process exit information are included when available.
7. Use **CloudStream compatibility** for repository/install/settings, catalogue
   versus external-catalogue selection and source-picker reproduction. Use
   **Performance and UI lag** or **Memory and OOM** for lag or heap growth.
8. Diagnostics do not upload automatically. Media titles, URLs, authentication
   headers, raw provider/media identifiers, filenames and user database contents
   are excluded. Review the ZIP before sharing it.

## Instrumentation coverage (current code, not universal device verification)

| Category | Actual instrumented code paths and evidence | Limits |
|---|---|---|
| P0 downloads | DownloadsRepository enqueue action/results/identity; AndroidDownloadStore durable transitions, bytes, retries; DownloadQueueCoordinator slot limits and owner recovery; AndroidDownloadScheduler worker start, header latency, progress, retry, URL renewal and finalization; CloudStreamDownloadBackend transfer and partial identity checks | Source advertised quality not reliably parsed across every provider; no guaranteed actual decoded quality until playback; user command reason and first payload byte partial |
| P0 batch | BatchDownloadQueuer batch ID, per-episode resolver duration/result, enqueue outcome, accepted/failed/unattempted, task association; durable task state and snapshot | No new DB migration for persistent batch ID; after journal rotation batch membership may be lost; enqueue success is not media completion; full historical batch manifest unavailable |
| P0 retry/recovery | Persistent transfer restore, missing execution owner, scheduler fallback, retry wait/state, expired-source refresh, partial validator and byte count checks | No automatic corruption repair; stall/queue starvation checks limited to observed progress and owner state |
| P0 media | HLS/DASH manifest/track selection, adaptive plan/remux; MediaExtractor actual container track width/height/channels/sample rate and readable first sample; final byte-size validation | No full audio/video synchronization measurement, universal segment-by-segment trace, complete codec/language export or playback verification |
| P0 subtitles and skip | DownloadSubtitles discovery, retry result, stored sidecar/manifest and missing candidates; OfflineSkipMetadata provider-fetch/timeout, validated interval timing, companion persistence/identity validation; offline seek request | Fetch vs parse error not always distinguishable, engine rendering measured by existing player logs; no fabricated markers; exact seek completion correlation incomplete |
| P0 offline | Local file resolution, downloaded source and local subtitle count, optional marker network refresh, existing player engine signals | User must manually exercise offline playback; engine telemetry not correlated to every local task, no automatic network blockade |
| P0 crash/export | Existing rolling history, low-allocation OOM marker, historical OS exits, incident snapshots, SHA-256 manifest and full ZIP CRC/size/checksum validation | No guarantee of last queued records on sudden death, all native crashes/ANRs, global logcat or raw tombstones |
| P1 CloudStream | Existing route mapping, provider calls/rejections, native settings discovery and ABI diagnostics; resource load mode, native unload, explicit dependency linkage and owner-scoped action tasks | StreamBoost full GeneratorPlayer/FullScreenPlayer app ABI **not implemented**; arbitrary plugin jobs and private sockets not controlled; arbitrary undeclared Android activities cannot be started |
| P1 add-ons/network | Existing shared and plugin HTTP instrumentation; actual CloudStream download HTTP listener preserved alongside call cancellation, parent task link, headers presence/range status/HTTP response type | Third-party clients outside host control, exact wire first-byte or TLS stats for pooled calls not universal |
| P1 memory/performance/storage | Existing device/heap/frame/heartbeat/ART metrics, database timing, queue snapshot, metadata parsing/cache evidence | No system profiler, automatic leak proof, exact recompositions or end-to-end latency; queue snapshot capped 512 tasks, no complete orphan-file scan |
| P2 sessions | Twelve real category presets, editable category gates, verbosity, pause/resume, session ID, 30 minute limit, incident types, current/one previous export, clear with confirmation, restore configuration defaults | Fixed conservative limits (8 MiB current ring plus incident/previous copies); only one previous session; not full history, free-text notes, screenshot capture, configurable export size or guided step wizard |

## Export schema 2

JSONL event fields: sessionId, eventId, pid, timestampMs, elapsedRealtimeMs,
threadId, subsystem, operation, severity, code, correlationId, parentOperationId,
metrics. Task/provider/media correlations are private-key pseudonyms; the key
never leaves the local app. IDs change on a new explicit session. Session state
is persisted in an AtomicFile and recovered on startup. A process-local event
counter resets on restart; retained counts are derived from export; records may
be dropped due to queue saturation or rate limiting. Raw ring records can span
different session IDs, particularly the first session. ZIP entries include
timeline, categorized records, incidents/errors, session, summary, device state,
persistent queue snapshot, observed batch enqueue summaries, coverage, manifest
and checksum validation. Previous session device snapshot is from export time.
The ZIP is streamed on the diagnostic worker; derived sections are spooled to
temporary local files. Counts are observations, not a root-cause diagnosis.
Default cap: four 2 MiB journal slots, one retained previous set, one incident
set, three cached ZIPs. No export of raw media or credentials.

## Native compatibility status

The earlier settings/dependency commit passed compile and focused tests
(workflow 52679510812). This increment adds guarded, explicit non-host dependency
class lookup, owner-scoped host action cancellation and late-event rejection,
owned fragment cleanup, and public Android 30+ ResourcesLoader first with
legacy assets fallback. It intentionally cannot cancel arbitrary extension-created
GlobalScope jobs or raw Threads, cannot unload already-linked JVM classes, and
does not impersonate a missing GeneratorPlayer. Settings dialogs and compatible
fragments use the existing host Activity. Full StreamBoost compatibility
requires the genuine player/view/controller contract, to be verified against the
plugin and a real device. No fake player fragment or arbitrary activity ABI
is provided.

## Verification

New focused tests: InvestigationDiagnosticsTest (all presets/categories,
verbosity, privacy code filter); NativeExtensionOwnershipTest (retirement
cancels tracked jobs and blocks late callbacks). Existing observability, journal
and CloudStream host regression tests included in source validation. The APK
workflow compiles arm64-v8a 372 with matching dedicated signing certificate if
configured, otherwise labels staging as requiring original-certificate re-sign.
No GitHub Release is published. Device tests, interrupted transfer fixtures,
large-batch stress, measured logging overhead, actual settings fragment resource
behavior, and offline playback are not yet verified for this commit.
