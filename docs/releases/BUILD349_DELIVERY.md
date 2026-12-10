# Build349 r2 delivery — signed, runtime-unverified

## Exact binary/source

- APK/source commit: `75809be1d5e11f95787b44e56810d2d370c6ad88`.
- Requested baseline: Build346/v1.44, `f3188e0d8cac5c6763df1436bec55564c103e63a`.
- [Signed ARM64 APK](https://github.com/Bbbbbbbb349dj/AndroidForge/releases/download/nuvio-player330-build349-r2-apk/Nuvio-Player330-v1.47-full-arm64-v8a-release.apk)
- [Matching source archive](https://github.com/Bbbbbbbb349dj/AndroidForge/releases/download/nuvio-player330-build349-r2-apk/Nuvio-Player330-v1.47-source.zip)
- [Successful CI build](https://github.com/Bbbbbbbb349dj/AndroidForge/actions/runs/48477915498)
- APK: 123,999,407 bytes; SHA256 `6172cb250828aaac185cd284202d807fac318379fcac6c1f64e6cb47664b105c` (GitHub release-asset digest).
- Source ZIP SHA256 `8970d4c672180538768153059c5cf937e71049719bf96b6bac57c87f91c62c82` (GitHub release-asset digest).
- Version: 1.47 (349), package `com.nuvio.enhanced.player330`.
- Pinned signer SHA256: `f479533b52291231db00988808c2d47250b5999490d1aed9ddb0adc4b308c831`.
- CI passed release assembly, actual APK version/package/ARM64/native-library checks, single-signer v2/v3 signature verification against the pinned identity, zipalign and native alignment validation. Original package/key are retained for in-place installation; no uninstall/data-clear migration is included. Actual on-device upgrade was not performed.

## Status: what is and is not verified

No local Java, adb, Android emulator or attached-device tooling was available. No runtime playback, rotation, reverse landscape, PiP, adaptive stream, engine-switch, extension-specific settings dialog or installation validation was performed. Formal test suites were not run on this source. The historical test counts in the generated TEST_CANDIDATE_STATUS.json refer to a superseded implementation, **not this build**. Its statement that the current request prohibits tests/emulators is stale handoff wording; the current request permits runtime verification when available. The publication workflow wording is corrected in the documentation follow-up commit; the signed APK and matching source archive above are not rebuilt or replaced.

Static source inspection and arithmetic are not a claim that reported device rendering defects are resolved. The release is explicitly marked runtime-unverified.

## Implementation and root causes

See [pipeline/root-cause audit](../playback/BUILD349_ROOT_CAUSE.md), [arithmetic geometry cases](../playback/BUILD349_GEOMETRY.json) and [changelog](BUILD349_CHANGELOG.md).

Source conflicts found: multiple Media3 geometry owners/stale remeasurement; VLC whole-layout transforms affecting subtitle composition; incomplete mpv framing resets; Android Native raw dimensions and simplistic timed-text layout; subtitle block measurement and mixed inset/margin ownership; independently placed advisory/title/status; native extension settings replaced by generic forms and configuration loads able to activate disabled providers. These are inspected source issues, not a device-proven diagnosis for every symptom. Exact mpv BaseMPVView width/height ordering was inspected and found correct.

| Engine | Changed implementation | Remaining uncertainty / limitation |
| --- | --- | --- |
| Media3 / embedded CS3 | Measured content frame owns video output; internal aspect frame FILL, unity parent transforms; SAR/rotation-aware effective dimensions; separate SubtitleView/libass layers | Decoder dimensions/rotation behavior, native view clipping, bitmap/ASS composition and real surface changes need device verification |
| VLC | Independent native video/SPU surfaces; decoded visible dimensions and SAR calculate video bounds; viewport-safe subtitle window | No live arbitrary font/style/ASS-position API in libVLC 3.6.5; native SPU behavior, rotated tracks and independent surface composition unverified |
| libmpv | Native aspect/panscan/unscaled modes, reset pan/alignment/zoom properties, serialized actual surface sizes; native output/OSD diagnostics | No proof of the earlier ultrawide Zoom failure's specific device cause; authored ASS, bitmap composition and runtime property responses need checking |
| Android Native | Measured TextureView mapping and MediaFormat SAR/rotation; complete styled timed-text blocks; unsupported operations show notices without automatic subtitle-driven engine changes | Decoder may already apply rotation/SAR; possible double correction needs device inspection. No rich embedded/secondary/sidecar subtitle composition or native delay support |

For 2400×1080: 1920×1080 and 3840×2160 both Fit to 1920×1080, Zoom to 2400×1350 and Stretch to 2400×1080. Original remains 1920×1080 or 3840×2160 respectively, with centred offsets/clipping. The JSON additionally records 4:3, ultrawide, vertical, rotation and anamorphic formula cases. Encoded borders remain source pixels; no automatic border detection is claimed.

Subtitle changes measure complete Compose blocks with stroke/shadow/background padding, wrap horizontally, expand upward, and provide explicit oversized handling. Stable system-bar/cutout insets are applied in local coordinates; controls clearance is temporary and volume/IME bounds are not used. One bottom-margin control replaces duplicate summed offset controls. libass uses viewport-resolution buffers, bounded native composition and measured glyph-height diagnostics without relocating authored glyphs. Authored ASS/SSA and bitmap subtitles stay native where supported; no duplicate text renderer is intended. APIs without glyph metrics report unknown, not guessed measurements. Some appearance controls apply only to plain text or explicit ASS customization.

The original title/advisory regions and status/action rows are measured/wrapping, centre playback controls are centred, and end time uses remaining media duration divided by speed with the existing 12-hour clock formatter. Hidden controls do not reserve permanent video space. Actual small-window/large-font overlap behavior still requires runtime inspection.

Style selector/enum/repository/conditionals/overrides are removed rather than selecting a renamed Classic preset. Six retained original component bodies match recorded pre-style hashes. Only the retired device_interface_style_v1 preference is removed. Existing themes, accent, AMOLED, player-control themes, Home/navigation/artwork/import/download preferences are retained; downloader implementation is unchanged.

CS3 settings use the actual selected loaded Plugin.openSettings callback on Main.immediate with a live AppCompatActivity, plugin classloader and original plugin resources/preferences. The gear requires the real callback; the enable toggle is independent; no generic replacement form or external app is used. Disabled settings-only loads skip provider initialization, remove synchronous registrations/mappings and reject provider lookup. Third-party plugin.load() asynchronous side effects, host-private API/resources and extension-specific lifecycle requirements cannot be universally guaranteed; callback errors are caught/logged with meaningful details. Extension dialogs still need device testing.

## Principal modified paths

Paths below are under `composeApp/src/` unless otherwise noted; complete source is in the matching ZIP.

- `commonMain/.../features/player/{VideoResizeGeometry,SubtitleViewport,StyledSubtitle,SubtitleAppearance,SubtitleAppearanceControls,PlayerControls,PlayerClockEndTimeOverlay,PlayerScreenRuntimeUi,PlayerScreenRuntimeSubtitleActions}.kt`
- `androidMain/.../features/player/{PlayerViewResize.android,PlayerEngine.android,VlcPlayerSurface.android,VlcSubtitleVideoLayout,AndroidNativePlayerSurface,AndroidSubtitleViewport,RenderingDiagnostics}.kt`
- `androidMain/.../features/player/aiostreams/{AiostreamsAssEngine,AssSurface}.kt`, root `androidApp/src/main/cpp/ass_surface.c`
- `androidFull/.../features/cloudstream/CloudStreamPlatformRuntime.android.kt`, `androidFull/.../features/plugins/CloudStreamExtensionConfigBridge.android.kt`, `androidFull/.../com/lagradost/cloudstream3/plugins/PluginManager.kt`, `androidMain/.../MainActivity.kt`
- `fullCommonMain/.../features/plugins/{CloudStreamSettingsSection,CloudStreamRepositoryBrowser}.kt`
- `commonMain/.../core/ui/` original theme/delegates and style-only deletions; original Home/streams/detail/settings/navigation call sites; platform `features/settings/ThemeSettingsStorage` implementations retire only the style key
- Platform `features/player/SubtitleMeasurement` implementations, version files, release workflow and audit/release documents

Here `...` normally means `kotlin/com/nuvio/app`; the CS3 compatibility package is `kotlin/com/lagradost/cloudstream3`.
