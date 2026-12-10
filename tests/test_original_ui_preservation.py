"""Structural guard: compare retained Original function bodies to the published source.
Not a screenshot, navigation or device performance test.
"""
import json
import hashlib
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
        targets = json.loads((ROOT / 'docs/ORIGINAL_UI_COMPONENT_BODIES.json').read_text())['components']
        for path, names in targets.items():
            new = (ROOT / path).read_text()
            for name, expected in names.items():
                with self.subTest(component=name):
                    self.assertEqual(expected, hashlib.sha256(body(new, 'Original' + name).encode()).hexdigest())

    def test_original_theme_has_no_retired_style_switch(self):
        theme = (ROOT / UI / 'Theme.kt').read_text()
        for forbidden in ['LocalInterfaceStyle', 'InterfaceStyleRepository', 'resolveInterfaceColorScheme',
                          'resolveInterfaceThemeTokens', 'resolveInterfaceTypography']:
            self.assertNotIn(forbidden, theme)
        self.assertIn('typography = NuvioTypography', theme)
        self.assertIn('LocalNuvioThemeTokens provides tokens', theme)
        repository = ROOT / 'composeApp/src/commonMain/kotlin/com/nuvio/app/features/settings/InterfaceStyleRepository.kt'
        self.assertFalse(repository.exists())
        for platform, suffix in [('androidMain', 'android'), ('iosMain', 'ios')]:
            storage = (ROOT / f'composeApp/src/{platform}/kotlin/com/nuvio/app/features/settings/ThemeSettingsStorage.{suffix}.kt').read_text()
            self.assertIn('device_interface_style_v1', storage)
            migration = storage.split('actual fun removeRetiredPresentationPreference()', 1)[1].split('\n    }', 1)[0]
            self.assertNotIn('.clear(', migration)
            self.assertNotIn('removePersistentDomain', migration)

    def test_glass_background_source_unchanged(self):
        # Independent Glass Background implementation is intentionally outside this redesign.
        baseline = json.loads((ROOT / 'docs/ORIGINAL_UI_BASELINE.json').read_text())['files']
        paths = {p: h for p, h in baseline.items() if '/core/ui/background/' in p}
        self.assertTrue(paths)
        for path, expected in paths.items():
            with self.subTest(path=path):
                self.assertEqual(expected, hashlib.sha256((ROOT / path).read_bytes()).hexdigest())



if __name__ == '__main__':
    unittest.main()
