"""Controlled server/protocol tests. These do not execute the Android player/decoder."""
import http.client
import json
from pathlib import Path
import tempfile
import threading
import time
import unittest

from generate_playback_fixtures import size_vint, vint, void_header
from media_fixture_server import MediaFixtureServer


class MediaFixtureServerTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.directory = tempfile.TemporaryDirectory()
        cls.root = Path(cls.directory.name)
        (cls.root / 'sample.mp4').write_bytes(bytes(range(256)) * 16)
        cls.tail_offset = 5_000_000_000
        cls.tail = bytes(range(256)) * 240  # Exactly 60 KiB, not a fake media decoder fixture.
        with (cls.root / 'large.mkv').open('wb') as file:
            file.write(b'fixture header')
            file.seek(cls.tail_offset)
            file.write(cls.tail)
        (cls.root / 'fixtures.json').write_text(json.dumps({'large_mkv': {'file': 'large.mkv', 'cues_offset': cls.tail_offset}}))
        cls.server = MediaFixtureServer(('127.0.0.1', 0), cls.root)
        cls.thread = threading.Thread(target=lambda: cls.server.serve_forever(poll_interval=0.02), daemon=True)
        cls.thread.start()

    @classmethod
    def tearDownClass(cls):
        cls.server.shutdown()
        cls.server.server_close()
        cls.thread.join(timeout=2)
        cls.directory.cleanup()

    def request(self, path, headers=None, method='GET'):
        connection = http.client.HTTPConnection('127.0.0.1', self.server.server_port, timeout=5)
        connection.request(method, path, headers=headers or {})
        return connection, connection.getresponse()

    def test_real_64bit_tail_range_has_exact_headers_and_bytes(self):
        connection, response = self.request('/media/large.mkv', {'Range': f'bytes={self.tail_offset}-'})
        try:
            self.assertEqual(206, response.status)
            self.assertEqual(f'bytes {self.tail_offset}-{self.tail_offset + len(self.tail) - 1}/{self.tail_offset + len(self.tail)}', response.getheader('Content-Range'))
            self.assertEqual(self.tail, response.read())
        finally:
            connection.close()

    def test_unsatisfied_range_and_ignored_range_scenarios(self):
        connection, response = self.request('/media/sample.mp4', {'Range': 'bytes=9000-'})
        self.assertEqual(416, response.status)
        self.assertEqual('bytes */4096', response.getheader('Content-Range'))
        response.read(); connection.close()
        connection, response = self.request('/media/sample.mp4?ignore_range=1', {'Range': 'bytes=20-29'})
        self.assertEqual(200, response.status)
        self.assertEqual(4096, len(response.read())); connection.close()

    def test_false_success_html_matches_reported_error_document_size(self):
        connection, response = self.request('/html200')
        self.assertEqual(200, response.status)
        body = response.read()
        self.assertEqual(6617, len(body))
        self.assertTrue(body.startswith(b'<!DOCTYPE html>')); connection.close()

    def test_delays_apply_to_tail_not_initial_media_header(self):
        started = time.monotonic()
        connection, response = self.request('/media/large.mkv?tail_delay_ms=60', {'Range': f'bytes={self.tail_offset}-'})
        self.assertGreaterEqual(time.monotonic() - started, 0.05)
        self.assertEqual(self.tail, response.read()); connection.close()

    def test_staged_body_delays_media_bytes_not_headers_or_prefix(self):
        connection, response = self.request('/media/sample.mp4?pause_at_byte=1024&pause_ms=80&omit_etag=1')
        try:
            self.assertIsNone(response.getheader('ETag'))
            self.assertEqual((bytes(range(256)) * 4), response.read(1024))
            started = time.monotonic()
            self.assertEqual(3072, len(response.read()))
            self.assertGreaterEqual(time.monotonic() - started, 0.05)
        finally:
            connection.close()

    def test_truncation_is_observable_not_a_successful_complete_body(self):
        connection, response = self.request('/media/sample.mp4?truncate=1')
        self.assertEqual('4096', response.getheader('Content-Length'))
        with self.assertRaises(http.client.IncompleteRead):
            response.read()
        connection.close()

    def test_changing_validator_enforces_if_match(self):
        connection, response = self.request('/media/sample.mp4?version=1', method='HEAD')
        etag = response.getheader('ETag'); response.read(); connection.close()
        connection, response = self.request('/media/sample.mp4?version=2', {'If-Match': etag})
        self.assertEqual(412, response.status); response.read(); connection.close()

    def test_paths_cannot_escape_fixture_root(self):
        connection, response = self.request('/media/../outside-secret.txt')
        self.assertEqual(404, response.status); response.read(); connection.close()

    def test_ebml_sizes_cover_large_files_without_int_narrowing(self):
        for size in (0, 127, 1024, 5_000_000_000, (1 << 56) - 2):
            encoded = size_vint(size)
            self.assertEqual(size, vint(encoded, 0)[0])
        for extent in (2, 128, 256, 5_000_000_000):
            header = void_header(extent)
            payload_size, _ = vint(header, 1)
            self.assertEqual(extent, len(header) + payload_size)
        with self.assertRaises(ValueError):
            size_vint(1 << 56)


if __name__ == '__main__':
    unittest.main()
