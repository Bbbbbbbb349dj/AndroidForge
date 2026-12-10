# Build351 deadline candidate delivery

**Unvalidated test candidate, not stable production.** Built and published within the user's15-minute window; not all reported defects fixed.

- [Signed ARM64 APK1.49/code351](https://github.com/Bbbbbbbb349dj/AndroidForge/releases/download/nuvio-player330-build351-apk/Nuvio-Player330-v1.49-full-arm64-v8a-release.apk)
- [Matching source ZIP](https://github.com/Bbbbbbbb349dj/AndroidForge/releases/download/nuvio-player330-build351-apk/Nuvio-Player330-v1.49-source.zip)
- Source `1beabdedc0f720d835c7c06429113eb3cbef9048`.
- [Build48519863195 SUCCESS](https://github.com/Bbbbbbbb349dj/AndroidForge/actions/runs/48519863195): assembly, pinned signer/package/version/ARM64 native and alignment checks, source/license packaging and publication passed.
- APK124,001,645bytes; GitHub asset SHA256 `96031b1f4d2b12eec30a625fcf18838b71f8f2bcb98ca7fc8c2168a68084187f`.
- Source ZIP70,329,729bytes; SHA256 `331af30d924528cc1b9c48de566fdbe56fd1101d09a7c5c8bca22ef08ea76255`.
- Existing package `com.nuvio.enhanced.player330`; pinned signer `f479533b52291231db00988808c2d47250b5999490d1aed9ddb0adc4b308c831`. In-place update; do not uninstall or clear app data.

Included: content-sized/centered status capsule and canonical VLC local-file URI handling. Actual paused Wi-Fi/two-line capsule after-image on intermediate QA app d80acc6 was viewed and presented; no exact-final-ARM64 runtime acceptance. A local frame/subtitle rendered after URI repair, followed by emulator lag error. Displaced-video report not reproduced on the tested fixture; warning-repeat report not yet reproduced/verified. Both remain open, warning functionality unchanged. Emulator lag/stall also unresolved. Five source preservation guards pass in the signing job; broad local QA discovery52tests has4failures/3errors and is not represented as a full-suite pass.

See [change notes](BUILD351_CHANGELOG.md) and [incident ledger](../qa/PLAYER_VISUAL_INCIDENT_LEDGER.md). Later documentation-only commits do not change the APK's source identity above.

## Follow-up: user reports Android says package appears invalid

Actual cause on the user's phone remains UNKNOWN; do not recommend uninstall/data clearing or substitute a new signing key. Added exact-published-binary Android package-manager diagnosis, not another rebuilt surrogate.

[Exact APK install run48526477248 SUCCESS](https://github.com/Bbbbbbbb349dj/AndroidForge/actions/runs/48526477248), infrastructure sourcec7c3dfe: downloaded the published350/351 artifacts and verified their pinned SHA256 values, certificates, ZIP integrity and alignment. Disposable API36 x86_64 emulator advertises arm64-v8a through libndk_translation. Normal `adb install --no-streaming -r` (no forced ABI, downgrade, uninstall or data clearing) returned **Success for350, then Success for351 upgrade**, and installed-package readback confirmed351. Signed certificate is the same pinned Player330 certificate. This establishes installation on that emulator, NOT the user's physical phone, playback quality, or a fix for the reported installation failure. User asked for downloaded-file size/Android version to distinguish transfer corruption from device or installed-package conditions.
