"""Parse all tracked JSON/XML files, without requiring Android or a network."""
import json
from pathlib import Path
import subprocess
import unittest
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]


class ResourceIntegrityTest(unittest.TestCase):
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
                else:
                    ET.parse(path)
                checked[path.suffix] += 1
        self.assertGreater(checked['.xml'], 300)
        self.assertGreater(checked['.json'], 20)


if __name__ == '__main__':
    unittest.main()
