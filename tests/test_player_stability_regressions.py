"""Narrow source-contract guards; not device or dialog acceptance tests."""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]


class PlayerStabilitySourceContracts(unittest.TestCase):
    def test_settings_capability_uses_live_instance_before_activity_rebind(self):
        runtime = (ROOT / 'composeApp/src/androidFull/kotlin/com/nuvio/app/features/cloudstream/CloudStreamPlatformRuntime.android.kt').read_text()
        capability = runtime.split('internal suspend fun hasNativeSettings(', 1)[1].split('actual fun clear()', 1)[0]
        self.assertLess(capability.index('loaded[item.metadata.id.value]'), capability.index('settingsPlugin(item, activity)'))
        self.assertIn('return (existing.instance as? Plugin)?.openSettings != null', capability)
        self.assertNotIn('.unload()', capability)

    def test_native_ass_margins_are_not_unconditionally_forced(self):
        engine = (ROOT / 'composeApp/src/androidMain/kotlin/com/nuvio/app/features/player/PlayerEngine.android.kt').read_text()
        self.assertNotIn('setPropertyBoolean("sub-ass-force-margins", true)', engine)
        self.assertIn('setPropertyBoolean("sub-ass-force-margins", style.appearance.customizeAss)', engine)


if __name__ == '__main__':
    unittest.main()
