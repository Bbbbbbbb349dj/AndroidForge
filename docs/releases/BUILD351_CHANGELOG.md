# Player330 build351 / 1.49 — unvalidated incident repair candidate

Requested deadline build, **not a stable production release**. No redesign, removed feature, new package, replacement signer, data reset, decoder switch or error-detector suppression.

## Narrow repairs included
- VLC: canonicalize authority-free absolute local file URIs at the VLC input boundary. Preserve network/provider/header/subtitle contracts. Three new URI cases passed in the53-test focused host run48508564620. A real local frame and subtitle rendered after repair, followed by a severe playback lag error in the emulator; sustained playback remains unresolved.
- Player status capsule: release the weighted slot's forced minimum width; content-size the capsule and center wrapped rows/items. QA compilation48511716185 succeeded; runtime visual verification is in progress, not yet accepted.

## Unresolved / unverified
- User-reported displaced/clipped video and giant upper black region not reproduced in the tested640x360 Fit/Zoom/Stretch stream; no guessed geometry patch applied. Wider backend/media/lifecycle matrix required.
- Repeating warning on focus not yet reproduced against a real parental-guide response. Warning remains enabled and unchanged; no global suppression/cooldown hack.
- Renderer stall/lag and repeated ADB capture failures in API36 SwiftShader emulators. Physical Moto g85 playback not tested.
- No exact-final-ARM64 full-app runtime regression pass; settings, downloads, tracks, PiP, native CS3 extension-specific dialogs and all other existing capabilities remain in place but are not all retested.

See `docs/qa/PLAYER_VISUAL_INCIDENT_LEDGER.md` for actual viewed evidence and limitations. Signature/package/ABI/alignment verification in the build job is not usability acceptance. Install only as an in-place update to Player330; do not uninstall or clear data. This prerelease must not be described as stable or everything fixed.
