# Embedded VideoLAN LibVLC — build344

## Source-only implementation (no playback tests)

The user explicitly superseded the prior 'no VLC' decision: integrate official
`org.videolan.android:libvlc-all:3.6.5`, not an Intent/external application. The final
'Do not test' instruction supersedes the requested sustained/API36 playback tests.

- Automatic: file/content/schemeless paths -> VLC; online -> Media3. Settings expose
  Automatic, Media3, VLC. Old default ExoPlayer preference migrates once per Android
  profile to Automatic; later explicit Media3 selection is retained. Legacy mpv and
  Android native values remain readable, but are no longer offered in this selector.
- Source-aware routing no longer uses anime/HDR metadata to override Automatic.
  DRM, YouTube chunked playback and unsupported HTTP custom-header use stay Media3
  rather than silently discarding authentication. Ordinary streaming default remains
  Media3; explicit compatible VLC streaming is possible.
- VLC uses native SurfaceView video and subtitle output through VLCVideoLayout.
  No frame bitmap copies, GL shaders, transcoding or remux/conversion. Local content
  is passed as a retained AssetFileDescriptor; file paths remain original files.
  No adjacent-file/subtitle scan or network preflight is needed for local playback.
- Compatible acceleration: VideoLAN hardware blacklist respected (`force=false`),
  with software decoder fallback. One bounded software reopening on engine error or
  startup retry retains position, speed, volume, language/track choice and delays.
- PlayerEngineController adapter serves the existing Compose UI/gestures, timeline,
  speed, track selection, sidecars (including provider descriptors), subtitle/audio
  delay, zoom/resize, volume, media-session/notification controls, PiP and snapshots
  consumed by existing watch-progress accounting. Native ASS styling stays VLC's;
  Nuvio's Media3 shader/ASS customization and seek-preview frame extraction are not
  claimed for this direct-surface backend. Unsupported customization is not advertised.
- First frame comes from actual VLC displayed-picture statistics, never merely
  Playing/Vout or position progress. Decoder-init timing is not exposed by VLC and
  is only marked observed once an actual frame has displayed. Audio-only playback
  requires played-audio-buffer evidence. Lifecycle cleanup releases media/player,
  descriptors, surfaces, focus, media session and LibVLC; stale callbacks are ignored.
- Existing per-source runtime failover now pairs Media3/VLC, preserves current track
  preferences and position, honors the engine-switch preference/manual disarm, and
  switches at most once per source. Codec failures, startup deadlines and severe
  playback lag are eligible; HTTP/auth/range problems are not mislabeled as codec
  failures. VLC uses eight-second rendered-frame/drop windows and Media3 uses
  dropped-frame windows; seeks, loading and paused VLC intervals are excluded.
- Offline primary media does not download/convert. Selecting a remote subtitle
  explicitly still needs network access, as it does in the existing UI. Offset-only
  provider sidecar descriptors cannot be attached without conversion and report an
  unsupported sidecar open rather than silently copying user data.

## Build, native compatibility and licensing

Target API36 and compile SDK37.1 are retained. Build-only assembles the signed ARM64
APK, verifies pinned package/signer/version, checks every ARM64 ELF PT_LOAD alignment
and congruence for 16KB pages, APK zip alignment, and embedded libvlc/libvlcjni presence.
These static packaging checks do NOT establish Android API36 execution or sustained
1080p HEVC Main10/AAC 5.1 multitrack playback. Neither the exact episode nor synthetic
regressions/emulators are executed for this release. No public preview/screenshots.

App remains GPLv3. Official LibVLC/JNI is unmodified and dynamically linked. In-app
About/Licenses and APK assets/licenses/libvlc include VideoLAN attribution, LGPL2.1,
GPLv3, upstream source references, modification/relinking rights and a corresponding-
source offer (at least three years and while this version is distributed, to any
binary recipient, no charge, covering missing native/contrib materials). Release
includes the Nuvio source archive and published VideoLAN sources.jar/POM, notices and
upstream build/source instructions. The Java source archive is NOT described as the
full native/contrib source. Fulfill requests for corresponding native/contrib source
under the standing offer; retain this obligation when redistributing the binary.

CloudStream downloader, queues/batches, existing download records/media, history and
signing/package identity remain unchanged. No uninstallation/data reset is requested.
