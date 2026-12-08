# Build336 — stuck-download recovery and batch workspace redesign

## Report and limits

The user reports downloads getting stuck after some time and asks for a complete batch-download screen redesign. No exact provider URL, device log, stall percentage or reproducible failing episode was supplied. The code paths below are concrete defects/risks; they are not proof of the exact cause on the user's device. Tests use isolated synthetic fixtures, never personal accounts, downloads or libraries. The same Player330 package and pinned signing key are retained; playback is not being rewritten.

## Download execution changes

- The previous API34 job-rejection fallback was an unprotected application coroutine, despite its foreground-pool name. It could lose execution when Android killed the process. It is removed. Rejected jobs now fall back to unique persisted WorkManager work using the existing foreground data-sync Worker and network constraints. Native records retain fallback ownership; restore no longer mistakes a Worker-owned transfer for a missing user-initiated job. Older native records remain compatible. Android quotas/foreground restrictions and explicit force-stop remain external limitations, not magically bypassed.
- Both system jobs and Workers call the same owner-controlled finite retry loop. Retryable connection failures no longer rely on jobFinished(reschedule=true) and OS exponential backoff while the UI still looks active. Four retry delays (2/4/8/16 seconds maximum) are cancellable; the transfer's saved retry count also constrains retries across executions. Native notifications show retry context. User-requested OS stop pauses rather than automatically restarting against that request.
- A finished video previously awaited the whole subtitle preparation job, potentially many sequential batches of provider work. It now allows at most10 extra seconds for optional subtitles after the media completes, then cancels unfinished work and completes the video. Already saved tracks remain; an incomplete subtitle manifest is not falsely sealed as complete. Optional subtitle work still runs during the media transfer. Notifications and completed-byte UI distinguish finishing from active transfer. Synchronous OS storage/export/mux operations are not claimed universally interruptible.
- HLS segment calls now have a120s whole-call deadline, including dispatcher wait and intermittent reads. Manifest calls have90s deadlines. Existing60s socket read/connect/write timeouts and the low-progress response guard are retained. This does not impose a whole-movie duration limit on large direct files. Existing verified-prefix resume, source matching, validators and adaptive checkpoints remain intact.
- Test-only dependency seams let the production scheduler use an isolated store codec and injected HTTP client/subtitle loader. Production defaults still encrypt native records with PlaybackPrivateStorage; no signing or user credentials enter fixtures.

## Batch UI changes

Episode selection, source review and source choice use a full-height workspace with a fixed action area instead of small fixed-height modal lists. The lists take remaining height and scroll independently. The source screen adds ready/scanning/waiting/missing metric cards, settled-progress bar, direct season tabs, All/Ready/Needs-source episode filters, and clear pending/missing-source explanations. Pending episodes still block Queue; ready-only partial queueing remains explicit. In short landscape windows secondary controls compact rather than pushing the list and queue action offscreen. Each source choice still uses that episode's own link and retains per-episode/all-episode confirmation.

The show's active-download page gains a batch completion overview and separate Pause batch / Resume paused / Retry failed actions. Retrying failures does not restart completed episodes or silently resume intentionally paused ones. Existing downloads/data are preserved.

## Narrow validation plan (pending at source-edit time)

Ten selected classes: the seven build335 batch/queue/source/transfer classes plus:

- DownloadExecution336Test: in-owner retries, finite retry budget, cancellation during backoff, bounded optional-work completion (deterministic coroutine clock).
- DownloadStall336Test: real local no-response socket recovering through the production scheduler; a mid-body disconnect preserving/replaying the prefix and completing without duplicate bytes; an indefinitely suspended subtitle loader not holding media completion; persisted fallback ownership surviving store recreation. Isolated fixture-store encoding avoids AndroidKeystore emulation; production encryption is not changed or claimed retested by that fixture.
- BatchWorkspace336Test: rendered48-episode source review with scrolling and fixed Queue, pending Queue disabled, missing-source filter and explicit partial consent, short landscape layout. Screenshots are retained for visual inspection. Host rendering is not a physical-device/provider certification.

The signed release gate also checks package/version/pinned signer/ABI/ZIP and native ELF alignment. No broad historical suites or benchmarks are requested. Final results and any visual corrections will be recorded after observation.

## Actual results, observation and signed delivery

Final source `39aa1e7a554522572e8d756ab4fd1d06cbe923a3` passed all ten selected classes in run `48089897286`. The targeted gate completed at15:17:08Z according to Actions. Signed ARM64 assembly, pinned signer/package/version/ABI/ZIP/native-alignment checks and release publication then succeeded. Release: https://github.com/Bbbbbbbb349dj/AndroidForge/releases/tag/nuvio-player330-build336-apk

The no-response socket, mid-body disconnect, indefinitely suspended optional-subtitle loader, retry cancellation/budget, and fallback ownership fixtures passed through the specified production helpers/scheduler paths. These are host-JVM tests, not the exact user's provider/device. The four final rendered frames were reconstructed from the workflow's synthetic-image check output and actually inspected. Evidence is in `docs/qa/build336/`:

- `portrait-ready.png`:48 ready entries, scrollable source cards and reachable queue action.
- `portrait-waiting.png`:2 ready/46 waiting with disabled Queue and explicit pending explanation.
- `portrait-missing.png`:the single missing episode filtered in, with explicit47-ready-only consent.
- `landscape-ready.png`:source title for the first episode is visible, additional rows scroll, and queue/back remain reachable.

Observed/revisited defect: the first landscape render showed the list container but clipped the first source label below its header. We did not accept that as a finished redesign. Compact landscape now removes redundant progress/chip rows, keeps a Needs-source toggle, and uses shorter two-line episode/source cards. The UI assertion was strengthened to require the actual first source label to be displayed, not merely the list container. The corrected screenshot was revisited and the stronger test passed.

Preparation run `48087703916` was canceled before release while source controls were made collapsible. Run `48087903136` passed its focused gate but was canceled during assembly after the clipping observation; it published no APK. Only final run `48089897286` is the delivery verdict. Asset IDs/sizes/GitHub SHA256 digests are in `docs/releases/player336-delivery.json`; no independent local APK download/hash is claimed.

Remaining limits: no exact commercial provider session or physical-device background test was available. Android/OEM execution restrictions, explicit force-stop, synchronous disk/export/mux hangs, and cold-process continuation of every queued profile are not universally certified. Background renewals still require the saved account/profile guard. This release fixes the identified unprotected fallback, retry-backoff and optional-subtitle completion paths; it does not claim every possible source/device stall is impossible.
