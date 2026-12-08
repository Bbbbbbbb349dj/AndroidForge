# Build335 — queue scale, source expiry, stalled reads and notification identity

## Scope and truthful limits

The user asked whether48/100/1000 episodes can actually transfer simultaneously, whether queued source URLs expire, how stuck downloads recover, and for a1:1 source-title notification. Build334 checked batch planning, not those live transfers.

The user-selected total/per-show/show-count policy controls active transfers. Unlimited removes the app policy cap; it does not guarantee bandwidth, file descriptors, memory, provider quotas or Android execution resources. The OkHttp Dispatcher64/32 settings do not limit synchronous execute() calls used here. HLS buffers remain bounded separately at4. API34+ uses persisted user-initiated JobScheduler jobs, but rejected jobs can fall back to in-process coroutines; older Android uses WorkManager. A killed process, unsupported background start or device restriction can still interrupt a batch. App-side queued entries remain saved; this is not a guarantee that all remaining queued episodes start while the process is dead.

## Changes

- Notification title uses DownloadItem.streamTitle verbatim (the saved stream.streamLabel), falling back to the show title only for blank legacy data. BigText includes the full source label followed by show, season/episode and status/progress context. Android/OEM collapsed layouts may truncate or collapse line breaks; no string normalization is performed by the app.
- Source recipes are optional new persistence fields. Newly enqueued CloudStream sources save selected provider/source/quality/audio preference, account/profile ownership and resolution time. Older entries do not acquire an invented recipe. Only this supported source family is renewed; generic add-on/debrid sources are not promised renewal.
- At transfer start, a supported saved link older than5 minutes gets a forced source lookup. Access errors401/403/404/410 can also request matching renewal. The lookup uses that download's own video/season/episode IDs, the same selected provider, and requires the selected source plus known quality/audio preference. It never substitutes an unrelated provider or lower-quality link. Two concurrent renewal lookups,90s outer budget including permit waiting; the source lookup budget is85s. Profile/account must match before and after lookup. Playback callers keep forceRefresh=false by default.
- If a proactive lookup cannot produce a match, the old link is tried (it may still be valid). Failed access without safe renewal becomes actionable failure. Resuming an adaptive partial with a new manifest is intentionally refused by the renewal helper; explicit reselection/restart is required. Direct renewed partials discard inherited HTTP validators and verify the full existing prefix before appending. An unequal prefix throws a nonretryable resume error without erasing the partial. Network replay of a large prefix may take time.
- Connect/read/write timeouts remain60s. A per-response monotonic low-progress guard rejects a tiny trickle (less than64 KiB in180s of reads), so periodically sending a byte no longer evades readTimeout forever. It does not impose a total movie duration limit or count time waiting for an HLS buffer permit. Existing retry budget is4 automatic retries; failure frees repository queue slots while the repository is running. This is a network-read safeguard, not a universal watchdog for filesystem hangs, muxing, provider code that ignores cancellation, or every adaptive playlist pattern.
- Queue slot selection is one ordered pass rather than repeated sorting for every available slot. Policy semantics and persisted queue ownership are unchanged.

## Focused gate (pending at source-edit time)

Seven selected classes only; no broad historical suite or benchmarks:

- Four build334 batch planning/identity/progress classes retained.
- DownloadQueuePolicyTest: existing total/per-show/show/network/ordering checks.
- DownloadRecovery335Test: persistence defaults and source label round trip; renewal identity/quality/provider/adaptive-partial rejection; queue drain with failures for48/100/1000 entries under four slots; unlimited model policy with those counts; deterministic monotonic trickle/normal progress.
- DownloadTransfer335Test: actual local MockWebServer reads for48 concurrent small direct files with episode-specific URLs and headers; renewed-prefix comparison and mismatched-byte preservation; fake-monotonic-clock stall through the real interceptor/read path and finite retry classification; Android notification extras with exact source title and separate show/episode context.

The48-transfer test uses small local fixture payloads on a host JVM, not48 internet movies or a physical Android device. The100/1000 checks are queue/policy models, not100/1000 simultaneous network transfers. No live Hindmoviez/Streamplay extension, user account, personal library or personal download data is used. Build/signature/package/alignment results will be recorded after the gate completes. Pinned Player330 package/key and existing playback behavior are retained; do not uninstall the installed Player330 app.

## Actual gate and delivery

Source `98707a574f657ba468d9b47674f0f8a21a0eb74f`, run `48046630349`, completed successfully. All seven selected classes passed; the targeted gate completed at11:13:45Z according to Actions. Signed ARM64 assembly and package/version/pinned signer/ABI/ZIP/native-alignment verification passed, followed by successful release publication. No physical-device run or live-provider download is claimed. Asset IDs, sizes and GitHub-provided SHA256 digests are recorded in `docs/releases/player335-delivery.json`; there was no independent local APK download/hash.

Release: https://github.com/Bbbbbbbb349dj/AndroidForge/releases/tag/nuvio-player330-build335-apk

An initial source attempt (`7630c48`, run `48045679548`) stopped at compilation because BigTextStyle requires setBigContentTitle, not bigContentTitle. It published no APK. The corrected source above passed the full focused gate; no result from the failed attempt is counted as test verification.

Additional concurrency clarification: blocking transfer reads use the shared Dispatchers.IO execution pool (normally at least64 blocking workers, or CPU count if greater; shared with other I/O). An Unlimited policy setting does not allocate1000 independent blocking network threads. Do not infer actual100/1000 simultaneous transfers from100/1000 model-selected Downloading entries. Recommended practical configuration is3–4 active downloads with the remaining episodes queued.
