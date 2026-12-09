# Full-host failure triage — intelligent expansion

Source: `2ba81dc81973ad7badda034ced1a029fc3fedb92`.
Run: https://github.com/Bbbbbbbb349dj/AndroidForge/actions/runs/48395517212

**2712 tests, 122 failures, 0 errors, 1 skipped. This is a failed full run, not a release gate pass.**

All 122 failure records were extracted from the runner-published JUnit failure checks. The discovery engine (20), discovery storage (4), three-style feedback semantics (1), and poster playback/share policy (6) have zero failures in this run. That does not waive any other failure.

## Preliminary groups (root causes not assumed fixed)

- Automatic-engine resolver tests: 23 assertions still expect filename/anime heuristics instead of the explicitly requested platform policy (Auto: local VLC, online Media3). Existing tests need contract-by-contract review, not restoration of retired heuristics.
- AndroidKeyStore errors in download lifecycle/subtitle tests, unmocked SystemClock calls in transfer/completion tests, and uninitialized Android context in integrity tests indicate host-harness failures before the intended assertion. They are **not** download functionality passes; actual downloads/offline regressions remain required.
- Duplicate-column SQL failures in worker tests require inspection of schema migration/idempotency. No downloader/schema change was made to silence them.
- Track preferences, subtitles, source fallback, gestures, seek state, skip intervals and autoplay failures require behavioral triage. They cannot be classified as harmless from test names alone.
- Remaining style/navigation/metadata/extension/search/calendar-age failures also remain open.

## Exact failure counts by suite

| Suite | Failures |
|---|---:|
| `com.nuvio.app.features.player.AutoPlaybackEngineResolverTest` | 23 |
| `com.nuvio.app.features.downloads.AndroidDownloadLifecycleTest` | 14 |
| `com.nuvio.app.features.player.PlayerGestureOverlayTest` | 8 |
| `com.nuvio.app.features.downloads.DownloadCompletionRepairTest` | 7 |
| `com.nuvio.app.features.player.PlayerEngineSwitchTrackPreferenceTest` | 6 |
| `com.nuvio.app.features.downloads.AndroidDownloadTransferTest` | 6 |
| `com.nuvio.app.features.settings.SettingsPagesTest` | 5 |
| `com.nuvio.app.features.downloads.TransferIntegrityV125Test` | 5 |
| `com.nuvio.app.features.player.skip.AnimeSkipIntervalsTest` | 4 |
| `com.nuvio.app.features.whatsnew.WhatsNewSnapshotBuilderTest` | 3 |
| `com.nuvio.app.features.player.PlayerSourceFallbackTest` | 3 |
| `com.nuvio.app.features.home.components.HomeHeroSectionTest` | 3 |
| `com.nuvio.app.features.downloads.DownloadSubtitlesTest` | 3 |
| `com.nuvio.app.features.plugins.PluginSyncTest` | 2 |
| `com.nuvio.app.features.player.PlayerStabilityV123Test` | 2 |
| `com.nuvio.app.features.player.ToolbarCustomizationRepairTest` | 2 |
| `com.nuvio.app.features.player.PlayerScreenRuntimeStateTest` | 2 |
| `com.nuvio.app.features.home.HomeHeroPagerTest` | 2 |
| `com.nuvio.app.features.downloads.DownloadsTransferWorkerTest` | 2 |
| `com.nuvio.app.RootTabHostTest` | 2 |
| `com.nuvio.app.StreamOrientationTest` | 2 |
| `com.nuvio.app.features.details.RatingsVisibilityTest` | 2 |
| `com.nuvio.app.features.streams.CloudStreamMatchTest` | 1 |
| `com.nuvio.app.features.streams.StreamBackgroundSettingsTest` | 1 |
| `com.nuvio.app.features.profiles.AvatarPickerTest` | 1 |
| `com.nuvio.app.features.search.SearchRequestStateTest` | 1 |
| `com.nuvio.app.features.settings.SettingsNavigationTest` | 1 |
| `com.nuvio.app.features.player.PlayerStartupSubtitlesTest` | 1 |
| `com.nuvio.app.features.player.PlayerSubtitleRestoreTest` | 1 |
| `com.nuvio.app.features.player.SubtitleAppearanceStorageTest` | 1 |
| `com.nuvio.app.features.player.PlayerReliabilityRepairTest` | 1 |
| `com.nuvio.app.features.player.CloudStreamPlaybackRepairTest` | 1 |
| `com.nuvio.app.features.player.OriginalAudioPreferenceTest` | 1 |
| `com.nuvio.app.features.player.PlayerAutoPlayTest` | 1 |
| `com.nuvio.app.features.home.HomeHeroMetaRepositoryTest` | 1 |
| `com.nuvio.app.core.ui.MixedDirectionTextTest` | 1 |

## Evidence boundaries

- Source guards were separately updated to the approved embedded VLC and opt-in package/signing contracts; production engines/signing were not changed to make those checks pass.
- Two known truncated historical UI XML files are preserved byte-for-byte and explicitly hash-pinned. They are not runtime resources, complete captures or new passing visual evidence.
- The stale runtime-wiring source assertion expecting unknown download totals to inherit an old size was updated on `d2eda3b` to require the actual nullable total. No downloader behavior changed.
- Follow-upse5ba78b/72c423e address manual-mode/disable cancellation and refuse unverified active-playback timeline substitution. They add two queued-cancellation tests and recheck consent after suspended resolution; not yet verified. The engine-priority assertion is still open. Run48398556993 includes the whole fallback suite, not only selected passing methods.
- API36 run48395511417 passed two badge/discovery storage tests, not this full behavioral matrix.
- No signed expansion APK has been built. Native VLC/libmpv resize failures, other implementation requirements and the failures above still block packaging.
