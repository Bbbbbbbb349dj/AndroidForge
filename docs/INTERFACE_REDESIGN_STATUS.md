# Modern / Original interface — implementation follow-up, build-only delivery

## Current instruction and scope

The latest user instruction supersedes the previous audit-before-packaging requirement: finish the remaining UI implementation, then build the APK **without further verification or tests**. The build workflow now requires implementation-ready source rather than fabricating a passed runtime audit. Compilation/signing/packaging are still necessary.

This document records implementation, not visual or end-to-end certification. Android/Compose shared primitives are intentionally reused; native OS permission prompts and external applications remain platform-owned, not custom replacement interfaces.

## Remaining-section implementation delivered in this follow-up

| Area previously flagged | Source implementation now integrated |
|---|---|
| Detail cast | Mode-dispatched portrait cast cards with rectangular artwork, left-aligned identity and multi-line roles; image caching, transition keys/scopes and person callbacks retained. |
| Detail trailers / production | Dedicated thumbnail/play/identity trailer composition; layered company/network identity tiles retain entity navigation and real logos. |
| Detail comments | Modern section context, review/author/source/metadata hierarchy, spoiler handling and matching loading cards; pagination, source links, review clicks and retry logic remain. |
| Horizontal episodes / navigator | Separate artwork, watched/availability/progress signals, synopsis expansion, download state, date/runtime/ratings; grouped navigator/search actions and semantic filter tags retain their real state/callbacks. |
| Library health / servers | Score/summary/progress and wrapping metric layout; server identity panels around real catalog shelves retain watched markers, pagination, retry and poster actions. |
| Profiles / PIN | Add-profile card matches Modern profile selection; identity editor has a distinct Modern group; PIN indicators/keypad use a separate layout while PIN verification, lockout and dialog state remain shared. |
| Collections / folders | Folder identity/source summary and persistent drag/edit/delete action lane; Modern editor sections, toggle rows and source cards retain the existing collection editor state machine. |
| Live TV / EPG / on demand / sports | Section tags, bounded channel controls, recent channels, guide timeline rows, live-program panels, counted filters, selection rows, VOD posters/episodes and sports event groups have selected-interface rendering. Existing EPG timing, expansion, favorites, channel/program callbacks and real data remain. |
| Settings categories / controls | Modern sidebar and enhanced-category tags, intro group, reorderable catalog controls and slider groups supplement the existing shared navigation/switch/choice/form system. |
| Custom settings / integrations | Mode-aware custom dialog host for icon, library-list, tracking and playback dialogs; dedicated subtitle-background preview/control layout and subtitle appearance preview. Dialog state and save/cancel handlers stay in the caller. |
| Extensions | Installed plugin identity/action groups and filter tags supplement repository, source, configuration and preference presentations; security/compatibility checks and pin/install/enable/configuration handlers remain. |
| Companion / player recommendations | Layered companion identity/chat/error compositions; recommendations use the shared Modern bottom-sheet host while retaining actual content/open/dismiss behavior and the Original implementation. |

There are 44 additional explicitly separated feature/control presentations in this follow-up, plus the shared custom-dialog host and server-shelf composition. No data repository, provider/extractor route, account operation, download scheduler or playback engine has been replaced by a separate Modern implementation.

## Original UI and stored data

Existing Original function bodies remain in place when introducing these render-only variants. The shared theme continues to publish the selected interface without keying/recreating the app navigation or playback tree. Restore Original persists only the device-local interface choice. Shared low-level platform controls keep their callbacks and business logic.

Glass Background and independent player themes are not moved or reset. No further preservation checks, persistence tests, rendered comparisons or process-restart tests were executed in this follow-up, as requested. Earlier preservation evidence is historical and does not certify these latest changes.

## Known verification limits and prior failures

The earlier audit-only run [46905859881](https://github.com/Bbbbbbbb349dj/AndroidForge/actions/runs/46905859881), on source `30ea539`, compiled shared Android main code but reported **11 failures across 300 host test entries**, including a Java-17/Android-36 Robolectric setup failure and subtitle download/startup/restoration/appearance-sync expectations. Those failures were not waived or fixed by this UI follow-up. Details remain in `INTERFACE_HOST_AUDIT_RESULT.json`.

**No new tests, full screen-by-screen audit, emulator/physical-device installation or live playback/provider/account verification are claimed.** The historical inventories in `INTERFACE_SOURCE_AUDIT.md` / `.json`, the earlier audit plan and runtime checklist describe the earlier checkpoint; they are not final-source acceptance reports.

Adaptive anime behavior, actual resize rendering, decoded-quality labels and complete embedded CloudStream parity remain unverified on a real device. The mpv playback route still does not execute the legacy adaptive shader preparation API. Do not claim lag-free Moto G85 playback or upstream feature parity.

## APK packaging

Target: **1.29 / code 290**, **com.nuvio.enhanced**, full **ARM64**, existing persistent release signing identity. Build-only workflow executes assembly/signing and uploads the APK/checksum/source metadata. Optional tests and device verification are not run. It does not overwrite the published 1.28 release.

Build result: **SUCCESS**, [build-only run 46911001312](https://github.com/Bbbbbbbb349dj/AndroidForge/actions/runs/46911001312), implementation source `4c65692babdda764279fc7535eaf8534302c1cf9`.

- [Signed APK artifact](https://github.com/Bbbbbbbb349dj/AndroidForge/actions/runs/46911001312/artifacts/15624420876) — download the ZIP and extract the APK.
- [Optional 20 MiB transport parts](https://github.com/Bbbbbbbb349dj/AndroidForge/actions/runs/46911001312/artifacts/15624291252) — includes reassembly instructions; parts are not individually installable.
- APK size: **107,824,602 bytes**.
- SHA-256: `ee552f7c3afa0650cd9498749d3285bfa3af04922e5bc1af086e15fa9619b5dc`.
- Optional tests/audit/device verification: **not run** for this implementation follow-up, as requested. All separate audit/test jobs were skipped.
- The earlier 11 host-test failures remain unresolved. Successful compilation/packaging does not establish functional, visual or device acceptance.

Machine-readable build metadata: `INTERFACE_APK_BUILD.json`. These are Actions artifacts (30-day retention), not a replacement of the published 1.28 release.
