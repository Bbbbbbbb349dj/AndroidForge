"""Permanent application-updater removal guards; not runtime/network certification."""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / 'composeApp/src'

class ApplicationUpdaterRemoval(unittest.TestCase):
    def test_no_updater_implementations_or_wiring(self):
        forbidden = ('AppUpdaterPlatform', 'AppUpdaterHost', 'rememberAppUpdaterController',
                     'AppUpdaterRepository', 'UpdatePreferences', 'UpdateChannelSettings',
                     'inAppUpdaterEnabled', 'checkForUpdatesAvailable', 'onCheckForUpdatesClick',
                     'onTestUpdateBannerClick')
        for path in SRC.rglob('*.kt'):
            text = path.read_text()
            for token in forbidden:
                self.assertNotIn(token, text, str(path.relative_to(ROOT)))

    def test_no_apk_install_permission_or_update_file_provider(self):
        for base in (SRC, ROOT / 'androidApp/src'):
            for path in base.rglob('*.xml'):
                text = path.read_text()
                self.assertNotIn('android.permission.REQUEST_INSTALL_PACKAGES', text, str(path))
                self.assertNotIn('path="updates/"', text, str(path))
        for path in SRC.rglob('*.kt'):
            for token in ('application/vnd.android.package-archive', 'canRequestPackageInstalls(',
                          'ACTION_MANAGE_UNKNOWN_APP_SOURCES', 'ACTION_INSTALL_PACKAGE'):
                self.assertNotIn(token, path.read_text(), str(path))

    def test_changelog_is_bundled_and_about_retains_version(self):
        base = SRC / 'commonMain/kotlin/com/nuvio/app/features'
        text = (base / 'whatsnew/WhatsNewRepository.kt').read_text()
        self.assertIn('BundledReleaseNotes.merge', text)
        for token in ('httpGet', 'HttpClient', 'api.github.com', 'AppUpdater', 'UpdateChannel'):
            self.assertNotIn(token, text)
        about = (base / 'settings/AboutSettingsPage.kt').read_text()
        self.assertIn('AppVersionConfig.VERSION_NAME', about)
        self.assertIn('AppVersionConfig.VERSION_CODE', about)

    def test_extension_update_support_is_retained(self):
        paths = list((SRC / 'commonMain/kotlin/com/nuvio/app/features/cloudstream').glob('*.kt'))
        self.assertTrue(paths)
        self.assertTrue(any(re.search(r'update', p.read_text(), re.I) for p in paths))

if __name__ == '__main__':
    unittest.main()
