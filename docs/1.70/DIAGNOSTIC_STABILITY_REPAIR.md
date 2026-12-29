# Nuvio 1.70 (372) diagnostic stability repair

Base: ec743d72d5091ff8c3dd5473aa4a3229278fb6ff. Package and version unchanged.

Evidence: device export reported a 3.56s main-heartbeat age, 562 CloudStream starts in 9.1s, 43 HTTP 429 responses, Java heap near 512 MiB, and a subsequently confirmed OutOfMemoryError on DefaultDispatcher-worker-8 in normalizeLanguageCode -> toStreamItem -> fastCloudStreamSourcesToStreamItems -> progressive background HLS expansion.

## Changes
- Remove per-candidate detached HLS expansion and repeated whole-result emissions. Adaptive master URLs and extension-declared qualities remain; the active player's existing quality resolver/native rendition selection handles qualities on demand. This intentionally changes eager source-picker HLS rendition enrichment.
- Handle progressive snapshots on Default, throttle native callback publication, deduplicate on ingestion, and share absolute subtitle conversions within each snapshot where header/referer context matches. Relative subtitles remain source-specific. Pathological native callback results are capped at 512 links and 128 subtitles per route, with capacity diagnostics.
- Bound active provider/extraction/search/detail work. Use the existing last-waiter cancellation-aware SharedRequests coordinator, profile/generation/revision scoped request identities, and bounded link/snapshot caches. Coalesce search and details and avoid reinitialization storms following package validation/load failures.
- Preserve actual installed extension verification and disabled state. Canonicalize only unambiguous same-repository, same-internal-name IDs, not unrelated providers or removed plugins. Do not bypass compatibility/security checks.
- Limit CloudStream asynchronous and synchronous HTTP admission to 12 global and four per host; preserve active server embargo and Retry-After. Third-party independent clients and extension code that ignores cancellation remain outside full host control.
- Reduce TMDB fetch concurrency and cache churn while retaining bounded hash buckets and existing data.
- Reduce diagnostic HMAC allocations, identify cancellation and client origins, capture accurate incident heartbeat age and early heap pressure, and include actual Media3 HTTP response code when available.
- Keep existing preview package, 1.70 (372), ARM64, signing verification and existing persistent data schema. Isolated build-only workflow; no release publication.

## Verification and limits
Compilation and package/signing verification are performed by GitHub Actions. Regression test source is added but the requested build-only workflow does not execute device tests. Confirmed OOM/lag improvement, source compatibility, real decoded output quality, Media3/VLC fallback, subtitle rendering, and retained heap require on-device validation. A single captured stack or HTTP response exception does not prove every retained object or server-side failure. Missing/disabled and truly incompatible plugins must remain rejected. No claim of universal CloudStream extension compatibility.
