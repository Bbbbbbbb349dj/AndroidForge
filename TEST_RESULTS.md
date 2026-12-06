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
