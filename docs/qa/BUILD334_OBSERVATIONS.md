# Build334 — batch download episode source planning

## User report

Selecting five episodes shows results only for the first two (e.g.5/6); later episodes (7/8) remain loading. Selecting Hindmoviez for episode5 should stop that episode's scan. The same-source-for-all option should carry that source choice to the other selected episodes, using their respective episode links.

## Code findings and changes

- Explicit override previously set userOverridden but left the episode's loader alive. Two global source permits stayed occupied while every slower provider finished. There are now individual cancellable episode jobs; committing a manual choice stops only that episode and frees its permit. Stop/close cancel the plan's jobs; scans from another season no longer replace the one shared activeScanJob. Callbacks require ownership of the active plan and live scan/worker jobs, and a manual choice remains frozen.
- The old90s timeout wrapped the loader's emission receive loop, not provider setup. An outer episode deadline now covers setup and scanning. Ordinary scans retain partial links and move on12s after a usable candidate first appears, rather than holding the slot for unrelated long-running extractors. No-result scans retain their90s provider budget. A pending shared-source preference does not settle early on another provider's result. Manual/shared-source matches stop immediately. Waiting episodes have a distinct waiting-for-slot label instead of implying active scanning.
- Shared preference matching used exact sourceName/releaseName/quality equality; those fields can contain episode numbers and per-episode quality. Source identities now normalize episode and quality decorations. Quality is preferred, not required; a known audio variant stays constrained. Source/extension identity still matters: selecting Hindmoviez within StreamPlay must not silently select another extractor. Each episode uses its own source object/URL; the reference episode's URL is never copied.
- Applying a shared preference also schedules selected seasons not yet opened and retries settled missing matches. Existing matching rows lock and stop scanning; later arriving matches lock and cancel their own scan. Missing matches are not silently replaced with a different provider. Already downloaded/in-progress episodes stay excluded.
- The source override dialog previously retained a PlannedEpisodeItem snapshot captured when the row opened. It now reads the live item from the current plan, while retaining the user's in-dialog selection as results arrive.

## Verification limits and gate

Three focused test classes gate signed334: BatchEpisodeSourceScanTest, BatchSourcePreferenceTest, and existing BatchTargetsV125Test. They check a five-episode queue behind two never-finishing extractors, permit release on selection cancellation, whole-lookup deadlines/partial retention, not settling on unrelated provider results, cross-episode Hindmoviez identity/quality preference, rejection of a different extractor/extension, and independent episode target IDs. These are synthetic coroutine/model checks, not runtime proof of the exact Hindmoviez extension or complete device/UI exploration.

At source-edit time the gate, APK build and real-device revisit are pending. Build334 retains build333 and earlier accumulated work; range compatibility passed the333 gate. The same pinned Player330 signer/package is retained; original Enhanced and Recovery installations are not overwritten. No real provider URL, account or personal download data was accessed for this change.

## Expanded user requirement:28/48 episodes in one batch

The user explicitly asked to cover large batches, not only five episodes. The first334 run `48040217686` was canceled before release so this requirement can be part of the same update.

Additional code findings: the Queue action was enabled whenever any episode had a candidate; queuePlan then closed/canceled the entire plan and queued only currently available rows, silently dropping pending episodes. Only the first selected season was scheduled initially. Background queue preparation resolved episodes sequentially without a per-episode outer deadline.

Changes: all selected seasons are scheduled under the same bounded two-slot scan limit. BatchSourceProgress accounts for every selected episode, including unopened seasons. Overall ready/scanning/waiting/unavailable/already-downloaded counts are displayed. Both the UI and queuePlan reject queueing while any episode remains pending. When scans settle with missing sources, partial queueing is explicitly labelled with the ready and missing counts and requires allowPartial opt-in; no implicit loss of pending selections. Empty queue attempts retain the plan. Queued source resolution has a90s per-episode deadline so one nonresponsive resolver does not block all remaining items. Stable episode keys avoid duplicate list keys when provider video IDs repeat.

Expanded focused checks simulate28 and48 targets under the two-slot semaphore, with one unavailable episode and other extractors that emit links but never complete. Assertions cover eventual settlement, concurrency/permit cleanup, all target IDs being represented, pending/unopened seasons blocking Queue even with partial opt-in, explicit consent for a47-of48 subset, and skipping existing downloads. These are deterministic coroutine/model checks, not a provider performance benchmark or proof that48 live Hindmoviez links are available. Large batches are intentionally queued scans, not48 simultaneous provider requests, and may take minutes. External provider failure, storage/network limits and process termination can still interrupt work; no blanket no-failure guarantee is claimed.

## Actual focused gate and signed delivery

Final source `21fea147a7c62e2cb825a21b158c1e4a9ac3dfcc` was built in run `48041732709`, which completed successfully. Four selected test classes passed, including the expanded28/48-episode deterministic cases and queue-policy assertions. The focused-test step completed at10:44:49Z per Actions. Signed ARM64 assembly, pinned signer/package/version checks and ZIP/native alignment checks then passed, and334 was published:

https://github.com/Bbbbbbbb349dj/AndroidForge/releases/tag/nuvio-player330-build334-apk

Asset URLs, IDs, sizes and GitHub SHA256 digests are in `docs/releases/player334-delivery.json`. Build334 keeps versionName1.33 and increments versionCode334, updating the installed Player330 app without changing its identity. No local independent APK download/hash or actual28/48-provider-download completion is claimed. Earlier run48041691030 was canceled during preparation to correct a synthetic fixture's required provider fields, before the final gate/build; no result from that run is counted as verification.
