"""Current approved embedded-engine contract. Source guards, not device playback proof.

The old VLC-removal contract was superseded by the explicit embedded VLC requirement.
CloudStream remains an extension runtime, not a duplicate player engine.
"""
from pathlib import Path
import unittest
ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / 'composeApp/src'

class EngineIntegration(unittest.TestCase):
    def test_official_embedded_vlc_dependency_and_surface_are_retained(self):
        gradle = (ROOT / 'composeApp/build.gradle.kts').read_text()
        self.assertIn('org.videolan.android:libvlc-all:', gradle)
        android = SRC / 'androidMain/kotlin/com/nuvio/app/features/player'
        self.assertTrue((android / 'VlcPlayerSurface.android.kt').is_file())
        engine = (android / 'PlayerEngine.android.kt').read_text()
        self.assertIn('VlcPlayerSurface(', engine)
        self.assertIn('AndroidPlaybackEngine.Auto -> if (isLocalPlaybackUri(source)) ResolvedAndroidPlaybackEngine.VLC else ResolvedAndroidPlaybackEngine.ExoPlayer', engine)
        for path in SRC.rglob('*.kt'):
            for token in ('AndroidPlaybackEngine.CloudStream', 'fun CloudStreamPlayerSurface(', 'class CS3IPlayer'):
                self.assertNotIn(token, path.read_text(), str(path))

    def test_unknown_persisted_engine_falls_back_to_auto_without_resetting_other_settings(self):
        text = (SRC / 'commonMain/kotlin/com/nuvio/app/features/player/PlayerSettingsRepository.kt').read_text()
        self.assertIn('storedEngine != androidPlaybackEngine.name', text)
        self.assertIn('saveAndroidPlaybackEngine(androidPlaybackEngine.name)', text)
        self.assertIn('?: AndroidPlaybackEngine.Auto', text)
        self.assertNotIn('PlayerSettingsStorage.clear', text)

    def test_extension_and_subtitle_runtime_are_retained(self):
        base = SRC / 'androidFull/kotlin'
        for name in ('com/nuvio/app/features/cloudstream/CloudStreamPlatformRuntime.android.kt',
                     'com/lagradost/cloudstream3/plugins/PluginManager.kt',
                     'com/lagradost/cloudstream3/subtitles/SubtitlesCompat.kt'):
            self.assertTrue((base / name).is_file())

if __name__ == '__main__': unittest.main()
