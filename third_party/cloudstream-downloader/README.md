# CloudStream downloader fork

Upstream: https://github.com/recloudstream/cloudstream

Pinned revision: `90b6d99b5361e56d15506e5fb94200c850a6cf49`

Reference file Git blob: `2bad4e2dcdd93369122755a7792eb07e3625c554` (matches the pinned upstream revision).

License: GPL-3.0 (see `LICENSE`). The unmodified reference file is retained in
`upstream/DownloadManager.kt`; it is not an Android compilation source directory.

## Compiled fork

`composeApp/src/androidMain/kotlin/com/nuvio/app/thirdparty/cloudstream/CloudStreamTransfer.kt`
ports these actual CloudStream routines, rather than merely using its name:

- `streamLazy`: 10 MiB lazy ranges; small files use one connection.
- `LazyStreamDownloadData.resolve` / `resolveSafe`: streaming range resolution.
- `downloadThing`: workers pull chunk indices through a mutex, with an ordered
  contiguous-prefix writer and out-of-order pending-data map.
- `downloadHLS`: pull-next-index parallel segment worker scheduling. Resources
  go into app-private cache rather than the upstream concatenated TS destination.

## Deliberate differences (not a claim of byte-for-byte 1:1 integration)

- HTTP, storage, source identity, progress and cancellation use adapters to the
  existing app queue and Android UIDT/WorkManager lifecycle. No installed
  CloudStream app, CloudStream UI, account or playback engine is required.
- TLS verification stays enabled. Range offsets/lengths and available resume
  validators are checked. No whole-prefix origin replay or span hashing occurs.
  Servers without ETag/Last-Modified can resume a checkpointed identical URL when
  its known total length matches and exact byte ranges are supported. This is
  best effort: a same-size replacement at the same URL is not detectable without
  server identity metadata or rereading saved bytes. Changed URLs/lengths/known
  validators, unknown identity/length and ignored resume ranges retain the partial
  and refuse unsafe appends. Headerless sources keep single-connection transfers.
- Range requests have exact end boundaries. Truncated final chunks fail rather
  than counting EOF as success. Cancellation propagates, and socket calls close.
- The upstream progressive pending-data map is bounded with backpressure, using
  the upstream HLS 50 MB buffer bound. Persistent queue retries are visible and
  finite rather than multiplying upstream internal retries.
- The app-private cache preserves older sparse downloads during migration.
  CacheDataSource is a storage/HTTP reader, not the Media3 DownloadManager,
  ProgressiveDownloader or SegmentDownloader. Those transfer engines are not used
  by this fork. Progressive downloads write the destination prefix directly.
- Media3's manifest parsers and offline-only container exporter remain utilities.
  DASH/paired-track downloading is an explicit extension: upstream CloudStream's
  dispatch supports VIDEO and M3U8 only. It would be dishonest to claim that
  upstream CloudStream already supplies DASH downloading.
- Existing completed files/history/profile data are not reset. Local copying
  from complete staging uses a small durable offset checkpoint, not a destination
  prefix reread. Container metadata checks remain; DRM is not bypassed.

## Concurrency correction

The previous Android queue applied an undocumented `min(configured, 3)` cap
(`2` during playback). That cap is removed. Queue pumps are serialized to avoid
concurrent recovery/observer passes reserving slots against stale snapshots.
Configured total/per-show/show-count limits govern episode admission; CloudStream
uses up to three connections within a file, with single-connection small files.
Playback retains its separate transport priority/bandwidth protection. Android
can still defer jobs and impose platform limits; configured slots are not a
promise of that many simultaneously runnable OS jobs.

## Validation status

Host run 48146250324/source `3efd742` passed 47 checks, including overlapping
progressive range requests, saved-prefix resume, HLS/DASH cache-only resource
access and metadata-only skipping of completed adaptive media. This is not
decoded-media or device-concurrency certification. See
`docs/qa/CLOUDSTREAM_FORK_ADAPTIVE_HOST_CHECKS.json`.

Work in progress. This fork has not yet passed the complete API36 acceptance
matrix or been released in a signed APK. Do not treat the rejected, abandoned
native Media3 manager experiment or build338 as evidence for this fork.
