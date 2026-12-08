#!/usr/bin/env python3
"""Temporary read-only browser observer for the existing authenticated QA mailbox.

No ADB, Appium, VNC, arbitrary command, file, or GitHub-token endpoint is exposed.
The backend uses its own gh authentication; the browser receives a scoped view token.
Transport is screenshot polling, NOT real-time video. Run behind the HTTPS Arena preview.
"""
import argparse
import base64
from collections import OrderedDict
from datetime import datetime, timezone
from http import cookies
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import hmac
import json
import os
from pathlib import Path
import re
import secrets
import subprocess
import threading
import time
from urllib.parse import urlsplit

ASSETS = Path(__file__).with_name('viewer')
REPO = 'Bbbbbbbb349dj/AndroidForge'
BRANCH = 'arena/3ce57ebf-androidforge'
COOKIE = 'nuvio_observer'


def scrub(value):
    """Defense in depth for text; screen access itself is sensitive and authenticated."""
    text = str(value)
    text = re.sub(r'(?i)(authorization\s*[:=]\s*(?:bearer\s+|basic\s+)?)[^\s,;]+', r'\1[redacted]', text)
    text = re.sub(r'(?i)((?:access_token|refresh_token|api_key|password|secret|token)\s*[=:]\s*)[^\s&;,]+', r'\1[redacted]', text)
    text = re.sub(r'(https?://[^\s?<>"\']+)\?[^\s<>"\']+', r'\1?[redacted]', text)
    return text


def scrub_tree(value):
    if isinstance(value, dict):
        return {k: scrub_tree(v) for k, v in value.items()}
    if isinstance(value, list):
        return [scrub_tree(v) for v in value]
    return scrub(value) if isinstance(value, str) else value


def gh_json(path):
    result = subprocess.run(['gh', 'api', path], capture_output=True, text=True, timeout=35, check=True)
    return json.loads(result.stdout)


def joined_parts(parts):
    if not parts:
        return None
    total = next(iter(parts.values())).get('total')
    if not isinstance(total, int) or not 1 <= total <= 128 or set(parts) != set(range(total)):
        return None
    if any(p.get('total') != total or not isinstance(p.get('data'), str) for p in parts.values()):
        return None
    result = ''.join(parts[i]['data'] for i in range(total))
    return result if len(result) <= 5_000_000 else None


def decode_checks(checks, run):
    groups = {}
    commands, done = {}, set()
    pattern = re.compile(r'^nuvio-qa-result-' + re.escape(run) + r'-(.+)-(observation|image)-(\d+)$')
    for check in checks:
        name = check.get('name', '')
        try:
            payload = json.loads(check.get('output', {}).get('text') or '{}')
        except (ValueError, TypeError):
            continue
        if not isinstance(payload, dict):
            continue
        match = pattern.match(name)
        if match:
            label, kind, part = match.groups()
            group = groups.setdefault(label, {'observation': {}, 'image': {}, 'at': ''})
            group[kind][int(part)] = payload
            group['at'] = max(group['at'], check.get('completed_at') or check.get('created_at') or '')
        elif name.startswith(f'nuvio-qa-command-{run}-'):
            commands[name.removeprefix(f'nuvio-qa-command-{run}-')] = dict(payload, _created_at=check.get('created_at') or '')
        elif name.startswith(f'nuvio-qa-done-{run}-'):
            done.add(name.removeprefix(f'nuvio-qa-done-{run}-'))
    decoded = []
    for label, group in groups.items():
        text = joined_parts(group['observation'])
        if text is None:
            continue
        try:
            observation = json.loads(text)
            if not isinstance(observation, dict):
                continue
        except ValueError:
            continue
        encoded = joined_parts(group['image'])
        image = None
        if encoded:
            try:
                image = base64.b64decode(encoded, validate=True)
                if not image.startswith(b'\xff\xd8'):
                    image = None
            except ValueError:
                pass
        decoded.append(dict(label=label, at=group['at'], record=observation, image=image))
    return sorted(decoded, key=lambda d: (d['at'], d['label'])), commands, done


