# Modern / Original interface — v1.29

## Delivery model

The Modern presentation is integrated across the Android application's destination families. It is not a second application, and it does not replace content repositories, provider/extractor integration, account storage, downloads, watching history or playback engines. Modern is the default when no interface choice has been saved. An explicit Original selection is retained.

**Settings → Appearance → Interface Style** provides **Modern UI**, **Original UI**, and **Restore Original UI**. Selection is device-local and persists across restarts. It is excluded from cloud theme sync. Unknown stored style identifiers recover to Original.

The user requested a build-only delivery: optional unit/regression tests, emulator installation, screenshot comparisons and physical-device verification are not run for this APK. Compilation and packaging remain required. Build results are recorded below after completion; this document must not be taken as evidence of device certification.

## Presentation architecture

- `ModernDesign.kt`: cinematic day/night surface system, typography, shared headers, navigation, panels, media rows, empty states, dimensions and modal geometry.
- `ModernLayouts.kt`: section hierarchy, semantic choice rows, filter tags, compact headers, control groups and a lightweight canvas gradient.
- `NuvioTheme`: publishes the interface composition local, chooses Modern or Original tokens/type/shapes, and respects independent saved accent/theme settings. Modern supports system font scaling; Original retains its former scale behavior. AMOLED black remains available.
- `NuvioScreen`: separate Modern adaptive canvas/list composition and retained Original implementation. Tablet page insets keep settings/form content bounded rather than stretching it edge to edge.
- Feature presentation functions dispatch to explicitly separated Modern and Original implementations. Feature state, callbacks, list state and navigation remain shared. The navigation/player tree is not keyed on interface style.
- `ModernPlayerChrome.kt`: readable cinematic menu surfaces independent of application day mode, using the independent player-theme accent. No decoded-frame capture or universal blur is introduced.

## Destination coverage

| Family | Modern presentation |
|---|---|
| Home / popular / trending / provider catalogs | Editorial discovery header; poster-plus-identity hero composition; refreshed shelves, section hierarchy, grid captions and poster surfaces; existing hero/trailer/provider preferences remain. |
| Search / Discover / results / autocomplete | New query context, recent-search media rows, labeled dropdown filters, poster grids, headers, shared layered empty/error/offline surfaces. Existing all-enabled search routing and suggestion actions remain. |
| Catalogs / folders / collection management | Separate catalog header and tiles, layered source-picker panels, semantic choice rows, collection identity headings and retained edit/delete/reorder actions. |
| Movie / series details | Separate mobile and tablet poster/identity hero compositions; new section hierarchy, metadata fact layout and episode list presentation; cast, trailers, comments, ratings, batches and callbacks retained. |
| Person details / entity browsing | Editorial identity composition and sidebar, Modern headers, grid/poster family and adaptive page surfaces. Shared transition identity remains intact. |
| Player controls | New central transport button and metadata header; original seekbar, centered main bottom actions and three-dot extras remain. Existing independent player themes, PiP/chapter preferences and Glass Background are not reset. |
| Player menus | Separate adaptive side panel and cinematic overlay scaffold; new quality/audio/subtitle choices, language/count rows, subtitle-style control groups, episode/chapter cards and source cards. Subtitle cache/autosync/provenance and warnings retained. |
| Downloads / queue / local files | Collection summary, media-row layout with live transfer/footer slots, dedicated queue header/rows, local movie and series compositions. Progress, selection, pause/delete/play and Unlimited concurrency logic are unchanged. |
| Library / watchlist / categories / cloud / server | Collection overview, list-management cards, new cloud item/file choices, shared server poster shelves, labeled filters and semantic category tags. Calendar has a separate heading/navigation toolbar above its date grid. |
| History / Continue Watching | Card, Wide and Poster display choices use the Modern artwork/identity/progress composition, retaining individual sizing, privacy preferences and resume/long-press actions. |
| Settings / account / integrations / plugins / insights | New navigation/action rows, toggle choices, chip groups, section hierarchy, grouped panels, fields, menus, dialogs and sheets are shared across every settings page; real-data/profile/provider controls remain. |
| Addons / CloudStream extensions | Separate installed-addon composition; repository/extension cards separate identity, status, metadata, descriptions, errors and actions; live installed/disabled/available summary; extension settings/source/preferences use layered cards. Security/compatibility gates and existing actions are retained. |
| Sign in / sign up / device link | Dedicated phone and large-window layouts, bounded form panels, secure-field palette, headings and action treatments. Authentication state/IME/device-link callbacks remain shared. |
| Profiles / profile editing / PIN | New avatar/identity cards and semantic option rows with existing PIN/edit/selection coordinates and storage behavior. |
| Live TV / guide | New channel grid/list cards, labeled filter tags and shared page/modal hierarchy; favorites, EPG and playback callbacks remain. |
| Watch Party / companion | Bounded layered party canvas, shared headers/forms/media surfaces, existing room/chat behavior retained. |
| What's New / licenses / secondary pages | Modern page/header/panel/typography system and bundled v1.29 notes. |
| Navigation / loading / empty / error / offline | Separate phone navigation and tablet top-bar presentation; Modern action menus, dialogs/sheets, lightweight ring loading cue and real-message empty/error/offline compositions. |

