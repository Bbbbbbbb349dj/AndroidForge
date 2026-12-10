"""Source ownership guard; actual engine switching still requires runtime evidence."""
from pathlib import Path
import unittest
ROOT = Path(__file__).resolve().parents[1]
PLAYER = ROOT / 'composeApp/src/commonMain/kotlin/com/nuvio/app/features/player'

class PlayerRuntimeOwnership(unittest.TestCase):
    def test_surface_reattachment_cannot_clear_engine_override(self):
        ui = (PLAYER/'PlayerScreenRuntimeUi.kt').read_text()
        surface_scope = ui.split('key(playbackKey) {', 1)[1].split('PlatformPlayerSurface(', 1)[0]
        self.assertNotIn('playbackEngineOverride = null', surface_scope)
        self.assertNotIn('engineFailoverTriggered = false', surface_scope)
        owner = (PLAYER/'PlayerScreenRuntimePlaybackActions.kt').read_text()
        reset = owner.split('internal fun PlayerScreenRuntime.resetIdentityStateIfNeeded()',1)[1]
        source_reset = reset.split('val identity = activePlaybackKey',1)[0]
        self.assertIn('lastResetSourcePlaybackIdentity != sourceIdentity', source_reset)
        self.assertIn('playbackEngineOverride = null', source_reset)
        self.assertIn('engineFailoverTriggered = false', source_reset)
