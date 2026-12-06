> Current playback-overhaul status: the separate CloudStream player engine was
> removed in commit99d704d. Provider/extension/subtitle discovery and retained
> subtitle-parser/style utilities remain. The engine-integration descriptions
> below are historical, not the current architecture. GPL notices are retained
> for code still present. See IMPLEMENTATION_STATUS.md and ARCHITECTURE_AUDIT.md.

# Embedded CloudStream player source

Upstream: https://github.com/recloudstream/cloudstream
License: GPL-3.0 (see LICENSE). Existing Android/AOSP Apache-2.0 notices are retained in affected files.

- Engine, IPlayer/events, decoder, cue spans, preview generator, live helpers and subtitle/local-file models: `3496e5f8d2ebae4c1b5bdf264782f58375c1eb06` (same revision as the existing CloudStream runtime API).
- `UpdatedDefaultExtractorsFactory.kt` and `UpdatedMatroskaExtractor.kt`: `b7e59a01d30d1b9be2cd05bdd4b20bd3cef783a1`, the upstream Media3 1.8-compatible versions. Using the newer upstream extractors with Nuvio's bundled Media3 1.8 engine would introduce incompatible 1.9 APIs.
- Caption rendering functions/model extracted from `ui/subtitles/SubtitlesFragment.kt`; `SubtitleCue` extracted from `SubtitleOffsetItemAdapter.kt`; `ExtractorUri` extracted from `LinkGenerator.kt` at 3496e5f. The unrelated upstream app screens/navigation were not copied.

Sources live under `composeApp/src/androidFull/kotlin/com/lagradost/cloudstream3/ui/player` and `ui/subtitles`. Host adapter: `com/nuvio/app/features/player/CloudStreamPlayerSurface.android.kt`.

## Host changes

- Real CS3IPlayer is instantiated, not Nuvio's ExoPlayerSurface with a different name. Nuvio keeps controls, metadata, downloads, source selection, next episode, casting integration and watch-progress persistence.
- Use Nuvio's shared OkHttp/DNS stack with 25s connect/45s read timeouts. Optional upstream native Cronet removed; no VM-global permissive TLS configuration.
- Existing bundled Media3 FFmpeg extension replaces Nextlib renderers (avoids two conflicting native decoder stacks).
- Nuvio resolves/authorizes torrents before passing an HTTP/local media source. A raw magnet/torrent is rejected explicitly rather than starting a second torrent client.
- Nuvio owns skip lookup; resolved timestamp models are host-owned. Subtitle styling is bridged from Nuvio preferences. Keep an already-parented SubtitleView attached when no replacement holder is supplied.
- Use stable Media3 DRM UUID constants instead of prerelease-only CloudStream constants; adapt subtitle renderer reset to the public Media3 1.8 signature.
- The 1.9-only fragmented-MP4 extractor flag is omitted with Media3 1.8. Upstream recursive Matroska seek-head support is retained via its 1.8 port.

## Additional host bridges (included in newest v1.28 build)

- Optional host renderer/load-control/audio-delay hooks preserve upstream defaults when unset. The Nuvio host supplies PCM gain processing, merged-source audio offset and Nuvio buffer/memory policy. Encoded audio is decoded to PCM so gain is not bypassed.
- Engine-native video quality enumeration/overrides, basic selected-format media info and bounded chapter extraction now feed Nuvio's existing panels.
- Container-index AutoSync wraps the controller; authenticated subtitle playback uses a local copy while analysis retains original URL/headers. Raw retimed file paths are normalized to file URIs.
- Existing volume-boost session bridge is attached/released with the CloudStream player.
- These additions compiled successfully in run 46471373477 from `2e8e5dc` and are included in the published APK. Runtime behavior remains unverified. Full inventory: `docs/CLOUDSTREAM_PARITY.md`.

## Scope, not a parity claim

This is an embedded upstream **engine integration under Nuvio's UI**, not all of CloudStream's original `GeneratorPlayer` / `FullScreenPlayer` / gesture/settings/online-subtitle screens. Nuvio supplies its own controls, internet English subtitle search and gesture system. Full upstream feature/UI parity is not implemented or claimed. Device/provider playback remains unverified.
