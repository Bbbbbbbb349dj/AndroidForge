"""Small source-level regression guards; not a replacement for Kotlin/device tests."""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
COMMON = ROOT / 'composeApp/src/commonMain/kotlin/com/nuvio/app'
ANDROID = ROOT / 'composeApp/src/androidMain/kotlin/com/nuvio/app'


class CurrentRepairGuards(unittest.TestCase):
    def test_clear_does_not_recycle_player_launch_ids(self):
        text = (COMMON / 'features/player/PlayerModels.kt').read_text()
        clear = text.split('    fun clear() {', 1)[1].split('\n    }', 1)[0]
        self.assertNotIn('nextLaunchId =', clear)
        self.assertIn('launches.clear()', clear)

    def test_player_networking_has_no_tls_bypass(self):
        text = (ANDROID / 'features/player/PlayerPlaybackNetworking.kt').read_text()
        for bypass in ('trustAllManager', '.sslSocketFactory(', '.hostnameVerifier(',
                       'sslSocketFactory =', 'hostnameVerifier ='):
            self.assertNotIn(bypass, text)

    def test_credentials_are_only_reattached_on_same_origin(self):
        text = (ANDROID / 'features/player/PlayerPlaybackNetworking.kt').read_text()
        for fragment in ('request.url.scheme == origin.scheme', 'request.url.host == origin.host',
                         'request.url.port == origin.port', 'if (sameOrigin &&'):
            self.assertIn(fragment, text)

    def test_modern_is_not_selectable_or_initially_enabled(self):
        text = (COMMON / 'features/settings/InterfaceStyleRepository.kt').read_text()
        self.assertIn('MutableStateFlow(InterfaceStyle.Original)', text)
        self.assertIn('fun decode(key: String?): InterfaceStyle = Original', text)
        self.assertFalse((COMMON / 'features/settings/InterfaceStyleSettings.kt').exists())
        appearance = (COMMON / 'features/settings/AppearanceSettingsPage.kt').read_text()
        self.assertNotIn('InterfaceStyleSettings(', appearance)

    def test_requested_full_video_vignettes_are_removed(self):
        for name in ('PlayerControls.kt', 'PlayerOverlays.kt', 'PlayerOverlayScaffold.kt'):
            text = (COMMON / 'features/player' / name).read_text()
            self.assertNotIn('Brush.verticalGradient', text, name)
            self.assertNotIn('Brush.horizontalGradient', text, name)

    def test_batch_discovery_does_not_stop_at_embedded_links(self):
        text = (COMMON / 'features/downloads/BatchDownloadCoordinator.kt').read_text()
        self.assertIn('includeOtherSourcesWithEmbedded = true', text)
        self.assertIn('parentMetaId = plan.meta.id', text)
        self.assertIn('planJob === sourceSession', text)
        self.assertIn('SOURCE_LOAD_TIMEOUT_MS = 90_000L', text)

    def test_qa_workflow_does_not_filter_out_failing_suites(self):
        text = (ROOT / '.github/workflows/repository-qa.yml').read_text()
        self.assertNotIn('-Pnuvio.testSuite=', text)
        self.assertIn(':composeApp:testAndroidHostTest', text)
        self.assertIn(':androidApp:lintFullDebug', text)
        self.assertIn('if: always()', text)


if __name__ == '__main__':
    unittest.main()
