# Repaired source: observed validation

A subsequent signed v1.26 APK build is complete; see [v1.26 APK verification](releases/1.26-validation.md). The source-only results below describe the earlier source delivery gate.

## Final result — PASS

- Code commit: `572623bee6bce10e1019ef06cfeeea6ef70ef3db` (current branch `arena/3ce57ebf-androidforge`). Later delivery documentation does not change this tested application code.
- Source-only GitHub Actions run: https://github.com/Bbbbbbbb349dj/AndroidForge/actions/runs/46327136983
- Job: **Validate repaired standalone source (no APK)**, successful in **7m33s**.
- **177 tests, 39 suites, 0 failures, 0 errors, 0 skipped**.
- Actual checked-out application source compiled: `:androidApp:compileFullDebugKotlin` **passed**.
- Machine-readable check output: `SOURCE_VALIDATION_RESULT.json` in this directory.

Command executed on the runner:

```sh
./gradlew -Pnuvio.android.distribution=full -Pnuvio.testSuite=repair \
  -Pkotlin.compiler.execution.strategy=in-process \
  :composeApp:testAndroidHostTest :androidApp:compileFullDebugKotlin \
  --no-daemon --stacktrace --max-workers=2
```

The workflow checks out the actual modified project. It does not reconstruct a historical release, use release signing credentials, assemble an APK or publish a release. Both APK assembly and historical source-export jobs were skipped on this source-only run.

## Covered regression areas

The 39 suites include earlier fork regressions plus:

- Compose seek drag with a deliberately non-updating parent; narrow-width primary actions and three-dot overflow selection/dismissal.
- Seek target clamping/acknowledgment; source fallback opt-out/manual/local/external policy; fixed primary action choices.
- Back-arrow persistence independent from PiP/chapters/theme settings; existing lens/theme preferences.
- Local container sniffing off the UI thread, cached MIME reuse and explicit stream format.
- CloudStream encoded header suffixes, case-insensitive overrides, signed URL preservation, format inference, same-count live-link refresh, unknown-quality sentinel and repository/package parsing.
- Movie/episode repeated-download policy, matching URL resume versus replacement, obsolete callback tokens, queue limits/order, HTTP transfer resume and integrity/worker behavior.
- Library stale delta replay, newer metadata application while preserving the original added date, local state/pending mutations, categories/sort behavior.
- Home catalog parsing/definitions/sections; settings navigation and safe category restoration; profile selection routing; app deep links; search/history contracts.

This is an expanded **focused suite**, not the unrestricted upstream test suite. The repository still contains obsolete tests outside this gate and this work does not claim that every one of them compiles or passes.

## Local tooling checks

- `python3 -m unittest discover -s tests -p 'test_*.py'`: **14 passed** on the working repository.
- Historical v1.25 patch reconstruction now compares its fixture output with pinned release `c4ed94c`, rather than incorrectly requiring the current repaired source to equal the old release. Historical integrity tests require repository Git history; they are not the Android build entry point in a source ZIP without `.git`.
- Workflow YAML, embedded source-report Python, added resource XML and source-joining Python: parsed successfully.
- `git diff --check`: clean for the final repair.
- Export checks: ZIP CRC validation, SHA-256 comparison of each source file against its manifest, required policy-source inclusion, and split archive reconstruction hash (see download metadata).

## Failures found and resolved during validation

1. Initial run `46324253362` stopped at runtime-config generation with zero tests. A configured missing optional `local.properties` Gradle input was repaired; subsequent runs passed generation. The first run's abbreviated summary did not retain its exact root exception.
2. Run `46324858097` compiled production sources but could not compile obsolete settings-navigation expectations. Tests were aligned with the fork's current Appearance/General hierarchy; a real restored-category crash path was also repaired.
3. Run `46325678199`: 170 tests, three failures. One exposed the real CloudStream `400 = Unknown` quality-label defect. Two fixtures incorrectly assumed single-character search history was stored and that library metadata updates replace the original local added date. Corrected the defect and made fixtures test the intentional contracts rather than weakening those behaviors.
4. Run `46326320912`: 176 tests against the preceding UX commit, the same three already-diagnosed failures; new overflow/download/fallback regressions passed. Final run includes all corrections and batch feedback changes: **177/177 passed**.

## Not verified — no production certification

- No new APK assembled, signed, installed or published in this source-delivery task.
- No physical Moto G85/Android 16 test, native Exo/VLC/MPV playback matrix, live StreamPlay/provider session, or real account/multi-device synchronization session.
- No full screen-navigation crawl, performance benchmark, reboot/process-death download acceptance, all document-provider/storage-permission combinations, or long-file/network/codec stress matrix.
- Native Rust/iOS/desktop builds and a complete security/fuzzing audit were not performed.
- Passing synthetic compatibility tests does not establish that every extension/site/source works. A genuine provider/DRM/network failure cannot be solved by silently switching streams.

See `UX_REPAIR_V125.md` for the latest user-reported defects and fixes, `PLAYER_REPAIR.md` for the original seekbar/back-corner work, and `APP_RELIABILITY_AUDIT.md` for cross-feature review scope and outstanding acceptance tasks.
