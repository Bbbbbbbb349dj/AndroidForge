# Build344 online source-selection crash investigation

## User-reported reproduction (clarified)

Title -> Play -> initial source selection -> select any source -> application crashes.
This is the initial playback-launch path, not merely switching sources in a playing video.
Downloads, batch downloading and offline VLC playback are user-confirmed working and must remain unchanged.

## Evidence so far

- Run **48275684114**, SHA `91b8ecdfc3fc0cc1fbf2cea66627acebb17ac55a`: real production backends under headless API36 x86_64; 13 backend source/engine/resume/error cases passed; no fatal Java/Kotlin or native crash observed. Default libass enabled. Evidence: `SOURCE_SWITCH_BUILD344_BASELINE_API36.json`.
- Run **48278437963**, SHA `1e69ec5327c72f4a033b81ab41db3ec649b82052`: same backend cases plus 12 complete PlayerScreen lifecycle/in-player Sources-panel cases passed; no fatal crash observed. Evidence: `SOURCE_SCREEN_BUILD344_BASELINE_API36.json`.
- These tests use synthetic H264 MP4/MKV HTTP media on a debug x86_64 emulator. They do **not** reproduce the user's physical ARM64 installation or live provider/extractor conditions. They are not proof that the reported crash is fixed.
- Run **48278999302**, SHA `704f1ed665d5159c792dbea39f8c72ec2977fac6`: **completed successfully**. All four clarified initial title-detail -> Play -> source-card -> PlayerDestination launches and prior backend/screen cases passed. No fatal crash observed in this debug x86_64 baseline. Evidence: `TITLE_LAUNCH_BUILD344_BASELINE_API36.json`. Test-only Activity bypasses the login/profile gate and supplies a synthetic title/addon; it does not replace detail/stream/player navigation.
- Full all-buffer Logcat, native crash dropbox and best-effort tombstone collection are configured. No screen capture, live preview or public device access.

## Current conclusion

No actual crash exception/native backtrace has been captured yet. No root cause is established; no production playback/downloader patch or replacement signed APK has been made. The earlier libass-default hypothesis is not confirmed (the tested default path passes).

Build344 already contains local Java/Kotlin crash persistence (`CrashDiagnostics`). After reproducing, reopen Settings -> Nuvio Enhanced -> System -> Diagnostics -> Copy last crash report. If unavailable, Copy current diagnostics can identify device/settings context but is not a crash backtrace. Native crashes may require Logcat instead.

Next: inspect the initial-navigation run, obtain the user's saved report if the emulator still does not reproduce, fix only an evidenced cause, and rerun playback plus download/batch/resume regressions before signed delivery. Preserve existing package, pinned signing identity and application data; no uninstall/data clear.

## Device trace received and targeted correction

Two user-provided build344 reports now establish a main-thread `NullPointerException`, `Long.longValue()` on null, with the first frame at `ExoPlayerSurface(PlayerEngine.android.kt:653)`. The fatal signature (without provider/browsing history) is recorded in `BUILD344_REPORTED_CRASH_SIGNATURE.json`. This is a Java/Kotlin failure in deferred-index startup, not a captured native VLC fault. The exact release/ART code-generation mechanism behind the originally null-safe-looking inline expression has not been independently proven.

Commit `2fc757283cf120f5d31f5165dc9ad10c2ed76b26` moves the optional resume-position policy to an explicit-null-branch non-Compose function, outside `remember`; the remembered gate factory captures only a primitive Boolean. Null/zero/negative means fresh online playback, positive means resume (same existing index policy). Source changes/positive resume are preserved; no downloader, CloudStream, player controls or offline VLC changes.

Fixed-code validation run **48282505929** is pending/in progress at this update; no outcome is claimed yet. It adds isolated non-debug release-D8 instrumentation alongside debug API36, explicit zero/null/positive resume coverage, and targeted batch/download/recovery host tests. Release-equivalent QA uses a disposable CI signer and a separate `.playbackregression` app ID, never the Player330 identity/key or user data.

Build345 signing/publication will fail closed unless both API36 variant checks and focused download tests pass and production/test sources match the tested revision. The scoped streaming-fix gate explicitly does not claim the older broad full Downloads UI certification. Physical Motorola retesting remains necessary even after synthetic emulator tests pass.

### First fixed-code validation outcome (48282505929)

- Focused batch/download/recovery + null-resume policy host regressions **passed**.
- Non-debug release-D8 fixture: all **14 backend playback cases passed**, including null/zero/positive resume and return to offline VLC; no fatal native/Java crash observed.
- Full title/player UI tests failed due to **test APK** class shadowing: `NoSuchMethodError j$.time.LocalDate.now / j$.time.ZoneId.of`, with the offending class explicitly located in `.playbackregression.test/base.apk`. This is not the reported build344 null-unboxing signature and is not accepted as a passing UI gate.
- Debug fixture did not execute application tests: `adb root` returned `unable to connect for root: closed` during adbd restart. Not an application failure or success.
- Harness correction: retry only adbd transport initialization; the isolated API36 non-debug fixture uses platform java.time (minSdk36 and no core-library desugaring **only with the test property**) to avoid the independently trimmed instrumentation JDK shadow. Shipped release desugaring/minSdk are unchanged. This configuration difference is disclosed; tests are not a bit-identical physical ARM64 reproduction.
- The APK remains blocked pending a complete successful rerun.

### Non-debug API36 gate passed; transient dependency rerun pending

Run **48286679396**, source `34d43a7f1fa068c3fe90fbf3f36190cd976d9f60`: **playbackRegression passed** all 14 backend, 4 real title-to-player and 12 full PlayerScreen/source-panel cases, with no fatal Java/Kotlin or native crash observed. API36 platform-java.time fixture difference remains explicit in its check evidence.

The debug job exhausted its three bounded dependency retries on Maven HTTP429 (Compose plugin marker HEAD throttled; the repository was disabled before LibVLC resolution). Application compilation/tests were not reached; no app pass/fail is inferred. Only that failed job was rerun, with identical source, using GitHub's failed-job retry. Signing remains blocked until the aggregate run and debug/host evidence pass.
