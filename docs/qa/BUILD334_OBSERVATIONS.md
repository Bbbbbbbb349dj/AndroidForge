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
