"""Source guards for retired embedded engines. Does not certify device playback."""
from pathlib import Path
import unittest
ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / 'composeApp/src'

class EngineRemoval(unittest.TestCase):
    def test_no_retired_engine_implementations_or_dependency(self):
        for token in ('libvlc-all', 'org.videolan'):
            self.assertNotIn(token, (ROOT / 'composeApp/build.gradle.kts').read_text())
        for path in SRC.rglob('*.kt'):
            for token in ('AndroidPlaybackEngine.Vlc', 'AndroidPlaybackEngine.CloudStream',
                          'fun VlcPlayerSurface(', 'fun CloudStreamPlayerSurface(', 'class CS3IPlayer'):
                self.assertNotIn(token, path.read_text(), str(path))

    def test_persisted_removed_engines_migrate_without_resetting_other_settings(self):
        text = (SRC / 'commonMain/kotlin/com/nuvio/app/features/player/PlayerSettingsRepository.kt').read_text()
        self.assertIn('storedEngine != androidPlaybackEngine.name', text)
        self.assertIn('saveAndroidPlaybackEngine(androidPlaybackEngine.name)', text)
        self.assertIn('?: AndroidPlaybackEngine.ExoPlayer', text)

    def test_extension_and_subtitle_runtime_are_retained(self):
        base = SRC / 'androidFull/kotlin'
        for name in ('com/nuvio/app/features/cloudstream/CloudStreamPlatformRuntime.android.kt',
                     'com/lagradost/cloudstream3/plugins/PluginManager.kt',
                     'com/lagradost/cloudstream3/subtitles/SubtitlesCompat.kt'):
            self.assertTrue((base / name).is_file())

if __name__ == '__main__': unittest.main()
