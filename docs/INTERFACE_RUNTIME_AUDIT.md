# Dual-interface runtime audit — NOT EXECUTED / release blocked

> Historical audit checkpoint, superseded by the latest build-without-further-tests instruction. See INTERFACE_REDESIGN_STATUS.md for the implementation follow-up and current build status. No runtime audit pass is claimed.

No device/emulator is available in this session. This is the required test matrix, **not a record of successful execution**. Source checks and host/Robolectric tests are reported separately. No live account login, network-provider playback, extension installation, completed transfer or rendered Compose navigation has been exercised by this audit.

For every scenario record: source SHA, device/API, dimensions/orientation, font scale, day/night/AMOLED, mode, starting persisted state, steps, expected/actual result, screenshot/log reference and defects. Run in **Modern and Original**, then repeat after **Modern → Original → Modern** and **Restore Original UI → restart**. Reuse existing business data; do not clear app data between mode comparisons.

## Interaction / data acceptance matrix

| Scenario | Required checks | Modern | Original | Switch / restore |
|---|---|---|---|---|
| Root navigation | Home/Search/Library/Downloads/Settings; classic, floating, top/tablet and any native chrome; selected labels, profile menu, back, deep links, tab/list position | NOT RUN | NOT RUN | NOT RUN |
| Home | Hero actions/trailer/mute; popular/trending/provider shelves; long-press; Card/Wide/Poster continue watching, ready/shuffle/release badges and resume | NOT RUN | NOT RUN | NOT RUN |
| Search/catalogs | Query/clear/history/autocomplete/filters; all-enabled providers; cancelled/stale request; pagination/poster click/back/long-press | NOT RUN | NOT RUN | NOT RUN |
| Details | Phone/tablet hero; watch/source/library/rate; seasons/episode navigator/batch selection; cast/person/entity; trailers/comments; real empty/error/offline messages | NOT RUN | NOT RUN | NOT RUN |
| Playback surface | Exo/CloudStream/VLC/mpv where supported; play/pause/seek, lock, gestures, orientation, resize rendering, actual decoded-quality display, engine/source changes, buffering/errors | NOT RUN | NOT RUN | NOT RUN |
| Player chrome | Original seekbar and centered main bottom actions; three-dot extras; focus/back/dismiss; side panels fit in portrait/landscape; no invisible controls under light theme | NOT RUN | NOT RUN | NOT RUN |
| Audio/subtitles | Built-in/external Hindi/Japanese; Off/forced/secondary; selected state; style/delay/cache/autosync; failure/retry; preference restoration after engine/source change | NOT RUN | NOT RUN | NOT RUN |
| Player settings | Independent player themes and Glass Background; speed/quality/resize/chapters/episodes/source pickers; PiP preference; disabled/no-track state | NOT RUN | NOT RUN | NOT RUN |
| Downloads | Start/pause/resume/cancel/delete; queue/multi-select/Unlimited; per-episode same-source URLs; continuous progress; process restart; local movie/show/episode playback/subtitles | NOT RUN | NOT RUN | NOT RUN |
| Library/history | Saved categories/watchlist/add/remove; cloud/server filters; calendar/date selection; history/resume/progress; no deletion or resync caused by interface selection | NOT RUN | NOT RUN | NOT RUN |
| Collections | Create/edit/reorder/delete; folder selection/detail/back; collection editor subpages; destructive confirmations; selection survives switch as specified | NOT RUN | NOT RUN | NOT RUN |
| Extensions/addons | Browse/search/filter/repository add; install/update/enable/disable/uninstall; source/config/preferences; security warnings/errors/retry; no changes from style restore | NOT RUN | NOT RUN | NOT RUN |
| Accounts/auth | Sign in/up/sign out; secure fields/IME/error/loading; device link/cancel/expiry; integrations/permissions; credentials/session never reset by mode switch | NOT RUN | NOT RUN | NOT RUN |
| Profiles | Select/add/edit/avatar/PIN/locked profile; correct popup coordinates; settings per profile; interface remains device-local across profile changes | NOT RUN | NOT RUN | NOT RUN |
| Settings | All 41 SettingsPage entries and dedicated routes; row/toggle/slider/chip/color/language/font/file/engine selectors; cancel/save/restart/sync; parent back destination | NOT RUN | NOT RUN | NOT RUN |
| Live TV/party/secondary | EPG/program/favorites/play; room/create/join/chat/companion; What's New/licenses/entity lists; empty/loading/error/back | NOT RUN | NOT RUN | NOT RUN |
| Failure/accessibility/layout | Offline/loading/empty/error/retry/disabled/destructive/selected for each applicable destination; TalkBack semantics; 2× fonts; safe areas/IME; RTL; rotation/tablet | NOT RUN | NOT RUN | NOT RUN |
| Restore without data loss | Snapshot actual downloads/history/library/extension/account/player/settings data; restore Original, restart and compare; repeat Modern; navigation/player continuity while switching | NOT RUN | NOT RUN | NOT RUN |

## Route-by-route and dialog-by-dialog tracking

- `INTERFACE_SOURCE_AUDIT.md` lists every declared route and each UI-file source classification.
- `INTERFACE_SOURCE_AUDIT.json` includes all detected modal/panel/selector call sites with file, line and owning function. All currently have `runtime_status: not_exercised`.
- The settings-page inventory includes nested playback/discovery/integration pages, not just the main Settings route.
- Authentication/profile gates and in-player overlays need exercising independently of navigation-route registration.
- Platform-owned dialogs/permission prompts and external-player transitions need Android-specific checks. An inherited theme is not evidence that a platform dialog has a redesigned layout.

## Host tests: limited evidence, not these runtime passes

The audit-only workflow runs shared Android compilation and selected host/Robolectric regressions for navigation policy, theme/style persistence, subtitle selection/restoration, downloads, addon/plugin persistence and device-session validation. Pure policy/serialization/storage tests cannot certify tap targets, visual fidelity, live callbacks, decoder output, network-provider compatibility, account login, uninterrupted transfers/playback, or full Original restoration.

The release gate remains blocked even if all host tests pass. Complete the remaining presentation work and record actual dual-mode runtime results before packaging an APK.

## Actual host result

Audit-only run [46905859881](https://github.com/Bbbbbbbb349dj/AndroidForge/actions/runs/46905859881), source `30ea539`: shared Android main compilation passed; 300 reported host test entries, **11 failures**, no reported errors/skips. The SDK 36 lifecycle class could not initialize under Java 17. Subtitle download, startup merge, addon subtitle restoration and appearance-sync expectations also failed. Interface persistence tests passed (3), but no row in the runtime matrix above is promoted to passed by that result. See `INTERFACE_HOST_AUDIT_RESULT.json` and `INTERFACE_REDESIGN_STATUS.md`. No tests were removed or assertions weakened to conceal the failures.
