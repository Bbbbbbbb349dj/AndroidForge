# 1.70 verification

GitHub Actions run 52082595971, job 161043005733 passed both standalone Kotlin suites on 8e8e68f. Neither suite launches Android.

- tests/run-local-media-regression.sh compiles the production parser and matcher. It exercised The Polar Express, Scam 2003 season/episode extraction, 1917, Blade Runner 2049, ordinary words, misleading suffixes, both Dune years, conflicting types and ambiguous results. Candidates are fixtures. Actual posters and persistence still need a device.
- tests/run-variant-regression.sh checked 3,110 routes grouped into 1,555 episodes, decoding both source routes, preserving ambiguous duplicates and season-zero specials. Actual StreamPlay payloads were not exercised.

Release run 52081654862 could not access the pinned Player330 signer. No new release key was substituted. Local Gradle dependency download failed. Run 52082949631 checks the isolated ARM64 preview after correcting the debug application ID override.

Run 52083395608 passed the local media, variant and audio suites. Gradle succeeded but the post-build shell step failed before upload. Run 52086021208 collects the debug APK independently of its filename. No tests requested for this revision.

Run 52086021208 was already executing when the build hold began. It failed on an unresolved isTablet in TabletDetailHeroActions. The tablet-specific radius was corrected in source in bee9d79. No subsequent build or test was run for this checkpoint. Historical results above do not cover later edits.

Performance recovery checkpoint: git diff --check passed; workflow parsed via PyYAML, all run scripts passed bash -n. DownloadArtworkProjectionTest added but not executed. No Gradle compilation, emulator, benchmark or live extension tests. See PERFORMANCE_AUDIT.md for boundaries.

V4/extension recovery checkpoint: static git diff --check only. Added AndroidV4PaletteTest and CloudStreamInstallTasksTest; not executed. No APK compilation, real-device or workflow tests. UI thread/cancellation root cause inferred from direct source path, not reproduced on device in this checkpoint.
