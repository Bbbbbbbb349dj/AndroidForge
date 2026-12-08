# Adaptive direct-download compatibility

## Motivation and observed code gaps

The former progressive adapter always began with `Range: bytes=0-0`, refused
non-successful probes, and then allowed the cache adapter to manufacture bounded
ranges even when only one CloudStream worker was used. A server accepting normal
GETs but rejecting Range could therefore work in Chrome and fail in this app.
The old client had no execution-local jar for redirect/session response cookies.
Parallel failures were surfaced without trying a single worker.

These are code findings, not proof that every reported URL has the same cause.
A fresh-profile CI Chrome does not share the phone's browser cookies, network,
IP reputation, service workers, TLS fingerprint or download history.

## Sources studied

- Chromium revision `cf03d4c219d06e19f6d198b9075a0ae0fd0ef7ee`:
  - `components/download/internal/common/download_utils.cc`, particularly
    `CreateResourceRequest`, `AppendExtraHeaders` and range-header construction.
  - `components/download/public/common/download_url_parameters.h`, including
    credentials mode, referrer, range and cross-origin redirect parameters.
  - `components/download/internal/common/parallel_download_utils.cc`, including
    delayed/feature-configured parallelism, missing slices and preceding-neighbor
    recovery. Chromium does not apply a mandatory fixed three-range strategy to
    every download. A fresh ordinary request is not a mandatory range probe.
- Pinned CloudStream `90b6d99b5361e56d15506e5fb94200c850a6cf49`, vendored in
  `third_party/cloudstream-downloader/upstream/DownloadManager.kt`:
  `streamLazy` uses HEAD/range detection; lazy 10 MiB chunks and the ordered worker
  writer are compiled through the attributed fork. Upstream's raw-URL logging,
  disabled TLS validation and unsafe range handling are **not** copied.
- Media3 `OkHttpDataSource` request adapter: a finite DataSpec length can generate
  a Range header even at offset zero. One worker is not itself a no-Range GET.
  Media3 remains an HTTP/cache adapter, not the requested download manager.

## Adaptive behavior

1. Probe an exact partial response, validating actual 206/Content-Range instead
   of trusting `Accept-Ranges`. A failed probe (including 403/416) falls back to
   ordinary GET. A 429/503 is not bypassed with another immediate request.
2. In plain mode, remove any adapter-generated zero-offset Range/If-Range.
   Never remove a nonzero Range and let an adapter silently replay saved bytes.
3. Use parallel CloudStream ranges only for a sufficiently large known file with
   actual range support. Validators strengthen identity checks when available but
   are not mandatory for parallelism or downloading. Missing-validator
   same-URL/known-size transfers and resume remain best effort.
4. If extra workers fail (403/416/429, resets, timeouts, ignored ranges), stop/join
   siblings, sync the contiguous sink prefix, then use one open-ended stream.
   Retain ahead-of-prefix cache spans. Record the downgraded strategy in the
   existing journal so retries do not repeatedly hammer the server in parallel.
5. Also try actual plain GET if a small-file probe works but its real range
   request is rejected, provided no bytes have yet been committed/cached.
6. Honor Retry-After delta seconds or HTTP dates; persist queue cooldowns. A
   cancellable per-file cooldown does not hold any global network/queue mutex.
7. Let existing source renewal handle final access failures. A 403 is not proof
   of range failure or permission to invent/steal browser credentials. A 416 is
   not proof of file completion. Changed content, wrong offsets and ranges
   ignored during resume retain the partial and refuse byte concatenation.

If a server stops supporting ranges after a prefix is saved, a no-Range append
would corrupt the file. This implementation does not silently do that, discard
the prefix, or reread the entire saved prefix. That is a real protocol limitation,
not an optional-header restriction. There is no costly saved-media hashing step.

## Credentials, redirects and diagnostics

- Preserve source User-Agent, Referer, Origin and other supplied source headers.
- Seed an execution-local cookie jar from explicitly supplied source cookies;
  apply host/path/expiry/Secure rules to cookies received through redirects.
  Remove the unscoped raw Cookie header before OkHttp's bridge. Do not write
  response cookies to disk or import any Chrome/user browser profile.
- Keep OkHttp's authorization stripping on cross-origin redirects and TLS checks.
- In-memory `DownloadHTTP` diagnostics record method, numeric ranges, status,
  protocol, header latency, length, coarse MIME category, redirect and credential
  *presence*, strategy, downgrade offset and exception *class*. No arbitrary
  header names/values, hosts, paths, query strings, cookies, validators, response
  bodies or exception messages are logged by these diagnostics.
- Downloads have independent cancellation/idle guards and per-file locks, not
  playback admission locks. Regression tests exercise an active fast download
  while another is stalled.

## Validation and privacy

`CloudStreamBrowserCompatibilityTest` invokes the production backend with
controlled real local HTTP sockets; these are regression fixtures, not evidence
that the user's remote URL works.

`CloudStreamRealSourceTest` invokes the same integrated backend against an opt-in
encrypted upstream URL, once with actual no-Range GET and once adaptively. It
stops at roughly 4 MiB of contiguous output/60 seconds per mode, retaining no
payload afterward. Parallel prefetch/cache buffers and Chrome progress-event
granularity can overshoot the stop threshold; it is not a hard wire-byte quota.
The adaptive sample is then resumed from its saved offset with the same backend.
`qa/browser_download_sample.py` navigates actual fresh-profile headless Chrome to
the exact supplied URL, collects sanitized CDP metadata, and cancels a bounded
sample. It records actual wire credential *presence* without storing values.

The source-probe CI job receives only an encrypted envelope through its mailbox,
never a plaintext URL in workflow inputs/checks. No HAR, screenshot, trace, raw
browser/test logs, persistent profile, emulator or browser preview is published.
Only sanitized protocol/result metadata is retained. Test logs are captured in
runner memory because exceptions can contain URLs; runner sample/profile data
and the decryption key are removed. The workflow must not cache private test
outputs: only Gradle dependency caches are reusable.

Passing a bounded network sample does not certify complete-file playback,
Android lifecycle recovery or the user's existing Chrome session.
