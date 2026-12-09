#!/usr/bin/env python3
"""Controlled, local synthetic-media HTTP fixture. Not a proxy or production streaming service.

Examples: /media/large-tail-cues.mkv?tail_delay_ms=17000, /html200,
/media/compatible-faststart.mp4?ignore_range=1, ?wrong_range=1, ?truncate=1,
?header_delay_ms=500, ?body_delay_ms=500, ?bytes_per_second=65536.
Only filenames under --root are served. Traces exclude request headers/query values.
"""
import argparse
from collections import deque
import hashlib
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
from pathlib import Path
import re
import threading
import time
from urllib.parse import parse_qs, unquote, urlsplit


class MediaFixtureServer(ThreadingHTTPServer):
    daemon_threads = True
    allow_reuse_address = True

    def __init__(self, address, root):
        self.root = Path(root).resolve()
        self.traces = deque(maxlen=4096)
        self.trace_lock = threading.Lock()
        self.manifest = json.loads((self.root / 'fixtures.json').read_text()) if (self.root / 'fixtures.json').is_file() else {}
        super().__init__(address, FixtureHandler)

    def trace(self, item):
        with self.trace_lock:
            self.traces.append(item)


class FixtureHandler(BaseHTTPRequestHandler):
    protocol_version = 'HTTP/1.1'

    def log_message(self, *_args):
        pass  # No signed URLs or provider/user headers in logs.

    def do_HEAD(self):
        self.serve(head=True)

    def do_GET(self):
        self.serve(head=False)

    def simple(self, status, body, mime='text/plain', headers=None, head=False):
        self.send_response(status)
        self.send_header('Content-Type', mime)
        self.send_header('Content-Length', str(len(body)))
        for key, value in (headers or {}).items():
            self.send_header(key, value)
        self.end_headers()
        if not head:
            self.wfile.write(body)

    def serve(self, head):
        started = time.monotonic()
        parsed = urlsplit(self.path)
        path = unquote(parsed.path)
        query = parse_qs(parsed.query)
        def number(key, maximum=60_000):
            try:
                return min(maximum, max(0, int(query.get(key, ['0'])[0])))
            except ValueError:
                return 0
        # Isolated synthetic addon for exercising the real Player Sources UI; no accounts/providers.
        if path == '/source-switch-addon/manifest.json':
            self.simple(200, json.dumps({'id': 'local.source-switch', 'version': '1.0.0',
                'name': 'Source switch fixture', 'description': 'Synthetic lifecycle regression',
                'types': ['movie'], 'resources': ['stream', 'meta'], 'catalogs': []}).encode(),
                'application/json', head=head)
            return
        if path.startswith('/source-switch-addon/meta/movie/'):
            self.simple(200, json.dumps({'meta': {'id': 'local:source-switch', 'type': 'movie',
                'name': 'Source launch fixture', 'description': 'Synthetic source launch regression.',
                'releaseInfo': '2026', 'runtime': '1 min'}}).encode(), 'application/json', head=head)
            return
        if path.startswith('/source-switch-addon/stream/movie/'):
            streams = [{'name': label, 'url': 'http://127.0.0.1:8088' + url}
                       for label, url in [('Fixture source A', '/media/h264.mp4'),
                                          ('Fixture source B', '/media/h264.mkv'),
                                          ('Fixture unavailable', '/http/404')]]
            self.simple(200, json.dumps({'streams': streams}).encode(), 'application/json', head=head)
            return
        if path == '/trace':
            with self.server.trace_lock:
                body = json.dumps(list(self.server.traces)).encode()
            self.simple(200, body, 'application/json', head=head)
            return
        if path == '/html200':
            body = b'<!DOCTYPE html><html><title>404 Not Found</title></html>'
            self.simple(200, body.ljust(6617, b' '), 'video/mp4', head=head)
            return
        if path == '/json200':
            self.simple(200, b'{"error":"expired fixture source"}', 'application/octet-stream', head=head)
            return
        if path == '/empty200':
            self.simple(200, b'', head=head)
            return
        if path.startswith('/http/'):
            try:
                status = int(path.rsplit('/', 1)[-1])
            except ValueError:
                status = 400
            if status not in (401, 403, 404, 410, 416, 429, 500, 503):
                status = 400
            self.simple(status, b'Controlled HTTP error', headers={'Retry-After': str(number('retry_after', 3600))}, head=head)
            return
        if not path.startswith('/media/'):
            self.simple(404, b'Unknown fixture', head=head)
            return
        relative = path.removeprefix('/media/')
        candidate = (self.server.root / relative).resolve()
        if not candidate.is_relative_to(self.server.root) or not candidate.is_file():
            self.simple(404, b'Unknown fixture', head=head)
            return
        size = candidate.stat().st_size
        version = query.get('version', ['1'])[0]
        etag = '"' + hashlib.sha256(f'{candidate.name}:{size}:{candidate.stat().st_mtime_ns}:{version}'.encode()).hexdigest() + '"'
        if self.headers.get('If-Match') not in (None, etag, '*'):
            self.simple(412, b'Fixture version changed', head=head)
            return
        start, end, status = 0, size - 1, 200
        requested = self.headers.get('Range')
        if requested and not number('ignore_range') and self.headers.get('If-Range') in (None, etag):
            match = re.fullmatch(r'bytes=(\d+)-(\d*)', requested)
            if not match:
                self.simple(416, b'', headers={'Content-Range': f'bytes */{size}'}, head=head)
                return
            start = int(match[1])
            end = min(size - 1, int(match[2])) if match[2] else size - 1
            if start > end or start >= size:
                self.simple(416, b'', headers={'Content-Range': f'bytes */{size}'}, head=head)
                return
            status = 206
        tail = self.server.manifest.get('large_mkv', {})
        tail_delay = number('tail_delay_ms') if candidate.name == tail.get('file') and start >= tail.get('cues_offset', size) else 0
        time.sleep((number('header_delay_ms') + tail_delay) / 1000)
        self.send_response(status)
        content_type = {'mkv': 'video/x-matroska', 'mp4': 'video/mp4', 'm3u8': 'application/vnd.apple.mpegurl', 'ts': 'video/mp2t'}.get(candidate.suffix[1:], 'application/octet-stream')
        self.send_header('Content-Type', 'text/plain' if number('wrong_mime') else content_type)
        self.send_header('Accept-Ranges', 'bytes')
        if not number('omit_etag'):
            self.send_header('ETag', etag)
        self.send_header('Content-Length', str(end - start + 1))
        if status == 206:
            reported_start = start + 1 if number('wrong_range') else start
            self.send_header('Content-Range', f'bytes {reported_start}-{end}/{size}')
        self.end_headers()
        headers_at = time.monotonic()
        sent = 0
        disconnected = False
        first_byte_at = None
        if not head:
            time.sleep(number('body_delay_ms') / 1000)
            remaining = end - start + 1
            if number('truncate'):
                remaining //= 2
                self.close_connection = True
            rate = number('bytes_per_second', 64 * 1024 * 1024)
            body_started = time.monotonic()
            pause_at = number('pause_at_byte', (1 << 63) - 1)
            pause_ms = number('pause_ms')
            paused = not (pause_ms and start <= pause_at <= end)
            try:
                with candidate.open('rb') as media:
                    media.seek(start)
                    while remaining:
                        absolute = start + sent
                        if not paused and absolute == pause_at:
                            time.sleep(pause_ms / 1000)
                            paused = True
                        block_size = min(64 * 1024, remaining)
                        if not paused:
                            block_size = min(block_size, pause_at - absolute)
                        block = media.read(block_size)
                        if not block:
                            break
                        self.wfile.write(block)
                        self.wfile.flush()
                        if first_byte_at is None:
                            first_byte_at = time.monotonic()
                        sent += len(block)
                        remaining -= len(block)
                        if rate:
                            time.sleep(max(0, sent / rate - (time.monotonic() - body_started)))
            except (BrokenPipeError, ConnectionResetError):
                disconnected = True
        finished = time.monotonic()
        self.server.trace({'file': candidate.name, 'method': self.command, 'status': status,
                           'range_start': start, 'range_end': end, 'resource_bytes': size, 'sent_bytes': sent,
                           'headers_ms': round((headers_at - started) * 1000, 3),
                           'first_body_ms': None if first_byte_at is None else round((first_byte_at - started) * 1000, 3),
                           'total_ms': round((finished - started) * 1000, 3), 'client_disconnected': disconnected})


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--root', type=Path, default=Path('.cache/playback-fixtures'))
    parser.add_argument('--host', default='0.0.0.0')
    parser.add_argument('--port', type=int, default=8088)
    args = parser.parse_args()
    server = MediaFixtureServer((args.host, args.port), args.root)
    print(f'Synthetic media fixture listening on {args.host}:{server.server_port}', flush=True)
    try:
        server.serve_forever()
    finally:
        server.server_close()


if __name__ == '__main__':
    main()
