"""Read JUnit XML evidence without treating absent results as successful tests."""
import argparse
import json
from pathlib import Path
import xml.etree.ElementTree as ET


def collect(root):
    totals = dict(tests=0, failures=0, errors=0, skipped=0)
    failures = []
    suites = []
    for path in sorted(Path(root).rglob('TEST-*.xml')):
        suite = ET.parse(path).getroot()
        if suite.tag != 'testsuite':
            continue
        counts = {key: int(suite.get(key, '0')) for key in totals}
        for key in totals:
            totals[key] += counts[key]
        suites.append({'name': suite.get('name'), **counts})
        for case in suite.findall('testcase'):
            for failure in list(case.findall('failure')) + list(case.findall('error')):
                failures.append({'suite': suite.get('name'), 'test': case.get('name'),
                                 'type': failure.get('type'),
                                 'message': failure.get('message', '')[:1600],
                                 'trace': (failure.text or '')[:2400]})
    return {'results_present': bool(suites), 'counts': totals, 'suites': suites,
            'failures': failures,
            'acceptance': 'NOT_RUNTIME_ACCEPTANCE; host tests do not certify a device, decoder or provider'}


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('root', type=Path)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    args.output.write_text(json.dumps(collect(args.root), indent=2) + '\n')