The implementation deliberately shares design primitives across destinations rather than duplicating repositories or rewriting every standard low-level control. The destination source inventory and separate presentation-component inventory are in `MODERN_UI_COVERAGE.json`.

## Original preservation

Published pre-redesign reference: `850b366`, retained in branch history through preservation commit `4b8cf41` and history merge `7ea6b81`. `ORIGINAL_UI_BASELINE.json` records 967 pre-edit common UI/feature source hashes. `ORIGINAL_UI_COMPONENT_BODIES.json` records the first six explicitly separated component bodies. Newly separated rendering functions retain an `Original…` body; other components retain their original branch after Modern dispatch. Original is a real presentation path, not a color reset. The explicit exception is the added style switch/restore entry itself. Playback bug fixes remain in both interfaces.

Glass Background source and stored setting are not replaced or moved. Saved themes, independent player themes, downloaded files, extension/account state and watching data are not cleared when choosing/restoring an interface.

## Playback work included

- Resize: retain the settings-sync watermark at the last collected value, preventing stale collected settings from undoing a just-selected resize mode. Existing rendering-engine mappings and zoom reset remain.
- Quality: label uses playback dimensions, not requested/recommended quality. Unknown format shows `Quality`; adaptive mode can show `Auto · resolution`. CloudStream uses active source format; mpv prefers source parameters over renderer output parameters.
- Anime: remove forced UHD planning and preserve the upstream ratio condition. Exo/embedded CloudStream use current-window/device startup budgets, a lightweight path on ordinary/unknown devices, texture capability checks and a 64 MiB working allowance. Dropped frames trigger one-way session bypass of passes. HDR/setup failures retain passthrough.
- Budgets: low-memory/power-save ≤1280×720; ordinary/unknown ≤1920×1080; high memory plus declared media performance class ≥33 ≤2560×1440, aspect-fitted to the window. These are conservative signals, not GPU benchmarks or lag-free guarantees.
- The legacy mpv shader preparation API also no longer forces UHD, but the current mpv playback route does not call it. Do not claim adaptive mpv anime execution/backoff parity. Explicit VLC/mpv choices remain available.

## Build / verification boundaries

The build-only workflow assembles the actual checkout as **1.29 / code 290**, **com.nuvio.enhanced**, full **ARM64**, using the existing persistent release signing identity. It uploads the APK, checksum and source/build metadata as an Actions artifact; it does not overwrite the published 1.28 release.

Optional tests and device verification: **not run for this delivery, as requested**. Earlier checkpoint test counts do not validate this final source. No claim is made about Moto G85 frame pacing, real-provider A/V playback, iOS compilation, every screen-size screenshot, leak behavior or physical-device installation.

Build status: pending the build-only workflow. No completed APK is claimed until that workflow succeeds.
