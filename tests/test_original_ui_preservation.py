"""Structural guard: compare retained Original function bodies to the published source.
Not a screenshot, navigation or device performance test.
"""
import re
import subprocess
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
UI = 'composeApp/src/commonMain/kotlin/com/nuvio/app/core/ui/'


def body(text, name):
    # Kotlin signatures here have lambda defaults with braces: take the function body marker.
    start = text.index('fun ' + name + '(')
    start = text.index(') {', start) + 2
    depth = 0
    # Brace balancing suffices for these preserved functions (balanced braces in strings).
    for i in range(start, len(text)):
        if text[i] == '{':
            depth += 1
        elif text[i] == '}':
            depth -= 1
            if depth == 0:
                return text[start:i + 1]
    raise AssertionError('Unterminated ' + name)


class OriginalUiPreservationTest(unittest.TestCase):
    def test_retained_bodies_match_pre_redesign(self):
        targets = {
            UI + 'Components.kt': ['NuvioSurfaceCard', 'NuvioScreenHeader', 'NuvioPrimaryButton', 'NuvioSectionLabel'],
            UI + 'ShelfComponents.kt': ['NuvioPosterCard'],
            'composeApp/src/commonMain/kotlin/com/nuvio/app/features/details/components/DetailHero.kt': ['DetailHero'],
        }
        for path, names in targets.items():
            old = subprocess.check_output(['git', 'show', '850b366:' + path], cwd=ROOT, text=True)
            new = (ROOT / path).read_text()
            for name in names:
                with self.subTest(component=name):
                    self.assertEqual(body(old, name), body(new, 'Original' + name))

    def test_presentation_switch_does_not_key_or_recreate_app_tree(self):
        theme = (ROOT / UI / 'Theme.kt').read_text()
        self.assertIn('LocalInterfaceStyle provides interfaceStyle', theme)
        self.assertNotRegex(theme, r'key\(\s*interfaceStyle')
        repository = (ROOT / 'composeApp/src/commonMain/kotlin/com/nuvio/app/features/settings/InterfaceStyleRepository.kt').read_text()
        for forbidden in ['DownloadsRepository', 'WatchProgressRepository', 'AddonRepository', '.clear(', 'PlayerSettingsRepository']:
            self.assertNotIn(forbidden, repository)

    def test_glass_background_source_unchanged(self):
        # Independent Glass Background implementation is intentionally outside this redesign.
        paths = subprocess.check_output(['git', 'diff', '--name-only', '850b366', '--', 'composeApp/src/commonMain/kotlin/com/nuvio/app/core/ui/background'], cwd=ROOT, text=True)
        self.assertEqual('', paths.strip())


if __name__ == '__main__':
    unittest.main()
