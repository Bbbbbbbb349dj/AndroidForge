# Build350 delivery

- [Signed ARM64 v1.48 APK](https://github.com/Bbbbbbbb349dj/AndroidForge/releases/download/nuvio-player330-build350-apk/Nuvio-Player330-v1.48-full-arm64-v8a-release.apk)
- APK source commit: `067726d854070bde367cb0241266414bc032242c`.
- [Matching source ZIP](https://github.com/Bbbbbbbb349dj/AndroidForge/releases/download/nuvio-player330-build350-apk/Nuvio-Player330-v1.48-source.zip).
- APK size: 124,000,364 bytes. GitHub release-asset SHA256: `c18b56543619fa80e96db3d4c220bb4eac0257bb499708ef42edd80a14c711e9`.
- Source ZIP SHA256: `2cc2ce90ac2f7c1b670786519d511c5c9f1a00e9784a1044a7d5f0a5e69f47d7`.
- Package/version: `com.nuvio.enhanced.player330`, 1.48/code350.
- Same pinned signing certificate: `f479533b52291231db00988808c2d47250b5999490d1aed9ddb0adc4b308c831`.
- [Successful assembly/package/signature/ABI/alignment verification](https://github.com/Bbbbbbbb349dj/AndroidForge/actions/runs/48490498696).
- The release workflow required both successful regression runs and verified no app-logic differences from tested source `f9601ae55e074ca9afd608f066b75c84d264f4cc` before signing. Only version/publication/documentation changes follow that tested source.
- [50 focused host tests: 0 failures/errors/skips](https://github.com/Bbbbbbbb349dj/AndroidForge/actions/runs/48488274688).
- [All four API36 emulator resize methods passed](https://github.com/Bbbbbbbb349dj/AndroidForge/actions/runs/48488270402): Media3, VLC, libmpv, Android Native. Includes portrait/landscape, four modes, source changes, retained session/controller/tracks/progress and manual crop. These are native readbacks, not rendered-pixel inspection or physical ARM64 certification.

Narrow corrections and failure-to-fix trace are in [PLAYER_STABILITY_FOLLOWUP](../playback/PLAYER_STABILITY_FOLLOWUP.md); [release notes](BUILD350_CHANGELOG.md) retain all limitations. In particular, the first VLC source-ready timeout did not reproduce in two subsequent runs and is not claimed fixed. Individual CS3 dialogs, subtitle visual correctness across formats, PiP/reverse landscape, adaptive behavior on physical devices, and actual on-device upgrade remain unverified. Full-app bug-free status is not claimed.

Install as an update to the existing Player330 package; no uninstall or data clearing. No new interface or downloader replacement was added. The follow-up changed the CS3 capability lookup, Compose subtitle block grouping, mpv authored-ASS margin opt-in and reproduced ultrawide Zoom mapping, plus tests/diagnostic evidence and release metadata.
