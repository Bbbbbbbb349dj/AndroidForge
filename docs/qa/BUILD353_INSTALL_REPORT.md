# Build353 device-reported invalid-package investigation

The user reports Android's “App not installed as package appears to be invalid.” This remains unresolved on the user's phone; do not dismiss it based on emulator success.

## Exact published artifact checked
- v1.51/code353, package `com.nuvio.enhanced.player330`.
- 124004654 bytes; SHA256 `620dce811e8bfe54bf17ecd0bcb3b1a8cabdef596f222baf0b3d344ab12b11be`.
- Workflow48543908817 at658f5bd: SUCCESS.
- Downloaded published351 and353, checked pinned hashes, ZIP integrity, pinned signing certificate, package/version, ZIP alignment and v2/v3 signatures.
- Actual normal Android package-manager install (`adb install --no-streaming -r`) of351: Success. Exact353 installed over351: Success. Installed package/version readback gate succeeded. No uninstall/data clear/forced ABI/downgrade.
- API36 x86_64 emulator with ARM64 translation; **not the user's physical phone**. No playback certification or physical-device data-retention claim.

## Still needed
Phone model/Android version, currently installed app version, downloaded APK size; if necessary, exact package-manager failure code from that device. Generic installer wording alone cannot distinguish a truncated download, device incompatibility, conflicting installed package/signature, downgrade, storage or other device-specific rejection. No causal diagnosis yet. Keep existing app installed and do not clear user data.

Evidence: https://github.com/Bbbbbbbb349dj/AndroidForge/actions/runs/48543908817; check `player330-build353-exact-install` includes original package-manager output.
