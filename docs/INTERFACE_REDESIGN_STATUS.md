# Modern / Original interface — audit blocked, not release-ready

**APK packaging is paused. The redesign is NOT complete.** The current instruction requires a complete screen-by-screen visual/interaction audit in both modes before packaging. Earlier coverage wording overstated completion by treating shared Modern tokens/components as whole-screen redesign evidence; that claim is withdrawn.

- First v1.29 packaging attempt `46902994368` failed during Kotlin compilation (missing `dp` import in `DropdownChip.kt`; corrected in source).
- Subsequent packaging attempt `46904326732` is **cancelled**. No completed new APK is claimed.
- `INTERFACE_RELEASE_GATE.json` blocks all three APK packaging jobs before JDK/signing/assembly until the dual-mode audit is actually completed.
- Source/host-test audit jobs do **not** assemble an APK. Host regression success cannot turn the release gate green.

## What was actually reviewed

`INTERFACE_SOURCE_AUDIT.md` / `.json` inventory detected block-bodied composables across common/full/platform source sets, all 25 declared navigation routes, 41 settings-page entries, and dialog/sheet/panel/selector call sites. These are source references, not screenshots or clicked routes. The inventory labels shared/unreviewed content explicitly; it does not treat inherited colors or a shared page wrapper as full redesign.

Source checks cover retained Original bodies, Glass Background hashes, route registration, previously used callback references in separated presentations, mode-aware navigation entry points, the narrow restore mutation path, and the packaging gate. Callback references do not prove callbacks are invoked correctly at runtime.

## Definite remaining presentation / review work

| Area | Remaining gap / acceptance blocker |
|---|---|
| Details | Cast/crew cards, trailers, production rows, comments/loading comments, horizontal episode/navigator components still have shared old structural bodies; shared Modern palette/headers are not sufficient. Review all source/action/selection states and phone/tablet widths. |
| Profiles | AddProfileCard, profile identity/editor and PIN dialogs need complete presentation/interaction review beyond the new avatar and option rows. |
| Library | Health summary/metrics, server-specific content and category/folder management have shared structural sections still needing Modern composition and review. |
| Collections | Collection editor subpages, folder list items, reordering/deletion dialogs and empty/error paths require complete dual-mode review. |
| Live TV | Guide/EPG controls, favorites, loading/error/no-program states need review beyond new channel grid/list cards. |
| Settings | Category navigation, custom subdialogs, color/language/font/engine selectors, reorderable catalog controls and integration forms are not all separately redesigned or visually reviewed. |
| CloudStream/extensions | Browser cards/source/preferences have Modern paths; installed plugin filters, configuration/security prompts and native embedded-engine overlays require review. Full upstream parity is not certified. |
| Navigation | Found and corrected the classic phone bar bypassing Modern dispatch. Floating and tablet bars have Modern paths. Native/platform navigation and profile popups remain unexercised. |
| Dialogs/sheets/player | Shared wrappers dispatch on mode, but every inner panel/selector/error/disabled state still requires runtime review; native Android/external-player dialogs are not covered by common Compose theming alone. |
| Other shared destinations | Authentication/device link, account/integration pages, entity browsing, Watch Party companion, licenses/What's New and all other shared/unreviewed entries in the inventory still require destination-level acceptance. |

## Original restoration: evidence and limits

- Published reference `850b366`, history preserved through `4b8cf41` / `7ea6b81`.
- All **77 separated Original function bodies** match their baseline counterparts exactly (overloads matched by parameter names). The earlier 6-body guard and independent Glass Background hash checks also pass.
- `Restore Original UI` calls `InterfaceStyleRepository.restoreOriginal()`, selecting/persisting only the device-local style key. The app theme publishes this as a composition local; navigation/playback are not keyed on that choice.
- Android storage uses `device_interface_style_v1` outside profile-scoped/cloud-synced theme keys. iOS uses device defaults. Modern remains the unset-choice default in current source; explicit Original is retained and unknown identifiers fall back to Original.
- Added host tests exercise repeated repository/storage round trips, both persisted choices, cloud-payload exclusion, and unchanged saved theme/navigation/player/subtitle preferences. All three new storage/repository tests passed in host run `46905859881`. This does not exercise Compose clicks or live playback.
- **Not verified:** complete rendered Original layout/interaction fidelity, current navigation/back-stack retention during a live switch, uninterrupted playback, transient sheet/selection state, account/download/library state on device, process-death recovery, or iOS runtime behavior. Exact body preservation is necessary evidence, not sufficient acceptance.

## Functional audit boundaries

There is no local Java/Android SDK/ADB/emulator or attached physical device in this workspace. GitHub runners can execute host/Robolectric regressions and shared Android compilation without assembling an APK. They do not provide this session with an interactive Moto G85, authenticated accounts, provider sessions or real subtitle/download playback evidence.

The required scenarios and their unverified status are in `INTERFACE_RUNTIME_AUDIT.md`. Do not change them to passed based on source grep, unit tests or successful compilation. Device testing must cover day/night, phone/tablet, navigation/back, content/empty/loading/error/offline/disabled/selected states and Modern → Original → Modern round trips.

## Existing playback changes (not device-certified)

Anime device/screen budgets and conservative dropped-frame backoff, the resize settings-sync correction, and decoded-dimension quality labeling remain in source. Legacy mpv shader preparation is not called by the current mpv route, so adaptive anime execution parity must not be claimed. Preserve Glass Background, independent player themes, original seekbar, engine choices, providers/extractors and stored data. No lag-free, provider-parity or Moto G85 certification is claimed.

## Host results — failing, not accepted

[Audit-only run 46905859881](https://github.com/Bbbbbbbb349dj/AndroidForge/actions/runs/46905859881), source `30ea539`:

- Shared Android main compilation: **passed**. No APK assembly task was requested; all APK jobs were skipped.
- Source/preservation guards: **10 passed** (also run locally). The expanded local source inventory includes 367 app Kotlin UI files, 25 routes, 41 settings-page entries and 411 modal/panel/selector call sites. Its platform/distribution source-set expansion was made after that host run and does not change application code.
- Selected JVM/Robolectric suite: **300 reported test entries; 11 failures, 0 errors, 0 reported skips**. One failure is class-level SDK setup, so this is not a claim that every selected test method ran.
- Interface decode tests: **3 passed**. New interface persistence/restore tests: **3 passed**. Theme storage/repository tests: **19 passed**.
- Failure: AndroidDownloadLifecycleTest could not create its Android 36 sandbox under Java 17; it requires Java 21. Lifecycle coverage is blocked, not passed.
- Failures: two DownloadSubtitlesTest cases (missing expected language and missing local subtitle file).
- Failure: PlayerStartupSubtitlesTest sidecar merge includes a local file URI not expected by the test.
- Failures: six PlayerSubtitleRestoreTest cases did not select/restore the expected addon subtitle.
- Failure: SubtitleAppearanceStorageTest found a subtitle color in the sync payload where the test expected exclusion.

These failures have **not been waived, removed, or relabeled as passes**. Root cause/regression attribution is unresolved; some expectations may conflict with later policies, but that requires review and is not presumed. Full details and suite counts: `INTERFACE_HOST_AUDIT_RESULT.json`.

## Current outcome

Source audit: partial evidence; remaining gaps explicitly tracked. Host audit: **failed** (11 reported failures). Runtime/visual audit: **not performed**. Release gate: **BLOCKED**. APK: **not started again after the audit requirement**.
