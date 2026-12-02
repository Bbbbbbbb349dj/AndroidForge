# Interface and playback work — implementation status

This is an **in-progress redesign**, not a completed or visually certified whole-app replacement. No new APK has been published for this work. The last published 1.28 APK predates these changes.

## Preservation and selection

- Published source baseline: `850b366`, preserved in the current branch's ancestry and in preservation commit `4b8cf41` / history merge `7ea6b81`.
- `ORIGINAL_UI_BASELINE.json` inventories 967 common UI/feature Kotlin files before edits. This is not a full Android/iOS binary backup.
- `ORIGINAL_UI_COMPONENT_BODIES.json` fingerprints six explicitly retained Original component bodies. The Python preservation tests verify those bodies, unchanged Glass Background sources and the absence of a style-keyed app tree. They do **not** prove every original interaction or screenshot.
- Original bodies of surface cards, headers, section labels, primary buttons, posters and the mobile detail hero remain separate implementations. Other modified components retain their old branch after an early Modern dispatch.
- Settings → Appearance → **Interface Style** offers **Modern UI**, **Original UI**, and **Restore Original UI**. The setting is device-local; Android SharedPreferences and iOS NSUserDefaults implementations use `device_interface_style_v1`. It is not included in cloud theme sync.
- Original is the safe default for existing/unset/unknown values. Modern is opt-in during the unfinished rollout.
- Switching changes a composition local and presentation branches, not the navigation controller, playback-engine identity, content repositories or profiles. There is no data-clear or migration path. Device testing of switching during playback/navigation is still required.
- Glass Background implementation, its location/storage, independent player theme settings, seekbar and existing bottom-action organization are not redesigned here.

## Architecture and design system

`ModernDesign.kt` owns Modern geometry, typography, panel/header/navigation/media-row/empty-state implementations and the interface composition local. It derives readable light/dark colors from the existing selected palette rather than replacing saved themes. Rounded 20 dp panels, 28 dp modal geometry, 20 dp page insets, layered opaque surfaces and subtle borders avoid app-wide live blur. Native Compose/Coil image loading, existing lazy lists, keys, state, callbacks and repository ownership are retained. Modern uses system font scale (bounded 0.85–2.0); Original retains its previous scale behavior.

`InterfaceStyleRepository` owns only the presentation setting. `NuvioTheme` dispatches tokens/type and publishes the mode without keying/recreating the app. Feature state is shared; presentation can diverge independently.

## Coverage: direct changes versus inheritance

| Area | Direct Modern implementation in this checkpoint | Still incomplete / not certified |
|---|---|---|
| Home, popular/trending | New editorial discovery header, shared Modern poster composition and navigation; existing provider shelves retained | Dedicated redesign of every hero/catalog/custom layout and adaptive visual audit |
| Search/results | Query-context panel, new recent-search media rows, shared posters/headers/empty states | Full search/filter/results composition redesign and keyboard/large-font review |
| Details | Separate mobile Modern hero: compact cinematic artwork, poster-and-title two-column identity; trailer/audio/mute/readiness/error callbacks retained | Tablet hero and all detail subsections still largely inherited |
| Player | New Modern central play/pause control; shared Modern sheets/dialogs for consumers of those components; seekbar/actions preserved | Full dedicated controls, subtitle/source/settings panel layouts and every independent player theme combination |
| Downloads/manager | Collection summary and slot-based Modern rows retaining artwork, transfer/progress/footer/trailing actions | Every queue/local-folder/batch state and all manager dialogs not separately redesigned |
| Library/watchlist | Collection overview, separate list-management rows, shared Modern posters/header/panels | Full cloud/server/calendar/category/sort/filter compositions |
| History/continue watching | New landscape Card-mode composition with separate artwork/text/progress, privacy blur and existing click/long-click actions | Wide/Poster styles and all history/tracking views |
| Settings | New navigation-row composition, action rows, group panels and persistent style selector | All bespoke settings/account/profile/integration pages need individual design review |
| Addons/extensions | Dedicated installed-addon card retaining enable/reorder/refresh/configure/delete/error/status content | CloudStream extension browser and every addon install/configure flow |
| Navigation/modals | Separate Compose bottom navigation, headers, panels, dialogs and modal sheets | iOS native navigation, tablet rail and bespoke overlays |
| Loading/empty/error/offline | Modern shared empty-state composition and layered panels; real error/retry callbacks retained | Dedicated loading/offline compositions and complete state-by-state visual coverage |

