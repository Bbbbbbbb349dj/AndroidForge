# Player330 v1.51 / build353 — latest repair APK

User-requested signed ARM64 build of the current repair source. **Playback/runtime acceptance is incomplete; this is not a stable-production certification.**

## Repairs included since build351
- Video rendering layer explicitly matches the full player viewport; controls, metadata, subtitle/status overlays retain their independent layout.
- Warning presentation is scoped to logical profile/playback/content/episode identity, not focus, backend, source URL or network changes. Original warning appearance and duration retained; runtime-owned dismissal and stale-callback guards added.
- Engine source-override reset no longer runs again inside the backend-keyed subtree.
- Native Media3/VLC counter windows report actual backend input/render/drop deltas to in-app logs and Android logcat, without treating display refresh or playback-clock movement as video FPS.
- Existing local VLC URI and centered network-status capsule repairs retained.

## Preservation and evidence
- Same package `com.nuvio.enhanced.player330` and pinned Player330 signing certificate required by packaging verification. No uninstall, data clear, database rollback or engine replacement.
- All existing backends, resize modes, controls, settings, download paths and original UI retained.
- Repair source3c1e434: focused Android host run48534360748 passed57 tests, including4 warning gate tests. Telemetry source dca8646 compiled in48536362903. These results are not final ARM64 playback acceptance.
- Runtime investigation encountered frozen video and an Android framework restart. A later sample retained identical boot/app IDs but had no fresh video-surface output. The severe playback problem is **not certified fixed**. Warning lifecycle, final geometry/resize matrix, physical-device playback and complete feature preservation remain unverified.
- Official VLC reference reached23.901 compositor video-surface buffers/sec on the synthetic fixture. This is not decoder-output FPS and does not establish Player330 parity.

## This build
Only signature/package/version/ABI/alignment and narrow source-preservation checks gate publication. No further emulator loop is required for this explicitly requested APK. Version1.51/code353 avoids collision with the separately queued build352 workflow. See `docs/qa/PLAYER_VISUAL_INCIDENT_LEDGER.md` for evidence and unresolved issues.
