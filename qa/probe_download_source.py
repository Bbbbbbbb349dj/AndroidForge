#!/usr/bin/env python3
"""Bounded, payload-free source diagnostics. Input URL is never logged or saved in a report."""
import base64
import hashlib
import http.client
import ipaddress
import json
import os
from pathlib import Path
import re
import socket
import ssl
import subprocess
import time
from urllib.parse import urljoin, urlsplit


def api(path, payload=None):
    args = ['gh', 'api', path]
    if payload is not None:
        args += ['--method', 'POST', '--input', '-']
    result = subprocess.run(args, input=json.dumps(payload) if payload is not None else None,
                            capture_output=True, text=True, timeout=30)
    if result.returncode:
        raise RuntimeError('Diagnostic mailbox API request failed')
    return json.loads(result.stdout)


def publish(name, text):
    api(f"repos/{os.environ['GITHUB_REPOSITORY']}/check-runs", dict(
        name=name, head_sha=os.environ['GITHUB_SHA'], status='completed', conclusion='neutral',
        output=dict(title=name, summary='Bounded source diagnostics; URL and media payload omitted.', text=json.dumps(text))))


class PinnedHTTPS(http.client.HTTPSConnection):
    """Connect to the validated public IP; do not re-resolve DNS after the safety check."""
    def __init__(self, host, ip):
        super().__init__(host, timeout=15, context=ssl.create_default_context())
        self.ip = ip

    def connect(self):
        raw = socket.create_connection((self.ip, self.port), self.timeout)
        self.sock = self._context.wrap_socket(raw, server_hostname=self.host)


def request(url, method, headers):
    redirects = 0
    while True:
        parts = urlsplit(url)
        if parts.scheme != 'https' or not parts.hostname or parts.username or parts.password or parts.port not in (None, 443):
            raise ValueError('Unsafe URL target')
        addresses = socket.getaddrinfo(parts.hostname, 443, type=socket.SOCK_STREAM)
        ips = list(dict.fromkeys(a[4][0] for a in addresses))
        if not ips or any(not ipaddress.ip_address(ip).is_global for ip in ips):
            raise ValueError('Non-public URL target')
        conn = PinnedHTTPS(parts.hostname, ips[0])
        try:
            conn.request(method, (parts.path or '/') + ('?' + parts.query if parts.query else ''), headers=headers)
            response = conn.getresponse()
            if response.status in (301, 302, 303, 307, 308):
                location = response.getheader('Location')
                conn.close()
                if not location or redirects >= 4:
                    raise ValueError('Redirect limit')
                url = urljoin(url, location)
                redirects += 1
                continue
            return conn, response, redirects
        except BaseException:
            conn.close()
            raise


def probe(url, label, method='GET', byte_range=None, budget=20, limit=65536):
    started = time.monotonic()
    report = dict(probe=label, request_method=method)
    headers = {'User-Agent': 'okhttp/4.12.0', 'Accept-Encoding': 'identity'}
    if byte_range:
        headers['Range'] = f'bytes={byte_range[0]}-{byte_range[1]}'
        report['requested_range'] = list(byte_range)
    conn = None
    try:
        conn, response, redirects = request(url, method, headers)
        report.update(status=response.status, redirects=redirects,
                      headers_ms=round((time.monotonic()-started)*1000))
        # Only constrained protocol metadata is returned; arbitrary header/body text is not published.
        mime = response.getheader('Content-Type', '').split(';')[0].strip().lower()
        report['content_type'] = mime if re.fullmatch(r'[a-z0-9.+-]+/[a-z0-9.+-]+', mime) else 'unknown'
        report['has_etag'] = bool(response.getheader('ETag'))
        report['has_last_modified'] = bool(response.getheader('Last-Modified'))
        report['accepts_byte_ranges_header'] = response.getheader('Accept-Ranges', '').strip().lower() == 'bytes'
        length = response.getheader('Content-Length', '')
        report['content_length'] = int(length) if length.isdigit() else None
        content_range = response.getheader('Content-Range', '')
        match = re.fullmatch(r'bytes (\d+)-(\d+)/(\d+|\*)', content_range)
        if match:
            report['returned_range'] = [int(match[1]), int(match[2]), None if match[3]=='*' else int(match[3])]
        if byte_range:
            report['range_start_matches'] = bool(match and int(match[1]) == byte_range[0])
            report['ignored_range'] = response.status == 200
        if method == 'HEAD':
            return report
        # Never stream an error page or challenge as media.
        error_like = response.status >= 400 or mime in ('text/html', 'application/json', 'text/plain')
        if error_like:
            body = response.read1(4096).lower()
            report.update(error_document=True, expired_keyword=b'expired' in body,
                          challenge_keyword=b'cf-chl' in body or b'challenge' in body,
                          invalid_keyword=b'invalid' in body)
            return report
        total = 0
        samples = []
        digest = hashlib.sha256()
        next_sample = 10
        while total < limit and time.monotonic()-started < budget:
            # read1 prevents a trickle from resetting socket timeout while filling a huge read().
            chunk = response.read1(min(65536, limit-total))
            if not chunk:
                report['reached_eof'] = True
                break
            total += len(chunk)
            if total <= 65536:
                digest.update(chunk)
            elapsed = time.monotonic()-started
            if elapsed >= next_sample:
                samples.append(dict(seconds=round(elapsed, 2), bytes=total))
                next_sample += 10
        report.update(received_bytes=total, elapsed_seconds=round(time.monotonic()-started, 2),
                      capped=total >= limit, time_budget_reached=time.monotonic()-started >= budget,
                      samples=samples)
        # This hash is useful only for comparing a repeated small probe; no media bytes are retained.
        if total and limit == 65536:
            report['prefix_hash'] = digest.hexdigest()
    except Exception as error:
        report['error_type'] = type(error).__name__ # Never str(error): many exceptions include the URL.
        report['elapsed_seconds'] = round(time.monotonic()-started, 2)
    finally:
        if conn is not None:
            conn.close()
    return report


