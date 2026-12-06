# Interface audit before redesign

> Historical planning inventory only. Current blocked audit and unfinished scope: `INTERFACE_REDESIGN_STATUS.md`, `INTERFACE_SOURCE_AUDIT.md`, `INTERFACE_RUNTIME_AUDIT.md`. This is not an acceptance report.

Baseline: published source `850b366`; exact shared UI/feature source hashes are in ORIGINAL_UI_BASELINE.json. No UI source had been changed when this inventory was generated.

## Architecture
- Kotlin Multiplatform Compose application; App/MainAppContent/AppTabHost and destination composables retain navigation and business state.
- Root tabs: Home, Search, Library, Downloads, Settings. Detail/catalog/history/extension/account/settings destinations use shared composition, not a web application.
- Theme.kt provides palettes, NuvioThemeTokens, type scale and card styles. Components.kt, ShelfComponents.kt, FloatingNavigationBar.kt, BottomSheet.kt and SettingsComponents.kt are shared presentation points.
- Home includes hero, popular/trending/provider catalog shelves, continue watching and discovery. Search/library/details/downloads retain their repositories, scroll state, callbacks and request cancellation.
- Player has independently persisted themes, non-scrolling action row, original seekbar and shared subtitle/source/quality panels. Playback engines stay outside interface routing.
- Existing Glass Background must remain unchanged and independent from interface selection.

## Preservation plan
Introduce one device-local persisted interface setting, independent from account/profile data and theme settings. Keep original composable bodies as explicit Original implementations and dispatch to separate Modern presentation implementations. Do not key/recreate the navigation tree or playback surface when switching interfaces. Theme/card/spacing changes alone do not count as complete screen redesign.

## Coverage and validation rule
Track structural presentation changes separately from shared-design-system adoption. Do not mark any untouched destination as fully redesigned merely because it inherits tokens. Source preservation, compilation and unit tests are not visual/device validation. A complete visual audit across every requested screen requires rendered-device testing, which is unavailable in this workspace.

## Playback findings
Anime GL output is explicitly forced toward a 3840x2160 envelope even on smaller displays, with a 256 MiB texture allowance. Both are being replaced with screen/device budget planning and dropped-frame backoff. Quality button prefers requested/recommended variants over the currently decoded resolution. Resize click writes the settings-sync watermark before the settings flow is collected, permitting stale collected settings to undo the click during recomposition.
