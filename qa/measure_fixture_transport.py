#!/usr/bin/env python3
"""Measure the controlled fixture transport, NOT Android startup or before/after app performance."""
import argparse
import http.client
import json
import math
from pathlib import Path
import statistics
import threading
import time

from media_fixture_server import MediaFixtureServer


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--root', type=Path, default=Path('.cache/playback-fixtures'))
    parser.add_argument('--samples', type=int, default=3)
    parser.add_argument('--tail-delay-ms', type=int, default=17_000)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    if not 1 <= args.samples <= 20 or not 0 <= args.tail_delay_ms <= 60_000:
        parser.error('samples must be1..20 and delay0..60000ms')
    server = MediaFixtureServer(('127.0.0.1', 0), args.root)
    tail = server.manifest['large_mkv']
    worker = threading.Thread(target=lambda: server.serve_forever(poll_interval=0.02), daemon=True)
    worker.start()
    results = []
    try:
        for sample in range(args.samples):
            for label, filename, start, length, delay in [
                ('initial_media_header', 'compatible-faststart.mp4', 0, 65_536, 0),
                ('delayed_mkv_tail', tail['file'], tail['cues_offset'], tail['cues_range_bytes'], args.tail_delay_ms),
            ]:
                connection = http.client.HTTPConnection('127.0.0.1', server.server_port, timeout=70)
                began = time.perf_counter()
                try:
                    connection.request('GET', f'/media/{filename}?tail_delay_ms={delay}', headers={'Range': f'bytes={start}-{start + length - 1}'})
                    response = connection.getresponse()
                    headers_at = time.perf_counter()
                    first = response.read(1)
                    first_at = time.perf_counter()
                    body = first + response.read()
                    ended = time.perf_counter()
                    if response.status != 206 or len(body) != length:
                        raise RuntimeError('Controlled range did not return exact206 bytes')
                    results.append({'scenario': label, 'sample': sample + 1, 'status': response.status,
                                    'range_start': start, 'bytes': len(body), 'content_range': response.getheader('Content-Range'),
                                    'headers_ttfb_ms': (headers_at - began) * 1000,
                                    'first_byte_ms': (first_at - began) * 1000,
                                    'body_after_headers_ms': (ended - headers_at) * 1000,
                                    'total_ms': (ended - began) * 1000})
                finally:
                    connection.close()
    finally:
        server.shutdown(); server.server_close(); worker.join(timeout=2)
    summary = {}
    for scenario in sorted({row['scenario'] for row in results}):
        summary[scenario] = {}
        for metric in ('headers_ttfb_ms', 'first_byte_ms', 'body_after_headers_ms', 'total_ms'):
            values = sorted(row[metric] for row in results if row['scenario'] == scenario)
            summary[scenario][metric] = {'median': statistics.median(values), 'p95_nearest_rank': values[math.ceil(len(values) * .95) - 1], 'max': max(values)}
    report = {'scope': 'Controlled synthetic HTTP transport only; NOT Android first-frame/decoder/device metrics or app before/after comparison',
              'samples_per_scenario': args.samples, 'configured_tail_delay_ms': args.tail_delay_ms,
              'fixture_large_mkv': tail, 'measurements': results, 'summary_ms': summary}
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(report, indent=2) + '\n')
    print(json.dumps(summary, indent=2))


if __name__ == '__main__':
    main()
