# App reliability audit and source delivery

## Scope and honesty

This is a targeted, cross-feature reliability repair, **not a completed every-line audit or production certification**. The inventory taken during this work counted 1,862 production Kotlin/Java/Rust/XML/Kotlin-script files (404,180 lines), and 377 test files (53,012 lines). Those counts are an inventory, not a coverage measurement. Selected critical paths were read and a broader pattern scan was used to identify candidates; a scan cannot prove a program correct.

The source ZIP contains the complete checked-out project, not just patch files. Existing fork features are retained: Downloads/Unlimited, VLC/MPV/Exo choices, CloudStream support, library categories, profiles, subtitle caching, independent player themes, PiP and chapter options. Glass Background has not been redesigned or reset. Historical support/reconstruction scripts are included as source history; **do not apply their patch chain again to this already-modified tree**.

## Changes and where to find them

| Area | Concrete change | Where in the app |
| --- | --- | --- |
| Seekbar | Original Nuvio timeline styling restored; drag commits its own latest value rather than relying on delayed parent recomposition. | Video player, modern and legacy layouts |
| Seeking | Cumulative skip actions use absolute targets; temporary optimistic position waits for acknowledgment, with a five-second escape timeout; source changes clear pending seek state. | Player timeline and skip gestures/buttons |
| Actions | Fixed centered Sources/Audio/Quality row; three-dot menu for every extra action. No horizontal action-row scrolling in modern, legacy or fold controls. | Player bottom controls → ⋮ |
| Backup switching | Fallback now respects the explicit opt-in and auto-selection identity; manual/local playback is not silently replaced. Decoder failure tries engine recovery before another source. Stall monitoring resets per source/engine, ignores seeks/paused/opening states and allows at least 30 seconds. | Player; Settings → Playback → Stream selection |
| Settings visibility | Enhanced Settings opens with All rather than New/Core; all category chips wrap visibly. Tablet About entries are restored. | Settings → Nuvio Enhanced; tablet Settings → About |
| Download repeat/resume | Repeated movie/episode downloads keep running tasks and completed files; matching paused/failed URLs resume the original task/file. Stale attempt callbacks are ignored; scheduling/startup errors cannot stop the rest of the queue. Missing Android jobs are scheduled again on enqueue. | Stream Download action; Downloads |
| Back arrow | Independent persisted left/right corner preference; default left. | Settings → Playback → Player → **Back arrow on the right** |
| Local files | MIME/header sniffing moved off the main thread; engine waits for local preparation; remote startup does not add a network probe. | Open a local/downloaded video |
| CloudStream | Safer encoded header-suffix parsing, case-insensitive header precedence, preserved signed URLs, more specific stream-type detection. Same-count link/header/subtitle refreshes are published. Parent coroutine cancellation is not treated as provider success. | CloudStream sources, including plugins using the StreamPlay API path |
| Library | Already-acknowledged delta events cannot delete or resurrect current items when a server response overlaps the saved cursor. Pending local edits remain protected. | Library synchronization |
| Home | Only uncached catalog requests are fetched on non-forced loads. Collection hero cancellation propagates, obsolete results are guarded, and disabling all collection sources cancels the pending fallback job. | Home catalog rows and collection hero fallback |
| External subtitles | Unique cache filenames prevent identically labelled tracks overwriting one another. New launches no longer delete files an external player may still be reading. Local content URIs are accepted; copies have a 20 MiB limit and HTTP calls a 30-second timeout. Caller cancellation is propagated. | Open in external player with subtitle forwarding |
| Settings navigation | Restored tablet category names resolve safely instead of crashing on an unknown/renamed enum value. Navigation tests now match the fork’s current Appearance/General hierarchy. | Settings on tablets or restored activity state |
| Source build | Optional local.properties input is left unset when the file is absent, instead of configuring a missing Gradle input file. | Clean checkout/CI, not a visible setting |
| Validation | Source-only workflow compiles actual checked-out code and runs an expanded focused suite. It does not reconstruct historical code or assemble/publish a signed APK. | Developer workflow |

## Review record

| Subsystem | Work performed | Limits |
| --- | --- | --- |
| Player | Reviewed seek timeline ownership, action placement, playback actions/gestures, source reset, Android media item and engine initialization; added regressions. | Actual Exo/VLC/MPV playback, drag feel and hardware decoding still need device acceptance. |
| CloudStream/extensions | Reviewed adapter/header handling, format detection, live-link publication and Android loadLinks cancellation; added synthetic provider regressions. | No live StreamPlay installation/provider session was exercised. Synthetic compatibility is not a promise every extension works. |
| Startup/navigation | Inspected Android application initialization, app route dispatch and deep-link parsing; included existing navigation/deep-link tests. | No complete UI navigation crawl or cold-start timing benchmark. |
| Home/network | Read cache request and collection-hero paths; repaired redundant fetching and obsolete hero result hazards. | No exhaustive catalog/provider/network-fault matrix. |
| Downloads | Inspected batch queuing, transfer worker/service and HTTP resume/validation paths; included existing queue/index and host transfer tests. | Separate-audio HLS, live HLS and discontinuities remain explicitly unsupported for verified offline files. No physical storage-provider/reboot/long-download test. |
| Library | Read delta/snapshot reconciliation and storage codec; added stale replay regressions and selected category/sort/state tests. | No multi-device live-account synchronization test. |
| Settings/profile | Read persistence and profile selection/PIN-cache paths; retained independent preferences and included selected settings/profile-routing tests. | No full account, biometric, secure-keystore failure or profile migration acceptance run. |
| Subtitle handling | Read external forwarding/cache and attached-font parser; repaired cache collisions/cancellation/content-URI handling. | Attached-font parsing has not received a complete hostile-input/fuzzing audit; cache files are Android cache, not permanent storage. |
| Native/iOS/desktop | Preserved source and bundled dependencies. | Not compiled or runtime-validated in this task. |

## Outstanding acceptance before a production claim

1. Install a newly built APK on the target Moto G85/Android 16 and verify cold/warm startup, Settings and all top-level tabs.
2. Exercise Exo, VLC and MPV separately: MP4/MKV/WebM; file and content URIs; long files; resume; repeated forward/back skips; drag/tap seeks; EOF; source switches during seek; unavailable/non-seekable media.
3. Check both layouts, portrait/landscape, RTL, narrow widths, back-arrow settings after restart, and the centered action row with many optional actions enabled.
4. Install/update real CloudStream plugins including StreamPlay; resolve real links, refresh expiring headers/URLs, switch quality/audio and check subtitles. Remote availability and codecs are outside source-only guarantees.
5. Test library replay/overlap with an actual backend, offline edits, multiple profiles, process death, download cancellation/resume and storage permission loss.
6. Run extended security/resource-exhaustion review and fuzzing (particularly media/attachment parsers, HLS payloads and third-party extensions), the unrestricted test suite after obsolete upstream tests are repaired, and performance profiling on hardware.

Observed build and test outcomes belong in `PLAYER_REPAIR_VALIDATION.md`. Historical v1.25 release success is not evidence that this modified source was tested.
