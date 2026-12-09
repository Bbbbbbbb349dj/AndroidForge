#!/usr/bin/env python3
"""Fail closed on missing/failed real API36 rows and changed production playback source."""
import argparse
import json
import subprocess
import time


def api(path):
    return json.loads(subprocess.check_output(['gh', 'api', path], text=True))


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--run', required=True, type=int)
    parser.add_argument('--source', required=True)
    parser.add_argument('--wait-seconds', type=int, default=0)
    args = parser.parse_args()
    repository = 'Bbbbbbbb349dj/AndroidForge'
    deadline = time.monotonic() + args.wait_seconds
    while True:
        run = api(f'repos/{repository}/actions/runs/{args.run}')
        if run['status'] == 'completed': break
        if time.monotonic() >= deadline: raise SystemExit('Local API36 validation is incomplete; no release publication')
        time.sleep(25)
    if run['conclusion'] != 'success' or run['head_sha'] != args.source:
        raise SystemExit('Local API36 run failed or source attribution differs; no release publication')
    checks = api(f'repos/{repository}/commits/{args.source}/check-runs?per_page=100')['check_runs']
    check = next((c for c in checks if c['name'] == 'local-playback-api36-matrix'), None)
    if not check or check['conclusion'] != 'success': raise SystemExit('Missing passed API36 matrix')
    record = json.loads(check['output']['text'])
    rows = record['rows']
    expected = {(name, transport) for name in ('h264.mp4', 'h264.mkv', 'h264-10.mkv', 'hevc.mp4',
        'hevc-10.mkv', 'av1.mkv', 'av1-10.mkv', 'multi-audio.mkv', 'hevc10-aac51-multi.mkv') for transport in ('file', 'content', 'http')}
    if record['source_sha'] != args.source or record['api'] != 36 or len(rows) != 27:
        raise SystemExit('Wrong/missing API36 matrix source, API or row count')
    if {(r['fixture'], r['transport']) for r in rows} != expected or not all(
        r['status'] == 'passed' and r.get('firstFrame') and r.get('decoderInitialized') and r.get('positionMs', 0) >= 500
        and (r['fixture'] not in ('multi-audio.mkv', 'hevc10-aac51-multi.mkv') or r.get('audioSwitch'))
        and (r['fixture'] != 'hevc10-aac51-multi.mkv' or r.get('audioSinkAdvancing')) for r in rows):
        raise SystemExit('Actual first-frame/decoder/audio-selection validation incomplete')
    subprocess.run(['git', 'fetch', 'origin', args.source, '--depth=1'], check=True)
    subprocess.run(['git', 'diff', '--exit-code', args.source, 'HEAD', '--', 'composeApp/src', 'androidApp/src',
                    'androidApp/src/main/cpp', 'native'], check=True)
    print('27/27 real API36 synthetic codec/container/URI rows passed; tested production source unchanged.')
    print('This is not physical ARM64 phone or exact user episode certification.')


if __name__ == '__main__': main()
