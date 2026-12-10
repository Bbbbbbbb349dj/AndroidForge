# Player visual incident — evidence ledger

## Contract and environment
- User-supplied SKILL.md (Visual UX QA v3.0, 426 lines) read completely. No feature deletion; actual screenshots must be viewed before visual acceptance.
- Target: published Player330 1.48/code350, APK source 067726d854070bde367cb0241266414bc032242c. Fresh API36 x86_64 emulator interaction session requested in run48502287276. Emulator is not the user's physical Moto g85.
- Approved comparison available in Git: Build346/v1.44, f3188e0d8cac5c6763df1436bec55564c103e63a; matching QA build requested. No Raja Ji repository/build identity is assumed.
- Local adb/Java/emulator absent. Available runtime path: existing repository-authenticated Actions emulator interaction console; real screenshot images transported via GitHub checks. Tool availability is not yet runtime acceptance.
- Workspace had stale base-only Git metadata although persisted files matched the published branch. Original status and binary tracked patch saved under .cache/vux-session; branch/index reconciled to existing remote318f097d without replacing worktree files. Six AppFeaturePolicy files omitted by snapshot's build-directory exclusion were restored verbatim from HEAD. No app implementation changes yet.

## VUX-001 — displaced/clipped video, giant upper black region (P1)
- Intent: watch an episode, with the video as the primary centered content; controls should overlay without moving it.
- Actual visible evidence: opened the entire user PNG Screenshot_20261210-133011_Nuvio Player 330.png using image viewer. In the 1568x706 landscape image, the visible picture starts approximately x250/y292, spans to x1193 and reaches the lower screen edge. Top black region is conspicuous; lower part appears clipped. Left/right empty margins are visibly unequal. True surface bounds, backend, original raster and selected resize behavior cannot be established from the screenshot alone.
- Impact: watching resembles a misplaced cropped inset behind full-screen controls, rather than intentional symmetric letterboxing.
- Reference comparison: pending actual Build346 runtime comparison using identical authorized fixture.
- Root cause/origin: UNKNOWN until reproducing and inspecting actual owning bounds. Prior raw geometry tests are insufficient evidence.
- Repair/retest acceptance: known-corner/circle test pattern centered without distortion in Fit, deliberate symmetric crop in Zoom, no shifts when controls/menu/metadata change; inspect screenshot images for each state. Preserve all engines/modes/manual zoom/subtitles.
- Status: FAIL (user screenshot); fresh runtime reproduction pending.

## VUX-002 — oversized, off-center status capsule (P2)
- Intent: glance at network/time/battery/end time without distracting from the episode.
- Actual visible evidence: capsule runs approximately x957..1535 at y95..122; LTE/time/battery/end-time group occupies the left portion, leaving unused outlined width at right. Back button sits above the right end. This is not balanced content alignment.
- Impact: visibly unfinished alignment; wastes space and distracts from primary content.
- Reference comparison: pending matched Build346 screenshot; retain custom status feature even if reference predates it.
- Root cause/origin: UNKNOWN until runtime/owning layout inspection. No speculative aesthetic replacement.
- Repair/retest acceptance: original approved top-right anchor, content-sized or correctly centered group, balanced padding/baselines, no back/metadata/cutout collision; LTE/Wi-Fi/long text/font scaling cases.
- Status: FAIL (user screenshot); fresh runtime reproduction pending.

## VUX-003 — content warning repeats on focus (P1)
- Intent: read the intended warning, then watch without repetitive interruption when operating controls.
- Actual evidence: user report, not yet independently reproduced. Screenshot does not establish which warning presentation is meant.
- Impact: repeated warning interrupts viewing/control tasks.
- Reference timing/duration/dismissal/eligibility: pending actual operation; do not infer once-per-install or globally suppress warnings.
- Root cause/origin: UNKNOWN. Investigate only after actual operation; distinguish focus, resume, READY, composition and content/session changes.
- Repair/retest acceptance: initial eligible playback still shows warning; at least10 focus/control cycles, menus, pause/seek, background/rotation/PiP and same-content source changes do not spuriously replay it; next eligible content/new logical playback still does. Check stale timers/rapid switches.
- Status: NOT TESTED (reported defect).

