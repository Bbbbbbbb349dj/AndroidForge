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
