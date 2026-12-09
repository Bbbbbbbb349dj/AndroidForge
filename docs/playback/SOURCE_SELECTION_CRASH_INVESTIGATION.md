# Build344 online source-selection crash investigation

## User-reported reproduction (clarified)

Title -> Play -> initial source selection -> select any source -> application crashes.
This is the initial playback-launch path, not merely switching sources in a playing video.
Downloads, batch downloading and offline VLC playback are user-confirmed working and must remain unchanged.

## Evidence so far

- Run **48275684114**, SHA `91b8ecdfc3fc0cc1fbf2cea66627acebb17ac55a`: real production backends under headless API36 x86_64; 13 backend source/engine/resume/error cases passed; no fatal Java/Kotlin or native crash observed. Default libass enabled. Evidence: `SOURCE_SWITCH_BUILD344_BASELINE_API36.json`.
- Run **48278437963**, SHA `1e69ec5327c72f4a033b81ab41db3ec649b82052`: same backend cases plus 12 complete PlayerScreen lifecycle/in-player Sources-panel cases passed; no fatal crash observed. Evidence: `SOURCE_SCREEN_BUILD344_BASELINE_API36.json`.
- These tests use synthetic H264 MP4/MKV HTTP media on a debug x86_64 emulator. They do **not** reproduce the user's physical ARM64 installation or live provider/extractor conditions. They are not proof that the reported crash is fixed.
- Run **48278999302**, SHA `704f1ed665d5159c792dbea39f8c72ec2977fac6`: **in progress when this note was written; outcome unknown**. Adds the clarified initial title-detail -> Play -> source-card -> PlayerDestination path through real application navigation. Test-only Activity bypasses the login/profile gate and supplies a synthetic title/addon; it does not replace detail/stream/player navigation.
- Full all-buffer Logcat, native crash dropbox and best-effort tombstone collection are configured. No screen capture, live preview or public device access.

## Current conclusion

No actual crash exception/native backtrace has been captured yet. No root cause is established; no production playback/downloader patch or replacement signed APK has been made. The earlier libass-default hypothesis is not confirmed (the tested default path passes).

Build344 already contains local Java/Kotlin crash persistence (`CrashDiagnostics`). After reproducing, reopen Settings -> Nuvio Enhanced -> System -> Diagnostics -> Copy last crash report. If unavailable, Copy current diagnostics can identify device/settings context but is not a crash backtrace. Native crashes may require Logcat instead.

Next: inspect the initial-navigation run, obtain the user's saved report if the emulator still does not reproduce, fix only an evidenced cause, and rerun playback plus download/batch/resume regressions before signed delivery. Preserve existing package, pinned signing identity and application data; no uninstall/data clear.
