> Current playback-overhaul status: the separate CloudStream player engine was
> removed in commit99d704d. Provider/extension/subtitle discovery and retained
> subtitle-parser/style utilities remain. The engine-integration descriptions
> below are historical, not the current architecture. GPL notices are retained
> for code still present. See IMPLEMENTATION_STATUS.md and ARCHITECTURE_AUDIT.md.

# Embedded CloudStream parity ledger

## Status: incomplete — not an exact upstream player replacement

Reference: recloudstream/cloudstream `3496e5f8d2ebae4c1b5bdf264782f58375c1eb06` (engine/UI), with the separately documented Media3 1.8 extractor port. This is a source inspection ledger, not device/provider certification. New bridges described below were **compiled and packaged successfully** from `2e8e5dc` in APK-only run [46471373477](https://github.com/Bbbbbbbb349dj/AndroidForge/actions/runs/46471373477). The published v1.28 assets now include them. Tests/emulator installation were skipped; they have not been runtime-verified.

| Capability | Current integration | Outstanding / qualification |
|---|---|---|
| Actual in-process CloudStream playback | Vendored CS3IPlayer; Nuvio/CloudStream engine selection; no external app required | Engine and new bridges assembled in v1.28; runtime behavior unverified |
| Network/local media, external audio, DRM engine paths | Upstream engine with host HTTP stack, split audio mapping, stable Media3 DRM constants | No provider/DRM certification. Host stream model does not represent every upstream extractor-link/DRM/playlist option |
| Matroska seeking / previews / live helpers | Upstream decoder, 1.8 recursive seek-head extractor, preview generation and live engine code | Not a guarantee for the supplied remux or every live provider |
| Play/pause/seek/speed/resize | Nuvio controller delegates to upstream engine; existing Nuvio gestures/controls remain | Not the upstream FullScreenPlayer UI or all its gestures |
| Native adaptive quality selection | New engine-native supported-track enumeration and track-selection override. Auto clears video overrides. Runtime quality panel uses it without replacing source or resetting playback position | Compiled, not runtime-verified; not upstream source-priority/quality-settings UI. Stream/source resolution remains Nuvio's |
| Audio tracks/language | Upstream track enumeration and selection | Not hardware-verified |
| Audio delay | New timestamp-offset wrapper around the merged source, using existing Nuvio audio-delay settings | Compiled; not device-verified |
| Audio amplification / volume boost | New PCM gain renderer with 0–10 dB control; existing gesture boost session bridge attached/released per player | PCM output enforced so processing is not silently bypassed by encoded passthrough. Night-mode/downmix-center controls are not implemented for this engine |
| Buffer settings | New optional host load-control bridge uses Nuvio buffer/memory policy | Applied when the engine is constructed/reloaded; no claim of all upstream preferences/settings UI |
| Chapters and media info | New chapter-reader and basic selected-format codec/resolution/rate/channel metadata bridges | HDR/bit-depth/decoder diagnostics are not complete upstream media info |
| English internet subtitles | Nuvio search/filter/style controls; header-preserving stream conversion; validated local cache and shared runtime attachment | English-only is the user's intentional difference from upstream multilingual behavior. Provider availability unverified |
| AutoSync | New controller wrapper reuses container-index retiming coordinator; original URL/headers retained for analysis, local URI used for playback | Not upstream subtitle-offset screen parity. Cancellation/manual-delay protection added; compiled but not runtime-verified |
| Subtitle appearance | Existing upstream decoder/rendering style bridge | Original subtitle-settings screen and all options are not imported |
| PiP / audio focus / lifecycle | Existing host surface support; existing platform effects and casting wrapper remain | No physical-device certification; exact upstream background playback/lifecycle options not all mapped |
| Cast / watch progress / episodes / source selection / skip providers | Nuvio host implementation remains around the surface | Not upstream GeneratorPlayer or upstream provider/generator integration |
| Toolbars | Shared action map for modern and legacy; dormant FoldControls also uses it. Fixed centered row with three-dot overflow/customization | FoldControls has no active call site; this does not establish a new foldable runtime layout |
| Original upstream UI, dialogs, gestures and settings | **Not integrated** | FullScreenPlayer, GeneratorPlayer, PlayerGestureHelper, source-priority UI, all subtitle/gesture/decoder/background preferences and behavior require further mapping or integration |
| Cronet / Nextlib / torrent backend | Host substitutions documented in third_party/cloudstream-player/README.md | Exact backend parity absent: shared OkHttp, bundled FFmpeg, and Nuvio torrent resolution are used instead |

## Acceptance boundary

Do not describe this ledger or the new bridges as full CloudStream feature parity. Full parity requires a complete inventory/mapping of upstream screens, preferences and behavior, integration of missing capabilities, a successful build of that revision, and runtime validation. English-only policy and retained Nuvio controls/settings are intentional user constraints; importing an upstream screen must not reset or replace Glass Background, independent player themes, saved toolbar layout, PiP default OFF or Chapters default ON.
