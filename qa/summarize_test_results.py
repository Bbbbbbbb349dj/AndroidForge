"""Read JUnit XML evidence without treating absent results as successful tests."""
import argparse
import json
from pathlib import Path
import xml.etree.ElementTree as ET


def bounded_trace(text, limit=12000):
    if len(text) <= limit:
        return text
    # Maven/SDK failures put their actual IOException/HTTP root cause at the end.
    # Retain both ends rather than reporting only the generic test-runner wrapper.
    half = (limit - 80) // 2
    return text[:half] + '\n... middle of trace omitted; root cause retained below ...\n' + text[-half:]


def collect(root):
    totals = dict(tests=0, failures=0, errors=0, skipped=0)
    failures = []
    suites = []
    observations = []
    for path in sorted(Path(root).rglob('TEST-*.xml')):
        suite = ET.parse(path).getroot()
        if suite.tag != 'testsuite':
            continue
        counts = {key: int(suite.get(key, '0')) for key in totals}
        for key in totals:
            totals[key] += counts[key]
        suites.append({'name': suite.get('name'), **counts})
        for output in suite.findall('system-out'):
            observations.extend(line[:1000] for line in (output.text or '').splitlines()
                                if line.startswith('MKV extractor fixture: '))
        for case in suite.findall('testcase'):
            for failure in list(case.findall('failure')) + list(case.findall('error')):
                failures.append({'suite': suite.get('name'), 'test': case.get('name'),
                                 'type': failure.get('type'),
                                 'message': failure.get('message', '')[:1600],
                                 'trace': bounded_trace(failure.text or '')})
    return {'results_present': bool(suites), 'counts': totals, 'suites': suites,
            'verification_observations': observations,
            'failures': failures,
            'acceptance': 'NOT_RUNTIME_ACCEPTANCE; host tests do not certify a device, decoder or provider'}


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('root', type=Path)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    args.output.write_text(json.dumps(collect(args.root), indent=2) + '\n')
