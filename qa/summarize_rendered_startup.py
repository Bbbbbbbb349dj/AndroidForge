"""Summarize only actual Android renderer callback measurements; missing rows fail acceptance."""
import argparse
from collections import defaultdict
import json
import math
from pathlib import Path


def summarize(rows, expected_samples=3):
    groups = defaultdict(list)
    for row in rows:
        groups[(row['scenario'], row['libass'], row['deferred'])].append(row)
    summaries = []
    expected = {(scenario, libass, deferred) for scenario in ('A-staged-7040ms', 'B-tail-and-media-24850ms')
                for libass in (False, True) for deferred in (False, True)}
    complete = set(groups) == expected
    for (scenario, libass, deferred), values in sorted(groups.items()):
        times = sorted(row['frame_ms'] for row in values)
        identities = [row['sample'] for row in values]
        valid = (len(times) == expected_samples and len(set(identities)) == len(identities)
                 and all(isinstance(t, (int, float)) and math.isfinite(t) and t >= 0 for t in times))
        complete &= valid
        if not valid:
            summaries.append(dict(scenario=scenario, libass=libass, deferred=deferred, samples=len(times), valid=False))
            continue
        n = len(times)
        median = times[n // 2] if n % 2 else (times[n // 2 - 1] + times[n // 2]) / 2
        summaries.append(dict(scenario=scenario, libass=libass, deferred=deferred, samples=n, valid=True,
                              median_ms=median, p95_ms=times[math.ceil(n * .95) - 1], max_ms=times[-1]))
    return dict(status='MEASURED_EMULATOR_ONLY' if complete else 'INCOMPLETE', groups=summaries,
                sample_count=len(rows), source='actual onRenderedFirstFrame callback timestamps',
                limitations=['Not Moto or ARM64 hardware certification',
                             'Controlled injected network stalls, not the original remote provider',
                             'Identical explicit min1s/max2s/start1s buffers on both sides',
                             'Small samples: nearest-rank p95 may equal maximum'])


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('input', type=Path)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--samples', type=int, default=3)
    args = parser.parse_args()
    rows = [json.loads(line) for line in args.input.read_text().splitlines() if line.strip()] if args.input.is_file() else []
    result = summarize(rows, args.samples)
    args.output.write_text(json.dumps(result, indent=2) + '\n')
    print(json.dumps(result, indent=2))
    if result['status'] == 'INCOMPLETE':
        raise SystemExit(1)