**No row above means that every destination in that area has been rebuilt. Shared token/component adoption alone is not counted as completed whole-screen redesign.**

## Playback corrections

### Resize

The click handler previously advanced the settings-sync watermark before the corresponding settings StateFlow value was collected. A composition with the stale value could overwrite the just-selected runtime mode. The action now leaves that watermark at the last collected value. Existing Exo/CloudStream/VLC/mpv rendering-mode mappings remain, and zoom resets on a resize action. Physical output/crop changes on each engine remain unverified on a device.

### Quality label

The quality control now derives its label from playback snapshot dimensions, optionally `Auto · resolution`; unknown dimensions show `Quality`, not a recommendation. Requested ceilings remain selector state, not evidence of decoded quality. CloudStream reads the active video format instead of an effect's output size. mpv prefers source video parameters rather than output-renderer parameters. This is decoded-format metadata, not an independent frame-capture measurement.

### Anime processing

- Removed forced UHD output and the rewritten condition that triggered CNN work against a 4K envelope. The upstream output/input-ratio condition is retained.
- Exo/embedded CloudStream planning fits output to current window metrics and a conservative policy: low-memory/power-save ≤1280×720; ordinary/unknown devices ≤1920×1080; high memory plus declared media performance class ≥33 ≤2560×1440. These are upper bounds, aspect-fitted to the screen, not requests to render every video at those exact dimensions.
- Ordinary/unknown devices use a lightweight final-sharpen/resample path rather than the full CNN chain. CNN is allowed only by the higher startup tier; GPU texture capability and a 64 MiB scratch/output allowance can still reject it. HDR/setup failures retain the existing passthrough fallback.
- Exo and embedded CloudStream feed actual dropped-video-frame events into a one-way session backoff: a qualifying burst bypasses shader passes on subsequent frames and clears active enhancement reporting. No `glFinish`, universal frame readback, synthetic benchmark result or forced decoder change was added.
- Policy uses Android signals as conservative heuristics, not measured GPU certification. Source decode cost and network buffering can still cause lag. Power/window changes are picked up when effects are recreated, not continuously polled.
- mpv shader-file preparation no longer uses the forced-UHD rewrite and uses the conservative chain selection, **but the existing mpv rendering route does not currently call that preparation API**. Do not claim mpv adaptive anime execution/backoff parity. Explicit VLC/mpv engine choices remain available; Auto retains its effect-capable Exo selection behavior.

## Validation

- Local Original-preservation checks: **3/3 pass** (six retained component bodies plus independent background/tree checks).
- `git diff --check`: passed at the checkpoint.
- Broad local Python suite: **19 tests attempted, 17 passed, one error and one failure**. The pure Kotlin harness needs a local `JAVA_HOME`/`KOTLIN_HOME`; the historical v1.25 integrity test compares the entire playback settings page to an old source revision and is no longer a suitable whole-file equality assertion. Neither has been hidden or reported as passing.
- First remote source-validation run `46895972350`: failed compilation on nullable CloudStream snapshot dimensions; corrected afterward.
- CI run `46896682276` at source `b52d073`: **success**, Android app Kotlin compilation plus 229 tests, 0 failures, 0 errors, 0 skipped. This precedes the later collections/search/central-control and preservation-workflow edits; those require their own final validation. No APK assembly/sign/install was requested in this source-only run.
- No Moto G85 GPU/frame-time measurement, live provider A/V playback, screenshot/large-font/tablet/light-dark audit, leak test, or iOS compilation has been performed for this work.

## Remaining acceptance gates

Complete the dedicated layouts listed above; inspect every destination/state in both modes; verify navigation/back/scroll/selection while switching; verify player/engine/subtitle/source/seek/resize behavior and continuity; measure frame pacing/thermal/memory behavior on the target phone; run final release compilation, regression, signing continuity and exact-APK installation before publishing. The prior release's successful tests/install do not validate this redesign.
