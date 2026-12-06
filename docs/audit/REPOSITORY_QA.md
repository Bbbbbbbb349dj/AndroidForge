# Repository-wide QA worklog

## Scope and evidence rules

The user has explicitly authorised tests, audits and verification, superseding the
previous build-only restriction. The scope is the entire repository, not only the
player. This is an ongoing audit, **not** a claim that every line is reviewed or
that all functionality works. Do not equate inventory, pattern scans, compilation,
or source-string guards with runtime acceptance.

`python3 qa/repository_audit.py --output .cache/repository-audit.json` inventories
every Git-tracked regular file, hashes its bytes, counts text lines and flags risky
patterns for contextual review. Generated/ignored files are outside this census.
Detailed output includes per-file `not_semantically_reviewed` status by design.
At the first census: 2,954 tracked entries, 603,521 text lines (including docs,
localisations, vendored headers and profiles), 370 Kotlin test files. Pattern hits
include tests, comments and legitimate uses; they are not a bug count.

## Initial execution

- `python3 -m unittest discover -s tests -v`: **FAILED**, 13 test methods,
  2 failures and 9 errors. Missing ignored `scripts/` helpers break install,
  signer, historical-patch, VLC and interface-audit tests. JAVA_HOME/KOTLIN_HOME
  are absent locally. An anime wiring assertion expects `exoPlayer.setVideoEffects`
  whereas current setup uses `builtPlayer.setVideoEffects`; the Original DetailHero
  body hash also differs from the historical baseline. The latter requires actual
  layout review; do not overwrite the baseline just to pass.
- `python3 -m unittest discover -s qa -v`: **7 passed** source-only regression
  guards. These do not exercise networking, Compose or Kotlin behavior.
- A new separately dispatched `Repository QA` workflow runs the complete Android
  host suite **without historical test include filters**, plus Android lint.
  Results and failure logs are uploaded even on failure. This is necessary because
  the local sandbox has no Java, Kotlin compiler, Android SDK or emulator.
- Signed repair build 47609848980 was started before the permission change and is
  still in progress at this entry. It excludes subsequent QA fixes. No new APK is
  being called tested or published based on this entry.

## Reviewed and fixed in the expanded pass

1. `PlayerLaunchStore.clear()` reset launch IDs, allowing stale screens/callbacks
   to update/remove a new profile's launch. Keep IDs process-unique; add a Kotlin
   behavior test for stale update/markExited/remove after clear.
2. Playback networking bypassed both certificate-chain and hostname verification
   for all HTTPS requests. Remove the trust-all manager and overrides, restoring
   platform/OkHttp TLS validation. Invalid-certificate providers will now fail
   explicitly rather than silently accepting interception. No automatic insecure
   fallback is introduced. Add host tests for default TLS configuration and for
   credentials preserved on same-origin redirects but stripped cross-origin.
3. Credential refresh and server failover could apply a result/error after the
   user changed source/episode. Guard post-suspension writes by source/video;
   server exceptions now use the normal error/fallback path with cancellation
   propagated. Old credential refresh cleanup must not stop a new source search.

## Coverage backlog (not yet certified)

| Area | Current evidence / next gate |
| --- | --- |
| Build, signing, workflows | Repair build running; QA workflow added; old ignored helpers unresolved |
| Player lifecycle/rendering | Focused code review and vignette repairs; host regressions pending |
| Playback network/security | Trust-all removed; redirect/TLS behavior tests pending CI |
| CloudStream/providers | Batch source matching repaired; live provider/runtime behavior unverified |
| Downloads/batch | Timeout/fanout/aggregation/cancellation review; full host suite pending |
| Settings/profile state | Original migration and launch isolation reviewed; persistence suite pending |
| Home/search/library/details/navigation | Inventoried; Original DetailHero drift needs contextual review |
| Subtitles/audio/anime/DRM | Existing tests discovered; Kotlin/decoder/device behavior not yet certified |
| iOS/Swift/desktop | Inventoried; not compiled or device-verified |
| Native/C++/Rust/AARs | Inventoried; binaries cannot receive a source-line audit here |
| Resources/localisation/assets | Inventoried; XML/JSON parse audit and visual checks pending |

Device-only acceptance remains outstanding: Moto G85 / Android 16, rotation and
lifecycle, PiP, decoder/DRM, long playback, real extension streams, background
downloads and visual screenshots. No connected device is available in this sandbox.

## Further local audit results

- All 356 tracked XML and 31 JSON files parse; added a repeatable parser test.
- Contextual comparison of Original DetailHero with `850b366` found exactly one
  function-body difference: an added `fillMaxWidth` on the fallback title. Restored
  the original title sizing, without touching the baseline hashes. All 3 Original
  preservation checks now pass, including independent Glass Background.
- Hoisted batch-source quality/episode/whitespace regexes out of per-stream calls;
  matching semantics and episode-specific URLs are unchanged.
- Found a recovery handoff bug: credential-refresh cleanup could stop the source
  search just handed to backup fallback. Cleanup now respects the fallback owner.
- Restored tracked, small release-verification helpers for signature comparison,
  exact-APK installation and ARM64 ELF 16KiB load alignment. They fail closed;
  tests use synthetic subprocess/adb/ELF inputs, **not an installed APK**. Historical
  patch reconstruction and interface inventory helpers remain unresolved.
