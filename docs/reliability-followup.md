# Follow-up after v1.27 device failure report

The previous signing/install/test gates did not establish real provider playback or phone UI correctness.

## Changes

- Legacy and fold bottom rows now use the persisted toolbar layout, not a hardcoded action order. Settings expose customization in legacy mode; every row's three-dot menu offers button/order customization. The bottom row still does not scroll.
- English-only addon parsing, internet-search results, visible embedded tracks, and offline subtitle preparation. No automatic fallback to a non-English embedded track. Existing foreign-language cache files are not automatically deleted but are excluded from returned cache manifests.
- Built-in OpenSubtitles v3 request for IMDb IDs and Cinemeta title lookup (no installed addon or TMDB API key required). These are third-party network services, not guaranteed offline functionality or guaranteed live provider availability. A four-second video-hash budget is applied only after ID lookup found no subtitles.
- Subtitle controls moved into a bounded phone-friendly scrollable overlay; title search stays at the top. Selected online subtitles are fetched with request headers, validated as cue text, and attached locally on Android rather than passing a headerless URL to the native player. Download/validation failures are surfaced.
- Progressive download retries no longer truncate a partial file on missing validators, ignored Range responses, or HTTP 416. Without a validated 206 response, the existing prefix is byte-compared against the full response before appending unseen bytes. This may re-download the prefix but retains verified progress; changed resources stop with an actionable error. Bounded retry count is no longer reset by every successful chunk.
- Playback read timeout raised to 45 seconds; rebuffer budget raised to five seconds. The watchdog includes BUFFERING/OPENING, allows at least 60 seconds with neither buffer nor position progress, retries the same source once, and only then offers an error/uses the existing opt-in automatic-source fallback gates. Same-MIME network-probe recovery now actually prepares playback instead of silently clearing the error.

## CloudStream scope — explicitly incomplete

The real upstream player is NOT embedded, and full CloudStream feature parity is NOT implemented. Settings provide a clearly labelled external CloudStream option requiring its separately installed app (stable or prerelease). It targets upstream's exported `DownloadedPlayerActivity`, using the documented `links` / `subs` JSON extras to forward request headers, English subtitles, and resume position. The external app owns its UI and functionality. This is not an ExoPlayer rename and does not fulfill the request for all CloudStream features integrated in-process.

Protocol reference inspected via GitHub API:
- `recloudstream/cloudstream/app/src/main/java/com/lagradost/cloudstream3/actions/temp/CloudStreamPackage.kt`
- `.../ui/player/OfflinePlaybackHelper.kt`
- `.../ui/player/DownloadedPlayerActivity.kt`
- `app/src/main/AndroidManifest.xml`

The upstream license is GPLv3; no upstream player implementation has been copied into this change.

## Validation limits

The user's Dune MKV URL has not been reproduced in this sandbox. The filename suggests a Blu-ray remux with DTS-HD/TrueHD, but its actual codecs, bitrate, HTTP behaviour and device decoder support have not been measured. This environment's outbound allowlist excludes the media host and subtitle/title services. Do not infer success from compilation. Physical Moto G85 playback, third-party service availability, external CloudStream launch and phone landscape screenshots remain unverified.