## Additional observed items (not a redesign brief)
- The screenshot includes two end-time presentations with differing12/24-hour formatting, and repeated1080p information. These are secondary observations, not permission to remove existing controls/settings. Compare approved behavior before altering.
- Back button and center playback controls remain visible; lower toolbar contains Sources, Zoom, Subtitles, Audio,1080p, Local file, overflow. Preserve every action.

## Preservation inventory — initial screenshot/source discovery scope
Visible: episode/title metadata, source/codec/resolution/audio/language badges, status overlay, back, seek±10, play/pause, end time, timeline/time labels, Sources, Zoom, Subtitles, Audio, quality, Local file, overflow.
To discover by actual operation/source inventory after launching: overflow actions, gestures, control themes and preferences, warning eligibility/dismissal, all engine choices, PiP/lock/orientation, subtitle controls, source/download/offline behavior and main navigation screens. Untouched/untested is not PASS.

## Release gate
All three named defects require independent before/after runtime evidence and visual review. No release is approved by this ledger. Fresh runtime, feature inventory completion, reference comparison, repairs and final-build regression coverage are PENDING.

## Runtime journal — current source067726d8, session48502287276
- Real API36 emulator, 1080x2400 portrait /2400x1080 landscape, density420, synthetic guest data. QA application ID com.nuviodebug.com; this is matching app source, not the signed arm64 release package. No user data accessed/cleared.
- Launch → Who's watching → Add Profile → name VUX QA → save → Home. Viewed actual image for each observed stage under `.cache/vux-session/48502287276/`. Cold profile chooser initially had no profile tiles, then loaded Add Profile normally. Creation and Home succeeded.
- Home: primary intent resume an episode. Continue Watching cards and navigation visible; top carousel indicators were at system-bar height with its artwork above the viewport (e07bcf99-00, viewed). Whether approved layout/restored-scroll behavior versus defect remains unknown. Do not redesign Home during player repairs.
- Resume Orbit Station → dismissed Android's standard first-use immersive prompt → Playback error, “VLC decoder failed after hardware/software recovery.” Viewed bc0ba30c-00. Harbor Lights resume repeats the error (3d66de5e-01, viewed). Core local watching impossible on these seeded entries; not a geometry pass. See VUX-004.
- Downloads tab opened normally, showing seeded paused engine-batch entries, Open Video/Add Folder/settings/resume actions and bottom navigation (353cb798-01, viewed). No download removed or resumed. Full queue functionality untested.
- Search → dismiss keyboard → Quiet Ridge details. Catalog/cards and title/detail/artwork/play/download/external/library actions visible (5911ef8e-01 and0d3c63e3-01, viewed); next intent play a non-downloaded fixture to isolate network versus local playback.
- Reference48503748775 reached emulator launch step; image not yet available. No actual reference comparison achieved yet.

## VUX-004 — local VLC playback fails on file:/ URI (P1)
- Intent: watch an existing downloaded episode by tapping Continue Watching.
- Actual: local playback fails after hardware/software recovery attempts; misleading decoder error. Image bc0ba30c-00 and logs identify VLC rejecting `file:/data/user/0/com.nuviodebug.com/files/downloads/qa-1.mp4` as an invalid MRL. Harbor Lights repeats it.
- Impact: cannot watch these local downloads in the current selected backend. Source/decoder error categories need distinguishing; do not silently change backend.
- Investigation: local URI producer/consumer normalization and fixture parity; file existence and matching reference still to verify. The logs establish URI parsing failure, not a broken codec or the screenshot's geometry cause.
- Origin: UNKNOWN pending comparison with346 and previous changes.
- Acceptance: same local item plays using VLC, tracks/progress/download entry retained; encoded paths/content URIs/network streams remain supported. Rebuild/install/operate after a repair.
- Status: FAIL (runtime); not repaired.

