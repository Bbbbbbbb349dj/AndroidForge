# Build337: random download stall investigation

## Report and limits

The user reports an arbitrary stopped percentage in all scenarios, not just background/resume. The exact physical-device/provider stall has **not** been reproduced. The earlier bounded real-source HTTP probes are documented in `SOURCE_SAMPLE_DIAGNOSTICS.md`; they do not certify the Android engine.

## Concrete engine issue

Before this change, `downloadHttpClient` cloned `SharedOkHttpClient.base`, inheriting playback's context, cache/single-flight, server-backoff and admission interceptors. Download requests without an explicit media context are classified by URL path. Opaque Worker URLs and ordinary video paths become `BACKGROUND`.

`MediaRequestScheduler.acquire` waits synchronously in a monitor loop before proceeding to network I/O. Background requests cannot enter during playback startup and only two background responses can hold admission simultaneously. A lease spans the response body. Socket read/connect timeouts do not bound this admission wait. The inherited client also enrolled transfers in playback-wide network-change cancellation. This is a demonstrable stall/starvation path, **not proof that it caused the user's particular incident**. Existing HTTP concurrency checks mostly demonstrated eventual completion, not simultaneous independent admission.

## Changes

- Create the download client independently, retaining the configured DNS provider, download-specific socket settings, redirects, dispatcher and existing low-throughput protection. Playback's client/scheduler are untouched. This deliberately removes playback response caching/backoff/single-flight from downloads as well as admission; download retry ownership remains in the transfer scheduler.
- Add an application-level 90-second inactivity guard spanning pre-header waits and body reads. A daemon timer cancels the request on inactivity. Actual body bytes reset the timer; a healthy large direct file has no total-duration cap. Existing 60-second socket and 3-minute low-throughput checks remain. Guard tasks end on EOF, body close and errors.
- Feed transfer activity through the platform observer into common download state. Rows display connecting, finite retry and saved-prefix verification phases. Prefix verification reports checked bytes without pretending the saved file is growing.
- Preserve validated range resume, byte-for-byte replay for validatorless sources, source renewal constraints, explicit restart requirements and partial data.

## Focused validation gate

`DownloadNetwork337Test` uses the production transfer/scheduler and local MockWebServer fixtures:

1. An opaque URL completes while playback startup prevents background admission.
2. An episode completes with both playback background leases occupied.
3. A pre-header interceptor wait is interrupted by the independent inactivity timer.
4. A stalled body is cancelled and retried by `executeUntilSettled`, producing exact expected output.
5. Forced interruptions at three saved-byte offsets recover to exact expected output, without duplicate bytes.
6. Validatorless replay emits checked-byte activity and preserves the saved progress floor.

These join the ten existing focused classes, including recovery and rendered batch portrait/landscape checks. Validation passed in release run `48104458228` at source `b30dc399b89fa106c3da82add350efbbf2c3860c`. The focused test step succeeded, followed by signed APK assembly and release publication. All four rendered UI frames were retrieved through check-run records and visually inspected: portrait ready/waiting/missing and landscape ready. Fixed bottom actions and first source text remain visible; pending queue gating and explicit ready-only consent remain intact. No changes to the batch layout were needed in this release. The test artifact was uploaded, but a workspace download was blocked by the artifact host restriction; the eleven explicitly selected classes and successful CI step are the validation evidence, not a locally parsed XML count.

## Remaining limits

No full-length internet movie, physical-device lifecycle or OEM persistence certification. Cancellation cannot forcibly interrupt every platform DNS resolver, storage provider, disk sync or native mux operation. Persisted WorkManager ownership reconciliation, cold-process queue behavior and all optional metadata providers are not newly certified here. Finite retries may still require a manual retry/source reselection. The request guard bounds network inactivity, not every possible app or OS hang.

## Delivered APK

- Build337 / v1.36, same pinned Player330 package and signing identity.
- [Release](https://github.com/Bbbbbbbb349dj/AndroidForge/releases/tag/nuvio-player330-build337-apk)
- [APK](https://github.com/Bbbbbbbb349dj/AndroidForge/releases/download/nuvio-player330-build337-apk/Nuvio-Player330-v1.36-full-arm64-v8a-release.apk)
- 103,609,774 bytes; GitHub API SHA256 `305b79ecb9aa239aac91cac8d5c14f0d7a78f7bfa9cce591e487179e4a9ff445`.
- Full metadata: `docs/releases/player337-delivery.json`. API digests were not independently recomputed by downloading the large release assets here.
- Install over Player330 without uninstalling; do not clear data.
