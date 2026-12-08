# Interactive Android exploration — work in progress

This is an observation log, **not** an app-wide verification or release acceptance report.

## Environment and identity

- Disposable hosted KVM Android 16/API 36 Pixel 6, 1080×2400 at 420 dpi, x86_64 FullDebug.
- Debug package `com.nuviodebug.com`; release updates continue to target `com.nuvio.enhanced.player330` with the pinned existing release signer. No personal installation/account is involved.
- Original330 application source `7a3b07d37b32683f4d144ea22730f55beedf358c`, active baseline session Actions run `48008661786`.
- Interactive commands travel through authenticated repository checks. Arena's integration cannot create checks (HTTP403), so a lightweight Actions relay submits a **batch** of chosen actions to the same running emulator. It does not build, boot, or install per interaction. No ADB/Appium ports are exposed.
- The first attempt (`48006447927`) compiled/booted/installed but failed before interaction because the QA tooling targeted the release ID rather than Gradle's overridden debug ID. Corrected separately from application fixes.

## Actual observations

### Guest onboarding hides the next step

**Observed:** Continue Without Account → "Who's watching?", with no profiles and no Add Profile affordance. Manage Profiles reveals Add Profile; entering the name QA Explorer and activating Create Profile successfully enters Home. No credentials used.

**Evidence:** `evidence/player330-before/empty-guest-picker.jpg` and matching hierarchy; baseline commands `0dde7670`, `6b70e567`, `94adfcdd`, `9abc5f40` retain the full sequence in session evidence/checks.

**Cause:** ProfileSelectionScreen counted the Add Profile tile only when `isEditMode`, even for an empty profile list.

**Change:** Also show the tile when `profiles.isEmpty()`; existing populated pickers retain their behavior. **Rebuilt and revisited on API36:** run `48012372235`, application source `53c315ef3db6f6f1e67398629b1961a88cc5572b`, command `b8d46b3c`: Add Profile is visible immediately without Manage Profiles. Creating QA Explorer enters Home successfully. After image/XML: `evidence/player331-after/guest-add-profile.*`.

### Downloads label is truncated in five-tab phone navigation

**Observed:** On the API36 phone, the bottom tab reads "Downloa..." on both Home and Downloads. Other short labels are readable.

**Evidence:** `evidence/player330-before/downloads-navigation-label.jpg` and matching hierarchy (full accessible Downloads description retained).

**Cause:** The expanded floating bar reserves28dp at each side and each label reserves another4dp per side within equal-width slots.

**Change:** Expanded outer inset16dp and label inset2dp; the collapsed bar keeps its original58dp outer inset. **Rebuilt and revisited on API36:** run `48012372235`, same application source, command `cba85838-05`: selected Downloads label is fully readable. After image/XML: `evidence/player331-after/downloads-readable-navigation.*`. No player/decoder change made for this issue.

### Synthetic profile loads real UI content

After creating the local profile through the UI, Home displays three synthetic Continue Watching entries and six library items. Downloads lists one movie and two series, three actual local files totaling37.4MB. Library shows all six entries and category counts; Watching → Harbor Lights details → Back retained the one-item Watching filter in this round. This does **not** prove the separate reported category-change/reset problem is fixed.

Details showed the synthetic title/artwork/genre, Resume and Download affordances. The elapsed times in console observations include hierarchy and screenshot capture; they are **not** launch/performance benchmarks.

### Offline player capture anomaly, not a claimed playback result

With Wi-Fi and data disabled, tapping the local Harbor Lights download entered landscape and Android's first-use immersive-mode hint appeared. The next screencap timed out. Back returned to Downloads, and normal portrait captures recovered. A further attempt also timed out in screencap. No app crash was established and no playback pass/fail is claimed. SwiftShader/Vulkan interaction remains a possible environment cause, not a diagnosed application defect. Preserve existing good device playback rather than modifying decoders speculatively.

