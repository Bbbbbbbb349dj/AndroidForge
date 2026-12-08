import io
import json
import unittest
from unittest.mock import Mock, patch
import probe_download_source as source


class Response:
    status = 206

    def __init__(self, headers=None, body=b'a'*65536):
        self.headers = headers or {'Content-Type': 'video/x-matroska', 'Content-Length': '65536',
                                   'Content-Range': 'bytes 1048576-1114111/869024034'}
        self.body = io.BytesIO(body)

    def getheader(self, key, default=None):
        return self.headers.get(key, default)

    def read1(self, size):
        return self.body.read(size)


class ProbeTest(unittest.TestCase):
    def test_nonzero_range_is_checked_without_retaining_payload_or_url(self):
        conn = Mock()
        with patch.object(source, 'request', return_value=(conn, Response(), 0)):
            report = source.probe('https://fixture.invalid/?token=PRIVATE', 'resume', byte_range=(1048576,1114111))
        self.assertTrue(report['range_start_matches'])
        self.assertEqual(65536, report['received_bytes'])
        self.assertNotIn('PRIVATE', json.dumps(report))
        conn.close.assert_called_once()

    def test_error_document_does_not_escape_into_report(self):
        response = Response({'Content-Type': 'text/html'}, b'invalid expired PRIVATE_URL')
        response.status = 403
        with patch.object(source, 'request', return_value=(Mock(), response, 0)):
            report = source.probe('https://fixture.invalid/', 'error')
        self.assertTrue(report['error_document'])
        self.assertTrue(report['expired_keyword'])
        self.assertNotIn('PRIVATE_URL', json.dumps(report))

    def test_exception_message_cannot_leak_source_token(self):
        with patch.object(source, 'request', side_effect=TimeoutError('https://fixture.invalid/?token=PRIVATE')):
            report = source.probe('https://fixture.invalid/', 'timeout')
        self.assertEqual('TimeoutError', report['error_type'])
        self.assertNotIn('PRIVATE', json.dumps(report))

    def test_private_addresses_are_rejected_before_connecting(self):
        with patch.object(source.socket, 'getaddrinfo', return_value=[(None,None,None,None,('127.0.0.1',443))]), patch.object(source, 'PinnedHTTPS') as connection:
            with self.assertRaises(ValueError):
                source.request('https://fixture.invalid/', 'GET', {})
            connection.assert_not_called()


if __name__ == '__main__':
    unittest.main()