### VUX-004 pre-edit preservation inventory / bounded repair
- Existing local URI contract accepts raw absolute paths, Java `File.toURI()` (`file:/...`), Android `Uri.fromFile()` (`file:///...`), and content-provider URIs. Network URLs/headers and selected engine must remain unchanged. VLC's same helper feeds video/audio media and subtitle slave URLs; preserve descriptor lifecycle, retries, source selection, callbacks and progress.
- Source inspection after the failed user journey: VLC helper passes any URI with a scheme through unchanged. This leaves Java file:/ paths in the form VLC rejected. Conservative repair: canonicalize only authority-free absolute file URIs with Android Uri.fromFile; do not alter content/http(s) or authority-bearing URIs. Add encoded-path/no-double-encoding regression tests. No decoder/queue/schema/control/preference changes.
- Build346 matched synthetic network fixture observed after dismissing first-use immersive help (3cff19f5-00, viewed): centered full-height Fit pattern with equal left/right bars; readable glass control bar. Target stream also initially centers Fit (ac787b92-00, viewed), so this network fixture does NOT reproduce VUX-001. It is640x360 despite the fixture stream's “1080p” label. No resolution inferred from that label.
- Target streamed task later failed “Video renderer stopped producing frames while the playback clock advanced” (07e3b9c4-00, viewed). Native hierarchy shows Media3 then, unlike the VLC local failures. Screenshot capture/diagnostic commands also timed out on both emulators. Decoder stall versus emulator GPU/capture overload is not yet distinguished; do not label fixed or physical-device behavior.
- Target settings navigation operated: Profile → scroll → Playback → Player interface; observed Player/Stream selection/Up next/Skip segments/interface/Audio/Subtitles/Video/Buffer/P2P routes. Interface includes Legacy layout, title artwork, glass backgrounds, cutout avoidance, skip buttons/end time, button customization/loading overlay. No settings removed. Runtime warning/status/custom toolbar/engine menus still pending; source inventory confirms all retained by the proposed URI-only change.

## Repair loop 1 — VUX-004 local-file URI boundary
- Implemented a715bb7; helper normalizes only absolute, authority-free file URIs and raw paths. Added 3 Robolectric tests covering Java/Android representations, Unicode/encoded delimiters/idempotency and unchanged provider/network/authority URIs. Focused host run48508564620 at0265b2c:53tests,0failure/error/skip, including all3new cases. Compilation/tests are supporting evidence, NOT visual acceptance.
- Rebuilt actual x86_64 QA APK in48508284557 (sourcea715bb7), installed/launched fresh disposable API36 guest; profile created normally. Operated Home → Orbit Station local resume → dismissed immersive help. Unlike the old immediate invalid-MRL error, a real pattern frame, English sidecar subtitle and advancing position~00:59 were visible. Viewed deb2caee-00. Therefore the URI rejection is remedied for this seeded local file, not every local-file/provider case.
- **Overall local playback NOT PASS:** subsequent “VLC severe playback lag: sustained low rendered frame rate” blocked continued playback. No backend switch or lag-detector suppression was used as a repair. See VUX-005. More local raw/encoded/content-provider paths and in-place upgrade retention remain NOT TESTED.
- Small actual viewed evidence images preserved under docs/qa/evidence/player-visual-incident/. These are unedited emulator captures, not mockups. Session records/logs retain original Actions run identities; .cache copies are scratch, not durable evidence.

