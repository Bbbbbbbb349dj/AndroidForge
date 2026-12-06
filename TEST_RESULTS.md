# Playback overhaul test evidence

No post-overhaul result yet. Baseline evidence: docs/audit/HOST_FAILURES.json and
v1.31 QA run47612511462: 2522tests,2456passed,66failed,0errors,0skipped; lint passed.
Those failures are retained; none are waived to obtain a build. No physical MotoG85
or controlled before/after first-frame benchmark has been run. Source guards are
not functional playback acceptance. New tests and CI results are appended here.

## Updater-removal implementation checks (2026-11-25)
- `python3 -m unittest discover -s qa -p 'test_*.py' -v`: 12/12 PASS,
  including four new application-updater removal guards. These are source/resource
  checks, not Android runtime or network certification.
- Initial removal guard found an additional obsolete
  `androidFull/res/xml/updater_file_paths.xml`; deleted it and reran all guards.
- `git diff --check`: PASS at this checkpoint.
- Android host compilation/full host suite/lint still pending. Local `java` and
  Android SDK are absent; GitHub Actions will supply those tools.

## HTTP validation implementation (pending Kotlin execution)
Added common 64-bit range validation tests and MockWebServer/Robolectric integration
cases on the actual Media3 factory for HTML-with-200 rejection, bounded replay of
sniff bytes, wrong-MIME acceptance, >4GB ranges, ignored-range rejection, preserving
HTTP404, and cross-origin Cookie isolation. These tests are **not yet run**.

## Embedded-engine removal checks
- `python3 -m unittest discover -s qa -p 'test_*.py' -v`: 15/15 PASS.
- Engine cycle Kotlin tests updated to current Auto/ExoPlayer/libmpv contract;
  existing multilingual CloudStream subtitle parser tests retained, not filtered.
- GitHub Repository QA run47692041685 tests updater-removal commitd4702c3 only;
  still running at this checkpoint. Later network/engine changes are not covered
  by that run. Automatic historical-archive builds47692041576/47692311115 failed
  before generating Gradle logs; they are not current-source compiler results.
  Historical archive reconstruction is now gated to explicit workflow dispatch
  rather than starting on every source push. No test include filters were added.

## CI blockers found, not waived
- Compile run47692491816 on99d704d failed resolving dependencies before Kotlin:
  Maven Central returned HTTP429 for Compose Gradle plugin1.13.0-beta01, disabling
  that repository and cascading to re2j1.8. No Kotlin compile result exists from it.
- QA47692492565 hit an obsolete Python assertion requiring the now-rejected
  CloudStream engine. Replaced that assertion with absence of both retired engines
  and presence of libmpv; retained every other assertion and reran runtime_wiring:
  PASS locally. Tests were not filtered/disabled to hide this conflict.
- Local signer4/install-gate3/ELF3/Original-UI3 tests: 13/13 PASS.

## Standalone common test execution path
Added `qa/run_protocol_checks.py` plus `playback-protocol-checks.yml` to run every
annotated method in the actual common range-validator/state-progress tests against
unmodified production classes. Only test annotations are removed for CLI invocation;
no Android substitutes or logic copies. This supplements, not replaces, the full
Android host suite. Standalone Kotlin2.3.0 archive hash was obtained from the
GitHub release asset metadata: ea16ab1cab29d419bf41b60ecc0e305d449fa661d9c05fbcc5b2a6672505456a.
Local installation attempt could not follow GitHub release-assets redirect (EOF),
so local JRE/compiler remain absent; do not infer tests ran from script creation.

## Executed results after initial CI429 blocker
- `:composeApp:compileAndroidMain` run47692730923, sourcef3e0a74: PASS (5m6s).
- Same compile command run47693393199, source2d0c6d5: PASS. Covers startup tracker
  integration but not subsequent uncommitted retry/cache refinements.
- Protocol run47693383658, source2d0c6d5: **14/14 actual Kotlin common tests PASS**.
- Full host QA47692730878/sourcef3e0a74: **2513tests,60failures**; Android lint PASS.
  Detailed failure XML still must be reconciled with baseline66; no runtime parity
  conclusion follows from fewer tests/failures after retiring updater tests.
- Local `python3 -m unittest discover -s qa -p 'test_*.py' -v`:23/23 PASS, including
  eight real controlled HTTP/64-bit/truncation/version/delay/server tests.
- Native ELF/APK verifier tests:5/5 PASS (two new APK-level tests). Existing signer,
  install-gate and Original-UI tests previously passed and remain enabled.
- Controlled media generation/FFmpeg seek hashes and3-sample transport measurements:
  PASS as recorded in docs/audit/playback-fixtures.json and playback-fixture-transport.json.
  These are neither physical-device nor Android before/after benchmarks.

## Failure reconciliation (actual recovered XML)
Recovery47694626058 succeeded and recovered all60failure traces fromf3e0a74 QA;
tracked at `docs/audit/PLAYBACK_HOST_FAILURES.json` (2513tests,2453pass,60fail,
0errors,0skipped). Comparing exact suite+test identities to the prior66failure
baseline:59 failures persist;7 retired updater tests no longer exist with their
removed feature; **1 new failure** was ExoNativeVideoQualityTest calling Android
TextUtils without a Robolectric runner. Added the real Android test runner/config;
not called fixed until rerun. The reduced failure count is NOT seven app repairs.

