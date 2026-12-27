# CloudStream host compatibility and v4 follow-up — 2026-12-28

Source-only changes on nuvio-170-rc. No authorization to build or publish an APK in this pass.

## Upstream comparison

Compared the official CloudStream Android host at pinned revision 3496e5f8d2ebae4c1b5bdf264782f58375c1eb06 (the embedded API AAR is 4.8.0-3496e5f).
- [APIRepository](https://github.com/recloudstream/cloudstream/blob/3496e5f8d2ebae4c1b5bdf264782f58375c1eb06/app/src/main/java/com/lagradost/cloudstream3/ui/APIRepository.kt): provider timeouts, opaque loadLinks payload.
- [RepoLinkGenerator](https://github.com/recloudstream/cloudstream/blob/3496e5f8d2ebae4c1b5bdf264782f58375c1eb06/app/src/main/java/com/lagradost/cloudstream3/ui/player/RepoLinkGenerator.kt): callback URL validation and incremental links.
- [PluginManager](https://github.com/recloudstream/cloudstream/blob/3496e5f8d2ebae4c1b5bdf264782f58375c1eb06/app/src/main/java/com/lagradost/cloudstream3/plugins/PluginManager.kt): read-only class loading, plugin ownership and registration lifecycle.
- [RequestsHelper](https://github.com/recloudstream/cloudstream/blob/3496e5f8d2ebae4c1b5bdf264782f58375c1eb06/app/src/main/java/com/lagradost/cloudstream3/network/RequestsHelper.kt): initialization signatures and default client.
- [CS3IPlayer](https://github.com/recloudstream/cloudstream/blob/3496e5f8d2ebae4c1b5bdf264782f58375c1eb06/app/src/main/java/com/lagradost/cloudstream3/ui/player/CS3IPlayer.kt): header precedence, default user agent and optional interceptor.

Confirmed source differences: earlier timeouts than official host; inconsistent group/stream IDs on direct provider routes; callback ordering/stale cache; global cancellation on playback start; differing default UA and referer precedence; plugin cleanup based on registry snapshots rather than owning path. Stable 1.68 shares several of those paths, so the symptoms are not necessarily caused by v4 design.

## Changes
- Use provider timeout hints with upstream bounds/default, consistent provider group key, scoped extraction requests, bounded live/cache reuse, late callback guard, reject blank URLs, preserve extraction error detail and avoid stale cross-profile writes.
- Registration/cleanup checks sourcePlugin ownership; support late registrations; keep upstream JVM request helper overloads with normal TLS validation. Do not bypass TLS, DRM or site authorization.
- Preserve explicit request headers (including cookies supplied by provider) and source URL, default UA matching host, keep adaptive HLS master, distinguish identical URLs with different request headers.
- Correct VLC error fallback condition and carry available playback position into Media3.
- Home search now pinned above scrolling content; collection sections selectable directly, no Movie/Series caption under Home and catalog posters. Library defaults to two folder columns and three title columns; pinned search/filter/shuffle; metadata year only. Details mobile play action circular, explicit source action and labeled shortcuts, remove repeated hero metadata and synchronous localized count retrieval.
- Added focused source mapping and request-header unit test cases. Existing preferences, libraries, downloads, release artifacts, signing, and build markers remain unchanged.

## Limits and next checks
No APK, Gradle compilation, workflow, emulator or device testing run. Static diff check only. Newer extensions may depend on APIs absent from embedded AAR. Full upstream optional video interceptor/shared HTTP client parity and cookies not explicitly returned by plugin are not proven or fully implemented. Need device reproduction using specific extension version/provider/title and sanitized exception stack/HTTP status, a fixture for callback concurrency, and signed build validation. No guarantee that every provider returns links or that playback has no issues. Source panel, decoded resolution, subtitles, downloads, local playback, resume, player transitions, Home/Library safe insets and exact visual fidelity require device checks. Current manual library preferences are respected; defaults affect unconfigured values.

Follow-up: group enabled collection shelves before provider catalogs, use physical status-bar/cutout inset fallbacks for Home and Library and put collection header above cover, remove type text from Home hero and search suggestions, bound cached HLS variant age to 60 seconds and coalesce rapid live callback revisions at 150 ms intervals. No device performance numbers are claimed.
