# Local initialization investigation (playback-only)

Downloader baseline: `8f949af` (build341 delivery recorded). No changes to the
CloudStream fork, download backend, queue, batch logic or download repositories.
No signing/package identity changes or deletion of user media/history.

## Streaming vs local initialization comparison

| Stage / implementation | Streaming before | Local before | Playback-only correction |
| --- | --- | --- | --- |
| `MainAppContent.openDownloadedItem`, `switchToDownloadedEpisode` | Remote source headers/type | Local URI, cleared source headers/audio/type, local subtitles | Existing isolation retained; downloader untouched |
| `playbackMediaItemFromUrl` | Provider type/header, then extension | Provider type/header before content sniff, permitting stale adaptive hints | Local detected bytes/URI metadata take precedence; ignore original HTTP/adaptive hints for local representation |
| Local header warming in `PlayerEngine.android` | No preflight HEAD | Bounded sniff on Dispatchers.IO before MediaItem creation | Retained; no full-file verification or UI-thread content-provider reads |
| Local-source classification | HTTP correctly non-local | Downloads-provider content authorities were incorrectly excluded from local recovery | Match DefaultDataSource dispatch for all file/content URIs and raw file paths, regardless of authority |
| `PlatformPlaybackDataSourceFactory` | Scoped HTTP through DefaultDataSource | Same factory selects FileDataSource/ContentDataSource by scheme | Retained; local sources excluded from HTTP version-cache/read-ahead wrappers |
| Extractors | Shared DefaultExtractorsFactory/libass integration | Shared extractors; no deferred remote Matroska tail-index gate | Retained; sniff actual payload rather than trusting `.mp4` extension on MKV |
| Renderer factory / track selector | Configured MediaCodec + extensions, decoder fallback enabled | Same initial configuration | Shared initial configuration retained, format/profile/depth diagnostics added |
| `PlaybackAdaptiveLoadControl.shouldStartPlayback` | Delegate byte-budget startup permission ignored unless memory-low | Smaller local byte cap can fill before wrapper's 500 ms threshold; loading stops but startup remains denied | Honor delegate startup permission unconditionally, alongside adaptive time threshold; buffer sizes/deadlines NOT increased |
| Bundled software JNI ABI | FFmpeg libraries from mpv dependency | Bridge headers expected 62/60/9 but actual libraries were 63/61/10; nativeLoad safely disabled software | Pin matching public headers, retain strict ABI/symbol validation and report load failures |
| Local decoder-error ladder | Runtime source recovery | ON -> OFF -> PREFER; custom software renderer always appended, often reported EXCEEDS instead of HANDLED | Shared actual decoder-error recovery: bounded app-software-first retry, then framework-software-first retry; disable tunneling/effects during recovery, retain position |
| `buildVideoRenderers` | Custom software appended even for PREFER | Same ordering issue | PREFER inserts software before platform renderer; forced fallback advertises supported unencrypted formats as HANDLED |
| Startup watchdog `retry()` | Reprepare existing source | Reprepared same codec even at decoder/no-first-frame stalls | Local decoder/no-frame retries rebuild distinct renderer configuration instead; preserve overall hard deadline |
| `PlaybackStartupProgress` | Tracks/decoder/ready/first-frame callbacks | Late audio initialization could regress ready/no-frame to INITIALIZING_DECODER | Keep observed waiting-for-frame phase; reset stale decoder observations only for bounded decoder rebuild |
| First frame | Actual renderer callback | Actual renderer callback | Retained; READY, bytes and successful codec initialization never synthesize a frame |

## Evidence discipline

The byte-budget stall and ineffective renderer preference are concrete code defects,
not proof of the exact phone's codec failure. The reported file works in VLC and
streaming works; neither implies a damaged download, so the download engine is frozen.

`PlaybackAdaptiveLoadControlTest.fullLocalByteBudgetStartsEvenBeforeFiveHundredMilliseconds`
uses the real DefaultLoadControl allocator to reproduce a full byte budget with only
100 ms buffered. The wrapper must simultaneously stop loading and allow startup.
MIME regression exercises an actual MKV header with a misleading MP4 extension and
stale HLS hints. Startup regressions ensure no fabricated first frame or hard-deadline
extension, including late audio initialization.

The headless API36 matrix uses the actual `PlatformPlayerSurface`, real extractors,
MediaCodec/bundled software renderers and rendered-first-frame callbacks. Fixtures
are synthetic H264, HEVC, AV1 (8/10-bit), MP4/MKV and two audio tracks. Each is exercised
as file URI, FileProvider content URI and HTTP with identical bytes. Wi-Fi/mobile data
are disabled; private ADB reverse supplies only the controlled HTTP comparison.
High10 local tests initially disable extensions, exercising real decoder fallback on
platforms lacking High10 MediaCodec. Record the observed decoder rather than assume
that an emulator has a physical hardware codec. Multiple-track rows switch tracks.

No live preview, screenshots, user accounts, real user files or public ADB endpoints.
Only sanitized fixture metadata, instrumentation outcome and build diagnostics are
published. A disposable x86 API36 pass is not certification of a physical ARM64 phone,
HDR display fidelity, every codec profile or the exact user episode. Actual CI results,
including failed/missing rows, must be inspected before claiming a passed matrix.
