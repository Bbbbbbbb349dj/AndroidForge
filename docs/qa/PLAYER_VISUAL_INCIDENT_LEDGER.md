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
