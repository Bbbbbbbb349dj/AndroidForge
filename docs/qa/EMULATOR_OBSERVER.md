# Temporary browser observer for the reusable API 36 QA session

## What is implemented

`qa/emulator_viewer.py` extends, rather than replaces, `qa/emulator_console.py` and its repository-authenticated command/result mailbox. It observes an **existing workflow run** on the session branch. It does not provision, reset, reinstall, or launch another emulator.

The responsive browser dashboard displays:

- The latest emulator screenshot, with capture time and frame age.
- Last observed action and a bounded recent-action timeline.
- Queued/running command-round count. Where possible, the next action is **inferred** from the existing round and completed steps; it is not an exact real-time execution notification.
- UI hierarchy, foreground activity, available logs, and explicit capture/connection errors.
- Access-expiry countdown and a link to the underlying workflow run.

The backend polls existing check-run observations every six seconds. While an authenticated browser is watching, it requests a fixed `inspect` observation at most once every thirty seconds when no operator round is pending. These captures use the existing console/mailbox. Operator controls remain separate; the dashboard cannot forward input.

## Why this is not noVNC or scrcpy video

The emulator runs inside a remote GitHub Actions job, not in the Arena workspace that hosts the browser preview. The environment has no supported inbound video route or approved low-latency tunnel to that runner. The workspace's network access is restricted to the specified GitHub/package hosts. Opening a local noVNC page would not connect it to the running remote emulator; scrcpy would still require a protected video relay from the remote ADB host.

No VNC, ADB, Appium, debugging, or shell port has been made public. No third-party tunnel or streaming service is installed. This implementation uses the requested fallback: **automatically refreshed screenshots, not real-time video**. It does not capture every intermediate animation, tap, or swipe frame. Under Actions/API or device load, captures can be delayed by tens of seconds or longer; the UI must not label old frames as live. The capture time refers to publication of the observation, not an exact sensor timestamp.

## Running

From the authenticated repository workspace:

```bash
python3 qa/emulator_viewer.py --run EXISTING_RUN_NUMBER --port 8765 --minutes 45
```

The process binds to `0.0.0.0`. Arena's HTTPS preview provides the browser-accessible URL. Startup prints a newly generated private view link. Open that link directly in a phone browser/top-level tab, not a third-party iframe. `--no-auto-capture` restricts the service to observing results of existing operator interactions.

The emulator console and viewer have independent lifetimes. Ending/expiring view access does not stop the emulator or change downloads. Stopping the viewer process immediately revokes dashboard access. A completed emulator session is labelled as ended; its last captured frame is not presented as a running stream.

## Security boundaries

- Random 256-bit view credential, scoped to this observer/run; maximum lifetime two hours, default 45 minutes. No GitHub credentials are sent to the browser.
- Link credential is in the URL **fragment**, not the query string. Browser code removes the fragment from the address bar before other requests and exchanges it for a `Secure; HttpOnly; SameSite=Strict` cookie.
- Expiry is enforced server-side on every protected route, including images. At expiry the in-memory image/history is cleared and the credential is revoked.
- Screenshot/state routes require authentication. Static HTML/JS/CSS contain no credential or screenshot. No filesystem browser, proxy, arbitrary URL, command, or control endpoint exists.
- POST accepts only the small view-authentication payload on `/api/session`; browser-supplied emulator actions/run IDs are not supported. The backend's automatic capture action is fixed to `inspect`.
- Explicit host allowlist, same-origin HTTPS login checks, no CORS allowance, no-referrer policy, no-store responses, restrictive CSP, no external scripts/fonts/analytics, and bounded socket/body/transport sizes.
- Hierarchy, action parameters, and logs render using `textContent`, never raw HTML. Text is redacted defensively for common credentials/query parameters. This is not a guarantee that arbitrary personal logs/screenshots can be sanitized.
- The operator must use only the existing isolated synthetic QA profile. The underlying check-run evidence retains its repository's existing visibility/retention rules; dashboard authentication **does not change GitHub repository/check-run visibility**. Do not use this to publish personal accounts, credentials, or private media.
- No raw ADB or Appium endpoint is exposed, and no additional emulator is started.

## Checks

```bash
PYTHONPATH=qa python3 -m unittest qa/test_emulator_viewer.py qa/test_download_engine_fixture.py
node --check qa/viewer/viewer.js
```

The observer tests cover chunk reassembly, partial/malformed data, run isolation, expired/Unicode credentials, text redaction, inspection-only capture, operator-round priority, protected routes, read-only routing, cookie/security headers, origin/host rejection, and static-route allowlisting. These are observer protocol/security checks, **not downloader runtime acceptance** or proof of real-time streaming. Local HTTP integration additionally verified authenticated retrieval of actual check-run state and a JPEG from the existing emulator. Actual Android phone rendering/proxy-cookie behavior is not automated by these tests.
