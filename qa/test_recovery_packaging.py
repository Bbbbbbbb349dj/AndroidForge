"""Source guards for explicit opt-in packaging, not Android install/runtime proof."""
from pathlib import Path
import unittest
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]


class RecoveryPackagingTest(unittest.TestCase):
    def test_new_identity_requires_an_explicit_gradle_opt_in(self):
        text = (ROOT / 'androidApp/build.gradle.kts').read_text()
        self.assertIn('providers.gradleProperty("nuvio.recoveryApk").orNull == "true"', text)
        self.assertIn('providers.gradleProperty("nuvio.player330Apk").orNull == "true"', text)
        self.assertIn('require(!(recoveryApk && player330Apk))', text)
        self.assertIn('player330Apk -> "com.nuvio.enhanced.player330"', text)
        self.assertIn('recoveryApk -> "com.nuvio.enhanced.recovery"', text)
        self.assertIn('else -> "com.nuvio.enhanced"', text)

    def test_manifest_separates_provider_and_local_player_identity(self):
        root = ET.parse(ROOT / 'androidApp/src/main/AndroidManifest.xml').getroot()
        android = '{http://schemas.android.com/apk/res/android}'
        app = root.find('application')
        self.assertEqual('${appDisplayName}', app.get(android + 'label'))
        provider = app.find('provider')
        self.assertEqual('${applicationId}.fileprovider', provider.get(android + 'authorities'))
        local = next(a for a in app.findall('activity') if a.get(android + 'name').endswith('LocalVideoPlayerActivity'))
        self.assertEqual('${localPlayerAffinity}', local.get(android + 'taskAffinity'))

    def test_signing_backup_is_encrypted_and_pinned_identity_is_not_regenerated(self):
        text = (ROOT / '.github/workflows/build-nuvio-enhanced.yml').read_text()
        self.assertIn('openssl cms -encrypt -binary -aes-256-cbc', text)
        self.assertIn('Pinned Recovery signing key is unavailable.', text)
        section = text.split('    - name: Configure authorized recovery signing and encrypted offline backup', 1)[1].split('    - name: Preserve recovery identity cache', 1)[0]
        self.assertNotIn('keytool -genkeypair', section)
        self.assertIn('Recovery signer mismatch before compilation', section)
        self.assertIn('echo "::add-mask::$PASS"', text)
        self.assertNotIn('path: ~/.nuvio-recovery-signing\n        retention-days:', text)

    def test_publisher_verifies_new_package_and_never_calls_it_an_upgrade(self):
        text = (ROOT / '.github/workflows/build-nuvio-enhanced.yml').read_text()
        publisher = text.split('  publish-interface-apk:', 1)[1]
        self.assertIn("'com.nuvio.enhanced.recovery' if recovery else 'com.nuvio.enhanced'", publisher)
        self.assertIn("actual == signing['sha256']", publisher)
        self.assertIn('SEPARATE INSTALL: new package/signing identity.', publisher)
        self.assertIn('nuvio-recovery-build${APK_VERSION_CODE}-apk', publisher)

    def test_verifier_reuses_the_label_independent_signer_parser(self):
        text = (ROOT / '.github/workflows/build-nuvio-enhanced.yml').read_text()
        self.assertGreaterEqual(text.count('from verify_apk_signer import certificate_fingerprints'), 3)
        self.assertNotIn("r'Signer #1 certificate SHA-256 digest:", text)