Five Modern-UI assertions and the English-only forced-subtitle assertion contradict
explicit current user requirements. Updated assertions to enforce Original-only
migration while preserving all unrelated preferences, and English+configured
secondary-language subtitles. No production UI rollback or test disabling.

Protocol run47694623843 on7d5bb61: **18/18 PASS**, including the new full open-ended
range check and lifetime reopen budget. Current Android main compile and full
host suite on7d5bb61 are running; later test-contract fixes are not covered yet.

Startup cancellation changes add PlaybackCallScopeTest: real20s delayed-header
request must unblock within5s after cancellation; independent session must still
read its response; closed scopes reject late calls; completion deregisters calls.
These Android/Robolectric tests are written, not yet executed. Local source/server
QA rerun23/23PASS and native verifier5/5PASS. No new production placeholder,
unimplemented throw, or fake-success path found in the added-code scan; matches
for MockWebServer/MockResponse are explicitly controlled real HTTP test fixtures.

Prefix validation now has an elapsed5s deadline in addition to its512byte limit;
restores any preexisting source deadline before returning the original stream.
Two actual transport tests added: body delay exceeding injected200ms sniff budget,
and1024byte media whose second512bytes arrive after the sniff budget but remain
readable. Execution pending. Scope cancellation additionally rejects new calls
until explicit retry resumes it; disposal can never be resumed.


## Latest compiled checkpoint and full host execution
- **4b01dd3 Android main compile PASS**, workflow47695303191,6m19s.
  Covers scoped cancellation and elapsed prefix sniff; not functional proof.
- **7d5bb61 complete host suite:2529 tests/2469PASS/60FAIL**,
  run47694623914. Main and host test compilation succeeded. All60 failing
  suite+method identities exactly matchf3e0a74;16 additional tests ran with
  no additional failing identity. Detailed per-case XML recovery is still pending.
  Lint is still running at this checkpoint. Host evidence recorded in
  `docs/audit/PLAYBACK_HOST_CHECKPOINT.json`.
- b76f241 onward: the updated requirement assertions, corrected test runner,
  cancellation/scope and elapsed-sniff transport tests need full host execution.
- Earlier compile-only attempts47694623541 and47695152289 were CANCELLED by
  workflow concurrency on later pushes; neither is a passing compile checkpoint.
- Local rerun:source/server23/23PASS; signer4/4PASS;install gate3/3PASS;
  native verifier5/5PASS;Original-UI guards3/3PASS;runtime-wiring1/1PASS.
- Added-code placeholder scan since9c95b7a: no TODO/FIXME/unimplemented throw/
  Placeholder/Dummy. Mock tokens occur only in real MockWebServer HTTP fixtures.


Follow-up:run47694623914 finished **FAILURE**, Android lint **PASS**. Latest
complete host+lint rerun **47696141876 atf920fe4 is IN_PROGRESS** (includes all
new test changes). Recovery **47696144450** is retrieving7d5bb61 per-case XML;
results not yet read. Do not conflate the successful recovery job with passing QA.

MKV functional checkpoint fe42ab7: Android compile47697564798 PASS; complete host
47697564961 =2538tests/2485pass/53fail, lintPASS. Recovered XML confirms PASS:
DeferredMatroskaCues1, startup-plan3, HTTP integration8, cache identity4, call-scope3,
loader-policy4; zero skipped/errors in these suites. Actual delayed-tail test
restores the same seek point as the baseline and reads video after that seek.
Its diagnostic logged17120ms baseline vs3ms deferred **sample-readiness**, NOT a
rendered frame. Audit found the deferred timer excluded initial HTTP open; fixed
to use identical open-through-first-sample windows before any comparison claim.
The metadata probe also now stops at the first Cluster header (887bytes on the
actual sparse fixture) instead of waiting on64KB including media. Local common
checks23/23PASS, source/server/report guards26/26PASS; updated Android rerun pending.
Neither the original7.04s/24.85s rendered-startup equivalents nor Moto performance
have been verified. No new requirement is declared complete from these results.


## Post-accountability continuation — index-only cancellation (pending Android evidence)

Frozen engineering report: `docs/audit/accountability/REPORT.md` at03b4ea1.
Published in f3a66ed; workflow registration ef107bc starts actual renderer run47701919183.
Initial workflow_dispatch404 was resolved with a scoped branch push trigger.

New production change: standard and legacy ASS deferred index extractors receive
an independently cancellable HTTP call scope, sharing the existing transport pool
and response/header/cache wrappers but not P0 media calls or media startup progress.
Gate abort/disposal/release closes actual calls; explicit retry can resume a gate,
not a disposed gate. Index data source is closed even if open throws. New
`MatroskaIndexGateTest` exercises a real blocked >4GB Media3 range request and
checks unrelated playback media still opens/reads, plus queued/late/retry behavior.
These new Android-host tests are **not run yet**. No completion/performance claim.

Executed locally: `python3 -m unittest discover -s qa -p 'test_*.py' -v`:30 PASS;
`JAVA_HOME=... KOTLIN_HOME=... python3 qa/run_protocol_checks.py`:24 actual
production-common tests PASS; `git diff --check`:PASS. Neither compiles Android.
