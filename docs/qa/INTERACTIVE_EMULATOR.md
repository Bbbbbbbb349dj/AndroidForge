# Adaptive Android36 product exploration

This is a **finite, interactive environment**, not an assertion suite or a live public ADB tunnel.
A hosted runner remains alive for many rounds: observe image + hierarchy → choose action → inspect result → adapt.
It cannot certify physical ARM64 playback, thermal behavior, or external provider accuracy.

## Start / observe / interact

Use the registered `build-nuvio-enhanced.yml` workflow on the current working branch:

```sh
gh workflow run build-nuvio-enhanced.yml --ref arena/3ce57ebf-androidforge \
  -f exploratory_qa=true -f qa_minutes=55 -f qa_baseline=false -f build_only=true
# Find its numeric run ID:
gh run list --workflow build-nuvio-enhanced.yml --limit 1
python3 qa/emulator_console.py receive --run RUN_ID --label ready --output .cache/qa-ready
# Read screen.jpg AND hierarchy.xml / observation.json before choosing actions.
python3 qa/emulator_console.py send --run RUN_ID \
  --actions '[{"op":"find_tap","text":"Library"},{"op":"inspect"}]'
# send prints a command ID; retrieve each numbered step:
python3 qa/emulator_console.py receive --run RUN_ID --label COMMAND_ID-00 --output .cache/qa-library
```

Commands: `launch`, `inspect`, `find_tap` (visible text/content-description + optional match index),
`tap` (native display x/y), `swipe`, `text` (plain QA input), `key`, `rotate`, `wait`, `relaunch`,
`offline`, `storage`, `record` (short clip), `record_start`/`record_stop` (navigate while recording),
`install_from_run` (reinstall an already-built same-branch QA APK without clearing data), and `stop`.
Commands are allowlisted; arbitrary shell/file writes/URLs are not accepted. Max25 actions per round.
Use small batches: failures halt that batch for inspection. A screenshot, UIAutomator hierarchy,
foreground activity and logs are captured after **every** action, including errors. Time spent dumping
hierarchy/capturing is included in reported round time; it is not an app-load benchmark.

`send` falls back to a lightweight Actions relay when the Arena integration lacks check-write permission.
Each relay submits one chosen batch to the same running environment, without a build/boot/install.
`qa_compile_only=true` compiles a replacement APK without interrupting that environment;
`qa_source=EXACT_SHA` reuses its cached APK when newer console infrastructure is dispatched.
The QA debug signer cache is not the production Player330 key. For same-session updates both QA APKs
must share this debug key; the first baseline session predates that cache. Never uninstall a user's app.

## Isolation and data

- KVM API36 google_apis x86_64, local ADB, UIAutomator2 tooling from the SDK,1080×2400/420dpi.
- Actual debug application ID is `com.nuviodebug.com` (the Gradle debug-variant override), distinct from every release package.
- Production source is built as an explicitly debuggable QA APK; no release/device equivalence claim.
- `baseline=true` builds original330 source7a3b07d. Otherwise builds the dispatched source commit.
- Generated test pattern+sine audio, subtitle cues and fictional title artwork; no downloaded commercial media.
- Disposable guest profile1, local catalog/meta/stream/subtitle fixture at emulator gateway10.0.2.2:8090.
- Seeded library statuses, Continue Watching, two collection imports with varied folder artwork/shapes,
  actual downloaded movie/episode files, subtitle sidecars, clearly synthetic offline segments and preferences.
- QA seeding requires `ro.kernel.qemu=1` AND `run-as` on the fixed QA package; it refuses physical devices
  and non-debuggable release packages. It never reads or writes a personal profile/account.
- Collection JSON is populated using the existing persisted/import schema. Seeding alone does not prove
  the UI importer, categories, artwork rendering, offline navigation or skip controller works.
- No OpenSubtitles credentials or real CloudStream extensions are supplied. An unavailable-provider state
  can be explored; successful external subtitle discovery is **not** implied by synthetic subtitle fixtures.

## Evidence / security / lifetime

Full PNGs/XML/logcat/videos are uploaded under `exploratory-RUN_ID-evidence` at session end.
Scaled JPEGs, hierarchy/log excerpts and observations are also transported through repository checks so
an agent can inspect them **during the same running session**, even when direct artifact storage is blocked.
Only authenticated holders of repository check-write access, or authorized Actions dispatch access through the guarded batch relay, can submit actions. Check contents are public
in a public repository: use synthetic QA data only. No personal credentials should ever enter this emulator.
No unauthenticated ADB, Appium, VNC or emulator service is exposed. The fixture HTTP server is hosted only
on the ephemeral runner, never a public forwarding service. No persistent tunnel is available in the current
agent sandbox (no KVM and outbound access limited to approved hosts); an authenticated GitHub mailbox is
used instead of claiming a continuous desktop connection.

APK and dependency caches are reused; emulator system state is disposable, not a personal-data snapshot.
A session runs at most120 minutes (default55), then shuts down and uploads evidence. End early with a
`stop` action or `gh run cancel RUN_ID`. Canceled runners may not finish artifact upload: inspect captured
check records as fallback. New session commands/results are namespaced by run ID; old commands cannot replay.

For a significant product issue record: before image/XML/logs, observed behavior, root cause, source fix,
new source/APK SHA, after image/XML/logs and a revisit of the same interaction. A compiler pass is not proof.