class Observer:
    def __init__(self, run, minutes=45, auto_capture=True):
        if not re.fullmatch(r'\d+', run):
            raise ValueError('Run must be a numeric existing QA workflow run')
        if not 1 <= minutes <= 120:
            raise ValueError('Temporary access must be between 1 and 120 minutes')
        self.run = run
        self.token = secrets.token_urlsafe(32)
        self.deadline = time.monotonic() + minutes * 60
        self.lock = threading.Lock()
        self.stop = threading.Event()
        self.image = None
        self.frame_at = None
        self.image_label = None
        self.history = OrderedDict()
        self.latest = None
        self.commands = OrderedDict()
        self.done = set()
        self.status = 'connecting'
        self.error = None
        self.viewer_seen = 0
        self.last_capture = 0
        self.auto_capture = auto_capture
        self.sha = None
        self.last_run_poll = 0
        self.run_active = True

    def expired(self):
        return time.monotonic() >= self.deadline

    def valid_token(self, token):
        return not self.expired() and isinstance(token, str) and token.isascii() and hmac.compare_digest(self.token, token)

    def ingest(self, checks):
        decoded, commands, done = decode_checks(checks, self.run)
        with self.lock:
            self.commands.update(commands)
            self.done.update(done)
            for item in decoded:
                label = item['label']
                # A complete image can arrive a poll after the observation's last chunk.
                if item['image'] and (self.frame_at is None or item['at'] >= self.frame_at):
                    self.image = item['image']
                    self.frame_at = item['at']
                    self.image_label = label
                if label not in self.history:
                    self.history[label] = dict(label=label, at=item['at'], record=item['record'])
            ordered = sorted(self.history.items(), key=lambda pair: (pair[1]['at'], pair[0]))
            self.history = OrderedDict(ordered[-80:])
            self.latest = next(reversed(self.history.values()), None) if self.history else None
            while len(self.commands) > 100:
                self.commands.popitem(last=False)
            self.done.intersection_update(self.commands)

    def pending(self):
        with self.lock:
            return [ident for ident in self.commands if ident not in self.done]

    def state(self):
        with self.lock:
            self.viewer_seen = time.monotonic()
            record = self.latest['record'] if self.latest else {}
            history = [dict(label=x['label'], at=x['at'], action=x['record'].get('action') or {'op': 'session ready'},
                            error=x['record'].get('error')) for x in list(self.history.values())[-25:]]
            pending = [ident for ident in self.commands if ident not in self.done]
            next_action = None
            if pending:
                ident = min(pending, key=lambda x: self.commands[x].get('_created_at', ''))
                completed_steps = [x['record'].get('step', -1) for x in self.history.values() if x['record'].get('command') == ident]
                index = max(completed_steps, default=-1) + 1
                actions = self.commands[ident].get('actions', [])
                if index < len(actions):
                    next_action = actions[index]
            age = None
            if self.frame_at:
                try:
                    age = max(0, int((datetime.now(timezone.utc) - datetime.fromisoformat(self.frame_at.replace('Z', '+00:00'))).total_seconds()))
                except ValueError:
                    pass
            data = dict(run=self.run, mode='refreshed screenshots — not live video', status=self.status,
                expiresInSeconds=max(0, int(self.deadline-time.monotonic())), imageLabel=self.image_label,
                frameAt=self.frame_at, frameAgeSeconds=age, observationLabel=self.latest['label'] if self.latest else None,
                lastAction=record.get('action'), inferredNextAction=next_action, history=history, pendingRounds=len(pending),
                hierarchy=record.get('hierarchy', '')[:30000], logs=record.get('logs', '')[-16000:],
                foreground=record.get('foreground', ''), captureErrors=record.get('capture_errors', []),
                error=self.error, actionError=record.get('error'), readOnly=True,
                note='Actions appear after the QA console publishes their observation. Pending rounds are queued or in progress; exact current tap timing is not streamed.')
            # Escape/redact all text before it reaches the browser. Browser uses textContent.
            return scrub_tree(data)

    def capture_if_idle(self):
        # Viewing cannot submit taps/keys/commands. Only a fixed, read-only inspect operation
        # is sent by this backend, and only when an authenticated viewer is watching.
        if not self.auto_capture or not self.run_active or self.pending():
            return
        now = time.monotonic()
        if now-self.viewer_seen > 40 or now-self.last_capture < 30:
            return
        self.last_capture = now
        result = subprocess.run(['python3', str(Path(__file__).with_name('emulator_console.py')), 'send',
            '--run', self.run, '--actions', '[{"op":"inspect"}]'], capture_output=True, text=True, timeout=50)
        if result.returncode:
            raise RuntimeError('Automatic snapshot request failed; existing operator controls are unaffected')
        payload = json.loads(result.stdout.strip().splitlines()[-1])
        with self.lock:
            self.commands[payload['command']] = {'actions': [{'op': 'inspect'}]}

    def poll(self):
        while not self.stop.is_set() and not self.expired():
            try:
                now = time.monotonic()
                if self.sha is None or now-self.last_run_poll > 30:
                    run = gh_json(f'repos/{REPO}/actions/runs/{self.run}')
                    if run['head_branch'] != BRANCH:
                        raise ValueError('Observer is restricted to this working branch')
                    self.sha = run['head_sha']
                    self.run_active = run['status'] != 'completed'
                    self.last_run_poll = now
                checks = gh_json(f'repos/{REPO}/commits/{self.sha}/check-runs?per_page=100')['check_runs']
                self.ingest(checks)
                self.status = 'observing' if self.run_active else 'session ended — last captured frame'
                self.error = None
                self.capture_if_idle()
            except Exception as exc:
                self.error = scrub(str(exc))[:300]
                self.status = 'reconnecting'
            self.stop.wait(6)
        self.status = 'access expired'
        self.token = secrets.token_urlsafe(32)  # revoke every issued cookie/link
        with self.lock:
            self.image = None
            self.history.clear()
            self.latest = None


