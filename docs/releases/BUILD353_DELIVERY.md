# Delivered: latest repair APK, v1.51 / build353

- Exact source: `67fa52da4b14669dbdac92f399f89242acaae4ca` (latest application repair source plus version/packaging only).
- Build: https://github.com/Bbbbbbbb349dj/AndroidForge/actions/runs/48541396717 — SUCCESS.
- Package/version/signature/native packaging verification, artifact upload and release publication steps: SUCCESS.
- Package: `com.nuvio.enhanced.player330`; build requires the existing pinned signer and refuses a mismatch. No replacement signing key generated.
- APK: https://github.com/Bbbbbbbb349dj/AndroidForge/releases/download/nuvio-player330-build353-apk/Nuvio-Player330-v1.51-full-arm64-v8a-release.apk
- Size: 124004654 bytes.
- SHA256 (GitHub release asset digest): `620dce811e8bfe54bf17ecd0bcb3b1a8cabdef596f222baf0b3d344ab12b11be`.
- Matching source, checksums, package/signature/alignment records, limitations and VideoLAN source/license materials: https://github.com/Bbbbbbbb349dj/AndroidForge/releases/tag/nuvio-player330-build353-apk

User explicitly requested this APK after disclosure that playback still freezes. No additional emulator testing was used as a publication gate. Not certified stable: final ARM64 continuous playback, physical-device installation and full warning/resize/lifecycle matrix remain unverified. Same package/signer supports an in-place update; do not uninstall or clear app data.

The superseded build352 job48538020663 was cancelled before publication so this build uses the actual current repair source rather than its externally pinned source. Active exploratory session48538945617 was instructed to stop; no further playback-repair changes were made during packaging.