## VUX-005 — sustained playback/renderer stall in QA emulator (P1)
- Intent: continue watching the local or streamed fixture, not merely open its first frame.
- Actual: repaired-source local VLC reads media and renders a frame/subtitle, then stops with severe-low-frame-rate error; current-source streamed Media3 previously stopped with clock-advancing/no-frames error. API36 SwiftShader and capture/ADB timeouts also occurred, including Build346 reference emulator becoming ADB-unreachable.
- Cause: UNKNOWN. Application rendering versus emulator/GPU/resource conditions has not been isolated. No assertion of physical Moto behavior or smoothness is justified.
- Status: FAIL in this emulator; physical-device applicability unverified. Do not remove error/recovery functionality to hide it.

## VUX-002 runtime reproduction / pre-edit diagnosis
- Operated target settings: enabled Legacy layout, enabled existing Enhanced → Player → Player status overlay. Left warning setting enabled. This matches the relevant original-header family, without adding a new theme. At completed fixture (70712310-00, viewed), status outline spans roughly x395..615 in960px capture; network/time/battery occupy only x402..548. Conspicuous blank remainder at right. With end-time present it wraps into this same constrained slot (fd1a8497-00 hierarchy; image was loading, so not a visual verdict).
- Target stream Fit, Stretch and Zoom actual captures were viewed. Fit shows equal pillarboxes; Stretch fills and intentionally distorts; Zoom fills/crops symmetrically. These640x360 Media3 fixtures do NOT reproduce the user's displaced video. VUX-001 remains open for other engines/modes/media/lifecycle conditions.
- Confirmed owning status cause: Surface directly receives Row.weight's exact minimum width; FlowRow is start-aligned, so the outline fills its reserved slot rather than sizing around visible items. Source blame attributes weighted slot + FlowRow changes to previous repair75809be1 (header integrationa81dd37). These earlier edits are accountable for this regression; it is not an approved redesign.
- Bounded status repair: loosen only the Surface's forced minimum width via wrapContentWidth(End), preserving the parent's slot/anchor, then center each wrapped line and vertically align items. Retain all network variants, clock, charging/unknown battery, speed-adjusted end/remaining time, padding/font/border/color/settings and header actions. No video geometry changes. Rebuild and inspect actual installed result before accepting.

## Reference/tooling updates
- Original upstream identity obtained from this repository README, then verified via public GitHub API: NuvioMedia/NuvioMobile, GPL-3.0, published1.0.1, tag commit3cfc311b494f25213f5b95a3afdfa619b83ceb50. No Raja Ji identity guessed.
- Added isolated original-release runtime workflow: download original author's x86_64 APK, no rebuild/resign, verify packagecom.nuvio.app, fresh separate emulator, no release-data/pref seeding. Initial startup48509588047failed before ready; log recovery48510285825alsofailed (sandbox artifact redirects EOF). Removed a potentially early-exiting aapt|grep pipe and added direct startup diagnostics; rerun48510774644 reached real original welcome screen, viewed ready image. Chose Continue Without Account; initial Who's watching screen still loading. Original player comparison pending, not parity.
- Build346 session48503748775became ADB-unreachable; bounded reboot attempt failed at emulator guard because ADB unavailable. Stopped its console after preserving viewed comparison. This is a concrete limitation, not passing lifecycle coverage.
- Existing substring selector matched external-player action when the main button had changed to Watch Again; this caused an unintended synthetic Google Photos launch. Returned using Back without browsing unrelated data, then explicitly used observed Watch Again route. Added optional exact selectors in QA console; no app behavior changed for this tooling correction.
- GitHub dispatch capped at25inputs; routed original-reference mode using existingqa_source discriminator rather than expanding the interface. No production release jobs invoked.

