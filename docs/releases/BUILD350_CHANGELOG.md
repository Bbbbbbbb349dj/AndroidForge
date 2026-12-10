# Player330 1.48 (350) — narrow stability corrections

This update follows Build349 r2 without another redesign or subsystem rewrite. Package, pinned signer, original Nuvio UI, downloader and existing user stores are retained. Install over the existing Player330 app; do not uninstall or clear data.

## Corrections
- Reading a CS3 extension's settings capability no longer reloads its active provider solely because the Activity changed. Native callback-only gear and actual settings callback behavior are retained.
- Plain-text subtitle position/alignment overrides group blocks at their effective anchor before measurement, preventing overlapping blocks while preserving spans and authored anchors when no override is selected.
- mpv forced ASS margins require explicit ASS customization rather than overriding authored layout unconditionally.
- A reproduced mpv ultrawide Zoom error is corrected: 840x360 in a 1080x2400 viewport now reads back 5600x2400, not 5610x2400. Native intended display pixels are scaled once instead of expanding a rounded FIT rectangle. Decoder-output/surface changes reapply the calculation; other modes clear the extra scale.

## Verification before signing
Tested app-logic source: `f9601ae55e074ca9afd608f066b75c84d264f4cc`.
- 50 focused Kotlin/Robolectric tests: zero failures/errors/skips — https://github.com/Bbbbbbbb349dj/AndroidForge/actions/runs/48488274688
- All four API36 x86_64 engine resize matrices passed (Media3, VLC, libmpv, Android Native) — https://github.com/Bbbbbbbb349dj/AndroidForge/actions/runs/48488270402
- The matrix checks decoded playback/native geometry, four modes, portrait/landscape, source transitions, controller/session/selected-track retention, progress and manual crop. It does not inspect rendered subtitle pixels.
- Local original UI/body/source-contract guards passed. The signing workflow refuses app-logic differences from the tested source above and verifies the actual APK package/version/ARM64/signature/alignment.

## Limits
This is not full-app or physical ARM64-device certification. PiP/reverse landscape, adaptive-stream device behavior, every subtitle format/style, third-party native extension dialogs, and an actual on-device upgrade remain unverified. The first VLC attempt timed out on source readiness; two subsequent runs passed without a speculative VLC production change. That intermittent timeout is recorded, not asserted resolved. VLC live arbitrary styling and Android Native rich sidecars/secondary/delay retain the previously disclosed limitations.

See `docs/playback/PLAYER_STABILITY_FOLLOWUP.md` for the failure-to-fix trace and scope. This release supersedes Build349 r2; no universal “no bugs” guarantee is made.
