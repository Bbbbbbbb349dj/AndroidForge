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
                    retained = body(new, 'Original' + name)
                    # The current user explicitly requests Library badges in Classic too.
                    # Permit ONLY these exact additive overlay calls. Keep the historical
                    # hashes and verify every other byte of the retained body unchanged.
                    additions = {
                        'NuvioPosterCard': '            LibraryMembershipBadges(libraryIdentity)\n',
                        'DetailHero': (
                            '                LibraryMembershipBadges(\n'
                            '                    com.nuvio.app.features.library.LibraryContentIdentity(meta.id, meta.type),\n'
                            '                    Modifier.padding(top = 64.dp, start = 12.dp))\n'
                        ),
                    }
                    if name in additions:
                        self.assertEqual(1, retained.count(additions[name]))
                        retained = retained.replace(additions[name], '', 1)
                    self.assertEqual(expected, hashlib.sha256(retained.encode()).hexdigest())

    def test_presentation_switch_does_not_key_or_recreate_app_tree(self):
        theme = (ROOT / UI / 'Theme.kt').read_text()
        self.assertIn('LocalInterfaceStyle provides interfaceStyle', theme)
        self.assertNotRegex(theme, r'key\(\s*interfaceStyle')
        repository = (ROOT / 'composeApp/src/commonMain/kotlin/com/nuvio/app/features/settings/InterfaceStyleRepository.kt').read_text()
        for forbidden in ['DownloadsRepository', 'WatchProgressRepository', 'AddonRepository', '.clear(', 'PlayerSettingsRepository']:
            self.assertNotIn(forbidden, repository)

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