def main():
    run = os.environ['GITHUB_RUN_ID']
    folder = Path(os.environ['RUNNER_TEMP']) / ('source-probe-' + run)
    folder.mkdir(mode=0o700, exist_ok=True)
    private = folder / 'recipient.key'
    cert = folder / 'recipient.pem'
    try:
        subprocess.run(['openssl', 'req', '-x509', '-newkey', 'rsa:2048', '-nodes', '-days', '1',
                        '-subj', '/CN=Ephemeral source diagnostics', '-keyout', str(private), '-out', str(cert)],
                       check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        private.chmod(0o600)
        publish('download-source-probe-ready-' + run, dict(run=run, certificate=cert.read_text()))
        envelope = None
        deadline = time.monotonic()+240
        while time.monotonic() < deadline:
            checks = api(f"repos/{os.environ['GITHUB_REPOSITORY']}/commits/{os.environ['GITHUB_SHA']}/check-runs?per_page=100")['check_runs']
            for check in checks:
                if check['name'] == 'download-source-probe-request-' + run:
                    envelope = json.loads(check['output']['text'])['envelope']
                    break
            if envelope:
                break
            time.sleep(5)
        if not envelope:
            publish('download-source-probe-result-' + run, dict(error='Encrypted source handoff timed out'))
            return
        ciphertext = base64.b64decode(envelope, validate=True)
        if len(ciphertext) > 16384:
            raise ValueError('Envelope too large')
        decrypted = subprocess.run(['openssl', 'cms', '-decrypt', '-binary', '-inform', 'DER', '-inkey', str(private)],
                                   input=ciphertext, capture_output=True, timeout=10)
        if decrypted.returncode:
            raise ValueError('Envelope decryption failed')
        url = decrypted.stdout.decode().strip()
        if not 1 <= len(url) <= 8192:
            raise ValueError('URL size invalid')
        # Actual plain GET goes first: a server rejecting Range is not a failed download.
        reports = [probe(url, 'plain_single_connection', budget=25, limit=4*1024*1024),
                   probe(url, 'initial_range', byte_range=(0,65535)),
                   probe(url, 'resume_range', byte_range=(1048576,1114111))]
        if not any(r.get('status') == 429 for r in reports):
            from concurrent.futures import ThreadPoolExecutor
            with ThreadPoolExecutor(max_workers=3) as pool:
                reports += list(pool.map(lambda pair: probe(url, 'concurrent_range_' + str(pair[0]),
                    byte_range=pair[1]), enumerate([(0,65535),(1048576,1114111),(2097152,2162687)])))
        environment = dict(os.environ, NUVIO_TEST_SOURCE_URL=url, NUVIO_SOURCE_RESULT_DIR=str(folder))
        # Do not stream test/compiler/Chrome output: an upstream exception can embed signed URLs.
        integrated = subprocess.run(['./gradlew', '-Pnuvio.android.distribution=full', '-Pnuvio.apk.abis=x86_64',
            '-Pnuvio.testSuite=downloadEngineV2', ':composeApp:testAndroidHostTest',
            '--tests', 'com.nuvio.app.features.downloads.CloudStreamRealSourceTest',
            '--no-daemon', '--max-workers=2', '--no-build-cache'], env=environment, capture_output=True, timeout=1000)
        browser = subprocess.run(['python3', 'qa/browser_download_sample.py'], env=environment,
                                 capture_output=True, timeout=90)
        result = dict(reports=reports, integrated_exit=integrated.returncode, browser_exit=browser.returncode,
            privacy='URL, redirect URLs, header/cookie values, bodies and media payload omitted; samples removed',
            scope='Real integrated backend and fresh-profile actual Chrome, bounded samples; not user-session or full-file playback validation')
        for name in ('integrated', 'chrome'):
            output = folder / (name + '.json')
            result[name] = json.loads(output.read_text()) if output.exists() else dict(error='No sanitized result produced')
        publish('download-source-probe-result-' + run, result)

    except Exception as error:
        publish('download-source-probe-result-' + run, dict(error_type=type(error).__name__))
        raise SystemExit(1) from None
    finally:
        import shutil
        shutil.rmtree(folder, ignore_errors=True)


if __name__ == '__main__':
    main()