- Corrected a false-success path in the historical Android16 check reporter: seeing
  adb's `Success` is insufficient if package/version validation or another job step
  subsequently failed. The public check now also requires overall job success.
- Updated anime source guards to follow actual `builtPlayer`/`discSnapshot` wiring,
  preserving the assertions rather than deleting them. The runtime-wiring source
  guard passes; the extracted-Kotlin harness still needs Java/Kotlin tooling.

The earlier repair APK build **succeeded**:
https://github.com/Bbbbbbbb349dj/AndroidForge/actions/runs/47609848980
Source `5f3e1e3d3b3357185ab1f7e7294f6aa7c91156e5`. It does **not** contain
subsequent expanded-QA repairs and is not a tested replacement release.
The complete host-test step in QA run 47610311905 has failed; lint is still
running at this entry. The failure details must be collected, not dismissed.

## Full-suite compiler recovery

QA run 47610311905 completed: **Android lint passed**, but the host suite failed
in `:composeApp:compileAndroidHostTest`; **no host test executed**. Recovered
compiler errors through an API-visible neutral diagnostics check because direct
Azure log/artifact downloads are unavailable from this sandbox. The recovery
workflow must capture ANSI bytes explicitly on current GitHub CLI.

Compiler blockers spanned 14 test source files: missing fake-server lookup hooks,
old chapter constructor order/null titles, old P2P configuration parameters,
missing gesture controller/swipe settings, navigation saved-state import, old
settings routing calls, floating-nav callback arity and touch-input dimensions.
Update fixtures/call sites to the actual APIs, not production APIs solely to make
tests compile. Chapter invalid-time coverage retains two valid entries because the
UI intentionally omits lone chapters. Settings tests now exercise the actual
Appearance root entry and explicit playback subsection renderers.

Profile ring tests also exposed an absent override helper: the production avatar
ignored the configured icon color for the unselected ring. Add the pure resolution
helper and wire it into the real avatar; selected rings retain the selected theme
color, and null overrides keep the prior alpha/color. Runtime results are pending.

Latest local discovery: `qa/` **8 passed**; `tests/` **14 passed / 4 errors** out of
18 discovered methods (remaining errors: historical interface/patch helpers and
local Java/Kotlin tooling). The broad Python suite is still **not green**.

QA rerun 47611881154 compiled the main Android source, then found four remaining
host-test compile errors (missing rememberUpdatedState import, two stale Layout
enum references, and the fake lookup query collection's shape). Fix those and
rerun the same complete suite. The newer signed build 47611072514 succeeded at
`1864c7c3a3d30af77d6e13789c67bfa18cb729e0` (APK SHA-256
`25955370fd7131c9dac89b0698d87e7a8d9bc00e96b75b94a968593bb34efe81`,
125,095,323 bytes). It predates the profile-ring fix and host-fixture updates;
it is not represented as a fully tested final APK. Update future packaging metadata
to point to separate QA results instead of repeating the superseded no-tests request.

## First complete host execution

Run 47612511462 at `27e357d9cbee0604e9fafb061e156691af59cf3c` compiled the
entire Android host suite with no historical include filters and executed
**2,522 tests; 66 failed**. This is not a passing regression gate. The source-only
and release-verification/Original guards passed in that run. Failures span home,
navigation, download lifecycle/subtitles, player gestures/fallback/subtitle restore,
settings, CloudStream matching and updates/release-note handling. Some Modern/
English-only expectations conflict with the user's later requirements; do not
change production back to rejected behavior just to satisfy those historical tests.
Obtain the JUnit failure traces, distinguish contract changes from regressions,
and retain the failing evidence. Full per-line semantic review and device testing
remain unfinished. A latest-source signed build is running as 47612527407; no
passing host-suite/device claim accompanies it.

Recovered JUnit XML confirms **2,456 passed / 66 failed / 0 skipped / 0 errors**
from 2,522 executed tests on the signed candidate's exact source. Android lint
passed again on that same source. Full failure names/messages and initial triage
are saved in `docs/audit/HOST_FAILURES.json`; do not discard them or count superseded
contracts as fixed before replacing them with current-contract regression tests.

Candidate build 47612527407 succeeded, source
`27e357d9cbee0604e9fafb061e156691af59cf3c`, signed ARM64 version 1.31 (310),
125,095,943 bytes, SHA-256
`fa7ef2f471e678c019bc31b3358cf3ec535a265c1a6ccb68fd85f02970fa1341`.
A draft **prerelease** is being populated, not promoted to stable. The audit is
unfinished. In particular, the failures involving download lifecycle/subtitle
caching, seek-preview release, subtitle restore, CloudStream year verification,
settings-search targets and updater channel state need contextual debugging.

## Candidate publication

Publication run 47613542197 succeeded without rebuilding. v1.31 is now public as a
**prerelease**, not marked latest/stable:
https://github.com/Bbbbbbbb349dj/AndroidForge/releases/tag/nuvio-enhanced-v1.31-apk

It has the exact signed APK above, matching source ZIP, SHA256SUMS and optional
20 MiB parts/reassembly instructions. All 12 release assets are present. The release
notes explicitly retain the 66 host failures and lack of device verification.
This completes candidate build/publication, **not the repository-wide repair**.
