"""Parse tracked JSON/XML; separately pin two known truncated historical captures.
No app resource or new evidence is exempted. This does not certify old capture completeness.
"""
import hashlib
import json
from pathlib import Path
import subprocess
import unittest
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]

# Historical truncated UI-automator captures are immutable evidence, NOT app resources.
# Keep exact bytes and record this limitation instead of repairing/fabricating captures.
KNOWN_TRUNCATED_EVIDENCE = {
    'docs/qa/evidence/player330-before/downloads-navigation-label.xml': '384bcef13dc6954e40dce2e42b3947df0b9b7692020bddb829d6786a4ff5fec3',
    'docs/qa/evidence/player331-after/downloads-readable-navigation.xml': 'caaa4cf9903bddbba3391c9c7ab1b8191c10d75ab311910427de28509fb84de5',
}


class ResourceIntegrityTest(unittest.TestCase):
    def test_historical_truncated_captures_remain_preserved_and_are_not_runtime_resources(self):
        for name, expected in KNOWN_TRUNCATED_EVIDENCE.items():
            with self.subTest(path=name):
                path = ROOT / name
                self.assertEqual(expected, hashlib.sha256(path.read_bytes()).hexdigest())
                self.assertTrue(name.startswith('docs/qa/evidence/'))
                with self.assertRaises(ET.ParseError):
                    ET.parse(path)

    def test_all_tracked_json_and_xml_parse(self):
        paths = subprocess.check_output(['git', 'ls-files', '-z'], cwd=ROOT).decode().split('\0')
        checked = {'.json': 0, '.xml': 0}
        for name in paths:
            path = ROOT / name
            if path.suffix not in checked or not path.is_file():
                continue
            with self.subTest(path=name):
                if path.suffix == '.json':
                    json.loads(path.read_text())
                elif name not in KNOWN_TRUNCATED_EVIDENCE:
                    ET.parse(path)
                else:
                    self.assertEqual(KNOWN_TRUNCATED_EVIDENCE[name], hashlib.sha256(path.read_bytes()).hexdigest())
                checked[path.suffix] += 1
        self.assertGreater(checked['.xml'], 300)
        self.assertGreater(checked['.json'], 20)


if __name__ == '__main__':
    unittest.main()