class ViewerHandler(BaseHTTPRequestHandler):
    server_version = 'QAObserver/1'

    def setup(self):
        super().setup()
        self.connection.settimeout(15)

    def log_message(self, *_):
        pass  # Never log tokens, request bodies, cookie headers, or URL fragments.

    def send(self, code, body=b'', kind='application/json; charset=utf-8', extra=None):
        self.send_response(code)
        self.send_header('Content-Type', kind)
        self.send_header('Cache-Control', 'no-store, max-age=0')
        self.send_header('Referrer-Policy', 'no-referrer')
        self.send_header('X-Content-Type-Options', 'nosniff')
        self.send_header('Content-Security-Policy', "default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self' blob:; connect-src 'self'; base-uri 'none'; form-action 'self'; object-src 'none'")
        self.send_header('Permissions-Policy', 'camera=(), microphone=(), geolocation=()')
        for key, value in (extra or {}).items():
            self.send_header(key, value)
        self.send_header('Content-Length', str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def host_ok(self):
        return self.headers.get('Host', '').split(':')[0] in self.server.allowed_hosts

    def authenticated(self):
        jar = cookies.SimpleCookie()
        try:
            jar.load(self.headers.get('Cookie', ''))
        except cookies.CookieError:
            return False
        value = jar[COOKIE].value if COOKIE in jar else ''
        return self.server.observer.valid_token(value)

    def do_POST(self):
        if not self.host_ok():
            return self.send(403)
        origin = self.headers.get('Origin')
        if origin and (urlsplit(origin).netloc != self.headers.get('Host') or urlsplit(origin).scheme != 'https'):
            return self.send(403)
        if self.path != '/api/session':
            return self.send(405)
        # Fixed small input; no browser-supplied workflow IDs, action types, or commands.
        try:
            size = int(self.headers.get('Content-Length', '0'))
            if not 0 < size <= 512:
                return self.send(400)
            token = json.loads(self.rfile.read(size)).get('token')
        except (ValueError, AttributeError):
            return self.send(400)
        if not self.server.observer.valid_token(token):
            return self.send(401, b'{"error":"Invalid or expired view link"}')
        remaining = max(0, int(self.server.observer.deadline-time.monotonic()))
        cookie = f'{COOKIE}={token}; Path=/; Max-Age={remaining}; HttpOnly; Secure; SameSite=Strict'
        return self.send(200, b'{"ok":true}', extra={'Set-Cookie': cookie})

    def do_GET(self):
        if not self.host_ok():
            return self.send(403)
        path = urlsplit(self.path).path
        public = {'/': ('index.html', 'text/html; charset=utf-8'), '/viewer.js': ('viewer.js', 'application/javascript; charset=utf-8'),
                  '/viewer.css': ('viewer.css', 'text/css; charset=utf-8')}
        if path in public:
            name, mime = public[path]
            return self.send(200, (ASSETS/name).read_bytes(), mime)
        if not self.authenticated():
            return self.send(401, b'{"error":"View access required or expired"}')
        if path == '/api/state':
            return self.send(200, json.dumps(self.server.observer.state(), ensure_ascii=False).encode())
        if path == '/api/screen':
            with self.server.observer.lock:
                image = self.server.observer.image
            return self.send(200 if image else 204, image or b'', 'image/jpeg')
        return self.send(404)


class ViewerServer(ThreadingHTTPServer):
    daemon_threads = True


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--run', required=True)
    parser.add_argument('--port', type=int, default=8765)
    parser.add_argument('--minutes', type=int, default=45)
    parser.add_argument('--no-auto-capture', action='store_true')
    args = parser.parse_args()
    observer = Observer(args.run, args.minutes, not args.no_auto_capture)
    sandbox = os.environ.get('E2B_SANDBOX_ID')
    host = f'{args.port}-{sandbox}.e2b.app' if sandbox else 'localhost'
    server = ViewerServer(('0.0.0.0', args.port), ViewerHandler)
    server.observer = observer
    server.allowed_hosts = {host, 'localhost', '127.0.0.1'}
    threading.Thread(target=observer.poll, daemon=True).start()
    # Generated temporary *viewer* credential only. Never print backend GitHub credentials.
    print(f'Observer target (open through authenticated Arena LIVE PREVIEW): https://{host}/#view={observer.token}', flush=True)
    print('A raw e2b.app link may be rejected by the sandbox traffic gateway. The observer token is NOT an infrastructure traffic token.', flush=True)
    print(f'Access expires in {args.minutes} minutes. Screenshot dashboard, not real-time video. Emulator run {args.run}.', flush=True)
    try:
        server.serve_forever()
    finally:
        observer.stop.set()
        server.server_close()


if __name__ == '__main__':
    main()