New infrastructure disables emulator Vulkan and retains hierarchy/logcat even if screenshot capture fails, so the next attempt can expose player/codec context instead of losing the entire observation.

## Fixture boundaries

Only generated video/audio, fictional artwork/titles and synthetic subtitle/skip metadata are used. No real OpenSubtitles account/key or CloudStream extension is configured. Synthetic subtitle success cannot verify either external integration.

Downloads storage accepts the legacy plaintext payload form and migrates on save (`PlaybackPrivateStorage.decrypt` explicitly supports it); real persisted playback data is still device-encrypted. No production encryption bypass was added for seeding.

## Still required

Further runtime exploration of player eight-action overflow/timestamps/material/settings; subtitles and downloaded episode/skip behavior; collections/folder layouts and import; remaining settings/search/navigation/orientation exploration; relevant after evidence; final signed release APK retaining the pinned Player330 identity. Compilation alone does not satisfy any of these runtime checks.


## Rebuild/revisit provenance

Updated x86_64 FullDebug compile-only run `48010177698` completed successfully. Session `48012372235` reused that APK/cache rather than rebuilding. Its newer console infrastructure is at `8c6a225b148c240bf942b596c3240d36a78e1069`; the **application** remains source `53c315ef3db6f6f1e67398629b1961a88cc5572b`. The two UI corrections above were actually observed again, not inferred from compilation.

Signed ARM64 code331 assembly was started separately in run `48013181026`, using the existing pinned Player330 release identity. It completed successfully and published the installable prerelease. Package/version, pinned signature, ARM64 and alignment verification passed. Public delivery hashes/URLs are in `docs/releases/player331-delivery.json`; no full-device validation is claimed.


### Offline player follow-up and fixture limitation

With emulator Vulkan disabled in the next session, screenshot capture worked. The local movie and episode played with Wi-Fi/data disabled; logs reported progressing PLAYING position, AVC/AAC tracks, and a selected English SRT track. The subtitle picker displayed both built-in external-SRT and Local cache groups. These observations establish local playback/track availability, **not** a rendered-cue or external-provider success claim.

At episode end, the controls and three-dot menu remained inspectable. Seven applicable primary actions (Sources, Fit, Subtitles, Audio, Quality, Episodes, Speed) fitted with a separate overflow button; Chapters had no applicable chapter data. Overflow included the disabled Local file download action rather than removing it. This does **not** yet exercise eight applicable actions simultaneously. The long Playback speed label still truncates visually and remains a minor known issue.

The synthetic skip button did not appear at6s in the paused episode. Source investigation found a **fixture error**: the generated video is120s, but the app intentionally treats durations below121s as service/error placeholders and suppresses skip actions. This is not evidence of broken offline skip logic. The fixture generator is being corrected to180s with matching persisted duration; no production duration guard is being weakened.

Updated player captures: `evidence/player331-after/offline-movie-playing.jpg`, `offline-episode-overflow.*`, `offline-playback-log-excerpt.txt`. Full recording and logs are preserved in session evidence, not committed as large video files.


### Collections and settings actually visited

The same updated session navigated Profile → Layout → Collections. The management page reported2 collections/6 folders, including QA Cinema Shelf and QA Evening Picks. Editing QA Cinema Shelf displayed Tabs/Rows choices, Pin Above Catalogs, Show All Tab, and the seeded folders with Poster/Wide artwork modes and one catalog source each. No personal or production collection was touched and no destructive action was used. This validates persisted schema/UI loading, **not** the full JSON paste/import interaction or every possible layout. Captures: `collections-imported-list.jpg`, `collection-editor.jpg`, and `offline-subtitle-picker.jpg` in the after-evidence folder.

The first updated session was ended normally so full PNGs/XML/logcat and the interaction recording could upload. A further session will reuse the exact same compiled app cache with corrected180s/chaptered synthetic media; another app rebuild is not needed. The repository has Issues disabled, so an issue-comment command transport was not available; no repository feature setting was changed. The authenticated lightweight grouped relay remains the available interaction channel.
