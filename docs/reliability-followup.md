> Current playback-overhaul status: the separate CloudStream player engine was
> removed in commit99d704d. Provider/extension/subtitle discovery and retained
> subtitle-parser/style utilities remain. The engine-integration descriptions
> below are historical, not the current architecture. GPL notices are retained
> for code still present. See IMPLEMENTATION_STATUS.md and ARCHITECTURE_AUDIT.md.

# Follow-up after v1.27 device failure report

The previous signing/install/test gates did not establish real provider playback or phone UI correctness.

## Changes

- Legacy and fold bottom rows now use the persisted toolbar layout, not a hardcoded action order. Settings expose customization in legacy mode; every row's three-dot menu offers button/order customization. The bottom row still does not scroll.
- English-only addon parsing, internet-search results, visible embedded tracks, and offline subtitle preparation. No automatic fallback to a non-English embedded track. Existing foreign-language cache files are not automatically deleted but are excluded from returned cache manifests.
- Built-in OpenSubtitles v3 request for IMDb IDs and Cinemeta title lookup (no installed addon or TMDB API key required). These are third-party network services, not guaranteed offline functionality or guaranteed live provider availability. A four-second video-hash budget is applied only after ID lookup found no subtitles.
- Subtitle controls moved into a bounded phone-friendly scrollable overlay; title search stays at the top. Selected online subtitles are fetched with request headers, validated as cue text, and attached locally on Android rather than passing a headerless URL to the native player. Download/validation failures are surfaced.
- Progressive download retries no longer truncate a partial file on missing validators, ignored Range responses, or HTTP 416. Without a validated 206 response, the existing prefix is byte-compared against the full response before appending unseen bytes. This may re-download the prefix but retains verified progress; changed resources stop with an actionable error. Bounded retry count is no longer reset by every successful chunk.
- Playback read timeout raised to 45 seconds; rebuffer budget raised to five seconds. The watchdog includes BUFFERING/OPENING, allows at least 60 seconds with neither buffer nor position progress, retries the same source once, and only then offers an error/uses the existing opt-in automatic-source fallback gates. Same-MIME network-probe recovery now actually prepares playback instead of silently clearing the error.

## CloudStream embedding follow-up

The rejected external-player option has been removed. The full distribution now compiles upstream CS3IPlayer plus its decoder, preview/live helpers, and Media3 1.8-compatible recursive Matroska extractor into the APK. Settings select Nuvio or CloudStream without a separate app. See `third_party/cloudstream-player/README.md` for exact pinned revisions, license, host adaptations and limitations.

This is the real upstream engine under Nuvio controls, **not all of CloudStream's original player screens/settings or complete feature parity**. That expanded request remains incomplete. No claim of physical-device/provider verification is made.

## Validation limits

The user's Dune MKV URL has not been reproduced in this sandbox. The filename suggests a Blu-ray remux with DTS-HD/TrueHD, but its actual codecs, bitrate, HTTP behaviour and device decoder support have not been measured. This environment's outbound allowlist excludes the media host and subtitle/title services. Do not infer success from compilation. Physical Moto G85 playback, third-party service availability, external CloudStream launch and phone landscape screenshots remain unverified.
