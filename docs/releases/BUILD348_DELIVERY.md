# Player330 build348 revision 2 delivery — INCOMPLETE / UNTESTED

## Exact installable artifact

- APK: https://github.com/Bbbbbbbb349dj/AndroidForge/releases/download/nuvio-player330-build348-r2-apk/Nuvio-Player330-v1.46-full-arm64-v8a-release.apk
- Release: https://github.com/Bbbbbbbb349dj/AndroidForge/releases/tag/nuvio-player330-build348-r2-apk
- APK source commit: `84ddf75dc5bdf6c69fec12f3ee75421bedea0ee7`.
- Version: 1.46 (348), ARM64, package `com.nuvio.enhanced.player330`.
- APK bytes: 124516235.
- APK SHA-256: `738bfbc8294825849b376a1fe64b8495083afcd678bc191fee7a15cafbe62592` (release asset digest).
- Unchanged signing certificate SHA-256: `f479533b52291231db00988808c2d47250b5999490d1aed9ddb0adc4b308c831`.
- Matching source archive and signature/package/alignment records accompany the release.

## Evidence and publication history

Run https://github.com/Bbbbbbbb349dj/AndroidForge/actions/runs/48426594330 compiled and assembled the signed APK, verified its package/version/signer/ABI/native packaging, packaged VideoLAN source/license materials and uploaded the verified artifact. Its overall status is failure **because publication collided with the superseded build348 release**, not because compilation failed.

Run https://github.com/Bbbbbbbb349dj/AndroidForge/actions/runs/48429291698 successfully recovered that exact artifact, checked its existing SHA256SUMS and BUILD source identity, independently reverified the APK signature/package/version, and published revision 2. It did not rebuild the app or run tests. The exact-source release was precreated using authenticated `gh`; repository GITHUB_TOKEN could upload to it but could not create a new release targeting the older artifact commit. Workflow-only commits after the APK source add this recovery path; they do not change the packaged application.

The unqualified `nuvio-player330-build348-apk` release is the earlier `a6cae34177f9e395a0ec6566b587f6f3f2f3f56b` artifact. Use **build348-r2-apk**, not that superseded artifact. Both have version code 348; revision 2 preserves the package/signer and does not require uninstalling or clearing user data.

## Implemented source areas

- Discover modes, real catalogue integration, preference/exclusion feedback and recommendation foundation: `composeApp/src/commonMain/kotlin/com/nuvio/app/features/discovery/`.
- Actual elapsed viewing ledger and statistics: `composeApp/src/commonMain/kotlin/com/nuvio/app/features/insights/` and player recorder integration.
- Compact title actions: `composeApp/src/commonMain/kotlin/com/nuvio/app/core/ui/TitleQuickDetailsSheet.kt`.
- Profile-local queue: `composeApp/src/commonMain/kotlin/com/nuvio/app/features/queue/`, discovery persistence, Profile/root/player integrations.
- Subtitle geometry/settings: common `features/player/SubtitleViewport.kt`, `StyledSubtitle.kt`, `SubtitleAppearance.kt`, `SubtitleAppearanceControls.kt`.
- Android renderer integration: Android `features/player/AndroidSubtitleViewport.kt`, `PlayerEngine.android.kt`, `AndroidNativePlayerSurface.kt`, `VlcPlayerSurface.android.kt`, `VlcSubtitleVideoLayout.kt`, `aiostreams/`.
- Native ASS compositor safety: `androidApp/src/main/cpp/ass_surface.c`.

## Not a completion or runtime certification

No formal test suites, emulator sessions or device playback verification were run. Compilation/package/signature success does not prove the subtitle fix visually correct on any engine. All four engines, rotation/cutouts, Fit/Zoom/Stretch/Original/manual zoom, font changes and supported embedded/external subtitle formats still require device validation. VLC's native authored-ASS arbitrary vertical override and live style/font parity remain limited; physically oversized blocks are not shrunk automatically.

The full Eclipse handoff is **not complete**. See `BUILD348_CHANGELOG.md` for the remaining Profile/player/source-selection/CW/recommendation/statistics work and `../nuvio-eclipse/SUBTITLE_VIEWPORT.md` for the subtitle root-cause review and native limitations. Existing Home, package/signer, downloads, addons and stored data were preserved by source intent; preservation has not been certified by runtime testing.
