# Request completion audit — v1.28 and subsequent source follow-up

## Overall result: NOT complete

The user requests all remaining gaps fixed and full CloudStream functionality. This follow-up closes specific source-level gaps but **does not fulfill the full parity request**. See [CLOUDSTREAM_PARITY.md](CLOUDSTREAM_PARITY.md) for the capability ledger.

## Build evidence (keep revisions separate)

- Direct APK attempt `46466711014` failed compilation at `5ad5aab`; four reported Media3/DRM errors were corrected at `8d664e6`.
- Subsequently authorized direct APK attempt [46468661319](https://github.com/Bbbbbbbb349dj/AndroidForge/actions/runs/46468661319) **succeeded**, building `b7847a5f78ede6e2f12f282a32d2b110bc117e05` (v1.28/code 280).
- APK: [Nuvio-Enhanced-v1.28-full-arm64-v8a-release.apk](https://github.com/Bbbbbbbb349dj/AndroidForge/releases/download/nuvio-enhanced-v1.28-apk/Nuvio-Enhanced-v1.28-full-arm64-v8a-release.apk), 107,438,350 bytes (newest build). Corresponding source archive is in the same release.
- Signing/package/native packaging checks and signing continuity passed. Focused regression execution and Android 16 emulator installation were skipped, as requested.
- Latest explicitly authorized APK-only run [46471373477](https://github.com/Bbbbbbbb349dj/AndroidForge/actions/runs/46471373477) **succeeded** at `2e8e5dc6e8cd1c5e21eb8789abc3999e70be291a`. The changes below are now compiled and included in the published APK/source assets, replacing the earlier build. They are still not runtime-tested.
- APK SHA-256: `9e7e68ba884f0ab7c8a7b55ceee0613343c0a41e19061b21cb9f0e0b3b502cc0`. Version remains 1.28/code 280.

## Source follow-up

| Requirement | Added/changed in follow-up | Still outstanding |
|---|---|---|
| Built-in CloudStream | Native quality enumeration/selection, chapters/basic media info, audio delay, PCM amplification, volume-boost session bridge, host buffer policy, container-index AutoSync controller wrapper | Original upstream UI/settings/gesture/generator parity and backend equivalence remain incomplete; see capability ledger. Newly added bridges compiled; not runtime-verified |
| Bottom-row visibility/order | Modern and legacy controls now share the full action map; original seekbar and tap-to-seek implementation retained; legacy live channels remain in overflow. Dormant FoldControls uses the shared map including Quality | FoldControls has no active runtime call site. No landscape/device interaction validation |
| Internet subtitles | Shared English-only preparation for manual/restored/preferred/forced/engine-switch attachment; authenticated stream subtitle headers preserved; header-keyed validated local cache reused; request cancellation/source/selection guards; manual delay prevents pending preparation from starting AutoSync | Live service/provider availability untested. Exo AutoSync sidecar/libass continue their own authenticated body-loading/rendering paths, not a single cached-file attachment pipeline |
| AutoSync subtitles | Original analysis URL/headers retained; Android mpv/CloudStream playback resolves authenticated local copy; non-AutoSync Exo fallback also prepares a local file; manual selections persist after preparation | Retiming and cancellation require runtime validation, particularly libass fallback/alternative selection. No claim of upstream subtitle settings UI parity |
| English-only policy | Shared attachment guard, English-only candidate pool, automatic selection targets, and visible-result policy no longer allow stale non-English preferences to hide English results/reintroduce secondary foreign languages | No universal external/native player certification; unknown embedded languages are excluded rather than guessed |
| Downloads returning to zero | Earlier non-destructive resume/prefix comparison retained. Now allow framed chunked whole responses, publish actual final byte total only after clean completion and sink verification; reject partial Content-Range without known resource total | Close-delimited/unknown-length non-chunked responses still rejected. Ignored ranges require prefix replay. Changed resources fail without erasing bytes. Advanced HLS variants and device/network interruption behavior not certified |
| Supplied Dune remux playback | Earlier timeout/watchdog/same-source recovery changes retained; CloudStream can now use host buffer policy | URL not reproduced. Actual network throughput/codecs/hardware decoding on Moto G85 remain unmeasured; no assertion playback is fixed |

## Review and verification limits

- Performed targeted source/control-flow/signature inspection and `git diff --check`, not a whole-repository certification.
- Added/updated focused test sources for stream subtitle header retention, English-only filtering with stale/secondary preferences, and the four-engine selection cycle. **Tests were not run.**
- The user explicitly authorized the latest APK build. No test workflow or emulator run was started.
- Glass Background, independent player-theme implementations and preference defaults were not changed. PiP remains default OFF, Chapters default ON. No user-data migration/reset was introduced.
- Earlier library/provider-browser/search/backup/downloads-navigation requirements were not revalidated end to end here.

## Before calling the request fulfilled

1. Complete upstream UI/settings/gesture/generator feature mapping and integration; embedding the engine plus advanced bridges is not full parity.
2. Finish outstanding playback/download/provider/attachment compatibility and validate actual runtime paths.
3. Build/signing acceptance for `2e8e5dc` is complete via run 46471373477; do not confuse it with runtime acceptance.
4. Distinguish successful packaging from hardware/provider behavior; physical-device and live-service verification remain outstanding.
