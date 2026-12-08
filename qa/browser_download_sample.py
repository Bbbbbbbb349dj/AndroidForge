#!/usr/bin/env python3
"""Actual fresh-profile Chrome navigation, metadata only; no HAR, URL or cookie values saved."""
import json
import os
from pathlib import Path
import re
import shutil
import tempfile
import time


def main():
    from playwright.sync_api import sync_playwright
    result = {'browser': 'actual-headless-Chrome', 'profile': 'fresh-no-user-session', 'exchanges': []}
    started = time.monotonic()
    with tempfile.TemporaryDirectory(prefix='nuvio-chrome-sample-') as folder:
        try:
            with sync_playwright() as p:
                executable = shutil.which('google-chrome') or shutil.which('chromium')
                if not executable:
                    raise RuntimeError('BrowserNotInstalled')
                browser = p.chromium.launch(executable_path=executable, headless=True,
                                            downloads_path=folder, args=['--disable-dev-shm-usage'])
                context = browser.new_context(accept_downloads=True)
                page = context.new_page()
                cdp = context.new_cdp_session(page)
                cdp.send('Network.enable')
                def request(event):
                    req = event['request']
                    h = {k.lower(): v for k, v in req.get('headers', {}).items()}
                    range_value = h.get('range', '')
                    result['exchanges'].append(dict(event='request', method=req['method'],
                        range=range_value if re.fullmatch(r'bytes=\d+-\d*', range_value) else 'none',
                        ua='user-agent' in h, referer='referer' in h, origin='origin' in h,
                        sessionCookie='cookie' in h, auth='authorization' in h,
                        redirect='redirectResponse' in event, redirectStatus=event.get('redirectResponse', {}).get('status'),
                        uaKind='chrome' if 'Chrome/' in h.get('user-agent', '') else 'other',
                        identityEncoding=h.get('accept-encoding', '').lower() == 'identity'))
                def response(event):
                    r = event['response']; h = {k.lower(): v for k, v in r.get('headers', {}).items()}
                    length = h.get('content-length', '')
                    result['exchanges'].append(dict(event='response', status=r['status'],
                        length=int(length) if str(length).isdigit() else None,
                        partial=r['status'] == 206, rangeAdvertised=h.get('accept-ranges', '').lower() == 'bytes',
                        validator=bool(h.get('etag') or h.get('last-modified')), newCookies='set-cookie' in h))
                cdp.on('Network.requestWillBeSent', request)
                cdp.on('Network.responseReceived', response)
                # ExtraInfo contains the actual wire headers, including cookies omitted from requestWillBeSent.
                def extra(event):
                    h = {k.lower(): v for k, v in event.get('headers', {}).items()}
                    result['exchanges'].append(dict(event='wire-credentials', sessionCookie='cookie' in h,
                        auth='authorization' in h, setCookie='set-cookie' in h,
                        status=event.get('statusCode')))
                cdp.on('Network.requestWillBeSentExtraInfo', extra)
                cdp.on('Network.responseReceivedExtraInfo', extra)
                browser_cdp = browser.new_browser_cdp_session()
                browser_cdp.send('Browser.setDownloadBehavior', {'behavior': 'allow', 'downloadPath': folder, 'eventsEnabled': True})
                progress = {}
                browser_cdp.on('Browser.downloadProgress', lambda e: progress.update(e))
                page.on('download', lambda d: result.update(downloadStarted=True))
                try:
                    page.goto(os.environ['NUVIO_TEST_SOURCE_URL'], timeout=25000, wait_until='commit')
                except Exception as error:
                    # Expected ERR_ABORTED for a navigation converted to a download. No exception text (contains URL).
                    result['navigationExceptionKind'] = type(error).__name__
                deadline = time.monotonic() + 12
                while time.monotonic() < deadline:
                    page.wait_for_timeout(100)
                    if progress.get('receivedBytes', 0) >= 4 * 1024 * 1024 or progress.get('state') in ('completed', 'canceled'):
                        break
                result.update(receivedBytes=progress.get('receivedBytes', 0), totalBytes=progress.get('totalBytes'),
                              downloadState=progress.get('state', 'not-started'))
                if progress.get('guid') and progress.get('state') == 'inProgress':
                    try:
                        browser_cdp.send('Browser.cancelDownload', {'guid': progress['guid']})
                    except Exception:
                        # Closing the isolated context is also a bounded-stop mechanism.
                        result['sampleStop'] = 'context-close'
                context.close(); browser.close()
        except Exception as error:
            result['errorKind'] = type(error).__name__
    result['elapsedMs'] = round((time.monotonic()-started)*1000)
    result['scope'] = 'Bounded fresh-profile browser download, not the user phone browser/session or completed file validation'
    Path(os.environ['NUVIO_SOURCE_RESULT_DIR'], 'chrome.json').write_text(json.dumps(result))


if __name__ == '__main__':
    main()
