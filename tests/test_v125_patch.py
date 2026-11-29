"""Validate the exact release source delta; these are not Android runtime tests."""
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "scripts"))
from nuvio_v125_patch import apply_v125_patch, v125_is_applied


class IntegrityDeltaTest(unittest.TestCase):
    def test_reconstruction_is_exact_repeat_safe_and_rejects_drift(self):
        patch = ROOT / "scripts/nuvio_v125.patch"
        files = [line[6:] for line in patch.read_text().splitlines() if line.startswith("+++ b/")]
        self.assertGreater(len(files), 20)
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            subprocess.run(["git", "init", "-q", str(root)], check=True)
            for name in files:
                previous = subprocess.run(["git", "show", f"dd48894:{name}"], cwd=ROOT, capture_output=True)
                if previous.returncode == 0:
                    target = root / name
                    target.parent.mkdir(parents=True, exist_ok=True)
                    target.write_bytes(previous.stdout)
            self.assertTrue(apply_v125_patch(root))
            self.assertTrue(v125_is_applied(root))
            self.assertEqual([], apply_v125_patch(root))
            # This is a historical release-delta test, not a requirement that future
            # reliability fixes revert to v1.25. Match the pinned release, as v1.23 does.
            for name in files:
                expected = subprocess.check_output(["git", "show", f"c4ed94c:{name}"], cwd=ROOT)
                self.assertEqual(expected, (root / name).read_bytes(), name)
            target = root / "composeApp/src/commonMain/kotlin/com/nuvio/app/features/settings/PlayerControlThemes.kt"
            target.write_text(target.read_text().replace('"Ocean"', '"drift"'))
            self.assertFalse(v125_is_applied(root))

    def test_glass_setting_and_storage_implementation_are_unchanged(self):
        for name in [
            "composeApp/src/commonMain/kotlin/com/nuvio/app/features/player/PlayerSettingsRepository.kt",
            "composeApp/src/androidMain/kotlin/com/nuvio/app/features/player/PlayerSettingsStorage.android.kt",
            "composeApp/src/commonMain/kotlin/com/nuvio/app/features/settings/PlaybackSettingsPage.kt",
        ]:
            self.assertEqual(subprocess.check_output(["git", "show", f"dd48894:{name}"], cwd=ROOT), (ROOT / name).read_bytes())

    def test_publication_requires_regressions_and_exact_apk_install(self):
        text = (ROOT / ".github/workflows/build-nuvio-enhanced.yml").read_text()
        self.assertLess(text.index(":composeApp:testAndroidHostTest"), text.index(":androidApp:assembleFullRelease"))
        self.assertLess(text.index("script: bash scripts/verify_android_install.sh"), text.index("      - name: Publish APK to GitHub Release"))
        self.assertNotIn("not_run_user_requested_build_only", text)


if __name__ == "__main__":
    unittest.main()
