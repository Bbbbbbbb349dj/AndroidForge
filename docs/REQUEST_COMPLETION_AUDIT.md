# Request completion audit — current v1.28 source

Audited source: `8d664e6` on `arena/3ce57ebf-androidforge`.
Method: targeted source/control-flow inspection, comparison with delivered v1.27 source (`ba7865a`), and inspection of the existing failed build's compiler diagnostics. No additional tests, emulator sessions, or APK builds were launched for this audit. This is not a whole-repository line-by-line certification.

## Overall result: NOT complete

| Requirement | Source state | Remaining gap |
|---|---|---|
| Actual CloudStream player built into Nuvio | Real upstream CS3IPlayer and supporting decoder/extractor/preview/live source is included; selectable built-in engine; no external app shortcut | Corrected source has not successfully built. It uses Nuvio UI, not all original CloudStream player screens |
| All exact CloudStream functionality | **Incomplete** | Original GeneratorPlayer/FullScreenPlayer UI and settings/gesture flows are not integrated. The Nuvio adapter also lacks advanced bridges such as AutoSyncPlayerController, chapter/media-info extraction, audio-delay/amplification support and direct CS engine quality overrides. Do not claim full parity |
| Playback errors/buffering on the supplied Dune remux URL | Read timeout/rebuffer budget increased; same-source retry and BUFFERING/OPENING watchdog added; same-MIME recovery corrected | User URL has not been reproduced, actual codecs/network throughput are not measured, and Moto G85 playback is unverified. Timeout and buffering changes cannot establish that playback is fixed |
| Internet subtitle search/loading | Built-in Cinemeta title lookup and OpenSubtitles v3 request, no installed subtitle addon/TMDB key required for title search; hash lookup no longer blocks initial ID lookup; Android selection fetches header-aware validated local subtitle file | Live third-party services are not tested here. Unsupported/non-IMDb IDs still need title search. Automatic-selection paths do not all use the new manual-selection local-download path |
| English-only subtitles | English filter in addon parsing, visible player tracks/results, offline preparation and cache reads; selected subtitle cache rejects known non-English input | No runtime verification. Unknown/unlabelled embedded languages are intentionally excluded rather than guessed. Existing foreign-language files are not deleted. Not a certification of every external/native player path |
| Downloads must not return to zero | Progressive transfer preserves partial bytes on missing validators, ignored Range and HTTP 416; fallback byte-compares prefix before appending; bounded retries | Prefix replay costs bandwidth/time when server cannot resume. Changed resources stop safely rather than completing. Unknown-length progressive responses are still rejected; HLS advanced variants retain earlier limitations. No phone/network interruption verification |
| Bottom-row customization/reordering in actual layouts | Modern/legacy/fold rows read saved layout; three-dot customization entry; fixed centered row, no bottom-row scrolling | Full action parity across layouts is incomplete: legacy builds a subset of action IDs and fold's action builder has no Quality action. Settings entries for unavailable actions can therefore have no effect in that layout. No landscape interaction verification |
| APK in one direct run, no verification pass | One direct APK attempt was launched with host regressions and emulator installation skipped | Run `46466711014` failed compilation. Four reported compatibility errors were corrected in `8d664e6`; no new build has run, and no v1.28 APK exists |

## Existing settings/features preservation

- Compared with v1.27: this follow-up does not modify the Glass Background implementation, stored background preferences, or independent player-theme implementations.
- PiP default remains false and Chapters default remains true in NuvioEnhancedSettingsRepository. Existing built-in VLC remains present.
- The original PlayerSeekBar remains used by legacy ProgressControls; no seekbar redesign in this follow-up.
- No user-data migration or preference reset was introduced.
- These statements are source-diff findings, not end-to-end verification of all older feature requirements (library, provider browser, search, backups, downloads navigation, etc.).

## Build evidence

- Direct build: https://github.com/Bbbbbbbb349dj/AndroidForge/actions/runs/46466711014
- Failed source: `5ad5aab`; compileAndroidMain failed on four reported integration compatibility errors.
- Corrections: `8d664e6` switches subtitle renderer reset to its public Media3 1.8 signature and uses stable Media3 DRM UUID constants.
- No assertion that these are the only remaining build/runtime problems. Assembly, signing and publication did not complete.
- The previously delivered v1.27 APK does **not** contain this follow-up work.

## Must finish before calling the request fulfilled

1. Complete the requested upstream player feature/UI integration, or obtain an explicit narrower scope agreement. Engine embedding alone is not all CloudStream functionality.
2. Make supported toolbar actions/availability consistent across every layout, including fold Quality and the legacy subset.
3. Finish the remaining subtitle attachment/preference paths and download compatibility gaps identified above.
4. Produce a successfully assembled and signed new APK. Another attempt requires resolving the user's one-run restriction; do not silently start repeated builds.
5. Distinguish optional verification (currently declined) from proven device/provider behaviour. Do not report Dune playback, subtitle service availability or physical-device fixes as verified without evidence.