## Deadline build351 / additional actual operation
- User requested an APK within15minutes; packaging source1beabdedc0f720d835c7c06429113eb3cbef9048 via48519863195. This is a signed ARM64 **unvalidated test candidate**, not stable production. Source preserves existing Player330 signer/package; no uninstall/data clear. Version1.49/code351 avoids confusion with rejected350. No claim that every reported issue is fixed.
- Removed the candidate workflow's stale unchanged-app assertion against f9601ae5 because351 contains the new URI/status repairs, and removed its inherited current-source test claims. Five current source preservation guards are run instead; this is explicitly NOT a substitute for runtime acceptance. Supporting historical URI host53/compile results retain their actual identities.
- Original Nuvio1.0.1 session48510774644: created VUXQA normally, installed qa/fixtures/warning-addon through ordinary Addon URL UI (40d9fb2c-00, viewed), browsed actual Home/details/source list and played generated pattern (dafa335b-00, viewed). Frame visible and centered, full height with equal pillarboxes. Later encountered mpv loading/server-unavailable error (a4cd0cc1-00); switched using real ExoPlayer confirmation (60d620b9-00/bd5ba6fe-00), reached03:00/03:00. This does NOT establish sustained smooth playback or warning semantics. No real warning presentation captured; VUX003 still NOT TESTED, warning feature unchanged.
- Fresh candidate emulator48514515431, pinned app sourced80acc6, infrastructure7640d6a: normal profile creation then Home→Quiet Ridge→Play→QA Synthetic stream. Explicit fixture status/Legacy toggles are QA inputs, NOT app defaults. Initial screencap timeout7576c2d4-00; subsequent actual1b4ac1d0-00 image VIEWED: centered full-height16:9 pattern, equal pillarboxes, encoded clock01:51. Controls hidden, so this cannot accept the capsule repair. ADB hierarchy capture failed. Back15d0b790-00 returned to source list. No screenshot-based FPS claim.
- In-place installationff197d15 in old48502287276 returned Android install Success/data retained, but all subsequent capture/ADB operations failed. Old tool reported workflowfc82ad5, not actual APK source;7640d6a now reads artifact source-sha.txt and optionally rejects an unexpected source. Stopped old session rather than treating successful session exit as acceptance.
- Current local source guards: test_original_ui_preservation3/3 and test_player_stability_regressions2/2 pass. Broader qa discovery52tests **FAIL:4failures,3errors**. Observed failures include obsolete requirement to restore rejected3style presets, obsolete VLC-engine-removal expectations, two previously truncated evidence XML files, and other source-contract mismatches. No tests or functionality deleted/disabled to make green. This is NOT a full-suite pass.
- VUX001 remains OPEN (reported displacement not reproduced on tested fixture); VUX002 CODE ONLY pending viewed after capsule; VUX003 NOT TESTED; VUX004 bounded URI rejection remedied with sustained playback FAIL; VUX005 emulator lag/stall unresolved. Exact-final-ARM64 smoke/upgrade/physical Moto and full preservation matrix NOT TESTED.

### VUX002 after-image finally obtained and viewed
- a2a6945d-00 in48514515431, app sourced80acc6, VIEWED actual paused frame at00:32/03:00. Wi-Fi/10:04AM/battery100% first row and speed-adjusted end/2m remaining second row; capsule now content-sized at roughlyx454..613 on960px capture, lines centered, no old blank right remainder. Title/back and all six header icons remain visible; glass controls and independent centered video retained. Durable actual image: `evidence/player-visual-incident/status-repair-paused-fit.jpg`, also presented to user.
- **Bounded runtime PASS for this Wi-Fi/two-line landscape capsule state on the intermediate QA build.** Not exact final ARM64 acceptance. LTE/charging/unknown-battery/long remaining labels/large fonts/second aspect still NOT TESTED. No claim that the user-reported giant black block is fixed: centered fixture did not reproduce it. a2a6945d image and4ebd9a63 image show the same paused encoded00:32.625 frame with controls shown/hidden and unchanged picture bounds; this supports this single overlay-independence case, not all renderer modes/lifecycle.
- Full qa source guard failure IDs additionally include `test_new_identity_requires_an_explicit_gradle_opt_in` and `test_signing_backup_is_encrypted_and_pinned_identity_is_not_regenerated` in test_recovery_packaging. These failures were recorded rather than altering tests. APK signing still must pass the actual pinned-certificate verification in the build job.
