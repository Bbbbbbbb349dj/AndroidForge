"""Protocol checks for disposable UI fixtures (not production engine certification)."""
from contextlib import closing
import http.client
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
from pathlib import Path
import tempfile
import threading
import unittest

import download_engine_fixture as engine
import exploratory_fixture as fixture


class FixtureTests(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.original = engine.ROOT
        engine.ROOT = Path(self.temporary.name)
        engine.COUNTS.clear()
        engine.EVENTS.clear()
        (engine.ROOT / 'sample.mp4').write_bytes(bytes(range(251)) * 2048)
        (engine.ROOT / 'hls').mkdir()
        (engine.ROOT / 'hls/index.m3u8').write_text('#EXTM3U\n#EXT-X-ENDLIST\n')

        class Handler(BaseHTTPRequestHandler):
            def do_GET(self):
                if not engine.handle(self):
                    self.send_error(404)
            def log_message(self, *args):
                pass
        self.server = ThreadingHTTPServer(('127.0.0.1', 0), Handler)
        self.thread = threading.Thread(target=self.server.serve_forever, daemon=True)
        self.thread.start()

    def tearDown(self):
        self.server.shutdown()
        self.server.server_close()
        self.thread.join()
        engine.ROOT = self.original
        self.temporary.cleanup()

    def get(self, path, headers=None):
        connection = http.client.HTTPConnection('127.0.0.1', self.server.server_port, timeout=2)
        connection.request('GET', path, headers=headers or {})
        return connection, connection.getresponse()

    def test_ranges_are_exact_and_requests_are_persisted_for_cross_process_reporting(self):
        connection, response = self.get('/engine/sample.mp4?episode=one', {'Range': 'bytes=123-456'})
        with closing(connection):
            self.assertEqual(response.status, 206)
            self.assertEqual(response.getheader('Content-Range'), 'bytes 123-456/514048')
            self.assertEqual(response.read(), (engine.ROOT/'sample.mp4').read_bytes()[123:457])
        events = [json.loads(line) for line in (engine.ROOT/'requests.jsonl').read_text().splitlines()]
        self.assertEqual(events[0]['start'], 123)
        self.assertEqual(events[0]['end'], 456)

    def test_disconnect_is_bounded_and_subsequent_request_can_resume(self):
        for _ in range(2):
            connection, response = self.get('/engine/disconnect.mp4', {'Range': 'bytes=0-'})
            with closing(connection):
                with self.assertRaises(http.client.IncompleteRead):
                    response.read()
        connection, response = self.get('/engine/disconnect.mp4', {'Range': 'bytes=100000-'})
        with closing(connection):
            self.assertEqual(response.status, 206)
            self.assertEqual(response.read(), (engine.ROOT/'sample.mp4').read_bytes()[100000:])

    def test_adaptive_redirects_keep_correct_relative_manifest_base(self):
        connection, response = self.get('/engine/opaque-hls')
        with closing(connection):
            self.assertEqual(response.status, 302)
            self.assertEqual(response.getheader('Location'), '/engine/hls/index.m3u8')
            response.read()
        connection, response = self.get('/engine/hls/index.m3u8')
        with closing(connection):
            self.assertEqual(response.status, 200)
            self.assertIn('mpegurl', response.getheader('Content-Type'))
            self.assertTrue(response.read().startswith(b'#EXTM3U'))

    def test_failures_and_path_traversal_do_not_serve_media(self):
        for path, expected in [('/engine/unavailable.mp4', 404), ('/engine/expired.mp4', 410), ('/engine/../unrelated', 404)]:
            connection, response = self.get(path)
            with closing(connection):
                self.assertEqual(response.status, expected)
                response.read()

    def test_batches_are_unique_paused_and_never_auto_start_from_seeding(self):
        items = engine.items()
        self.assertEqual(len(items), 28+48+100)
        self.assertEqual(len({item['fileName'] for item in items}), len(items))
        self.assertEqual({item['status'] for item in items}, {'Paused'})
        self.assertTrue(all(item['sourceUrl'].startswith(fixture.BASE+'/engine/') for item in items))


if __name__ == '__main__':
    unittest.main()
