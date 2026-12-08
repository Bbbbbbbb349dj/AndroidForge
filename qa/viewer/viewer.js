'use strict';
const $ = id => document.getElementById(id);
let frameLabel = null;
let objectURL = null;
let polling = false;
const friendly = action => {
  if (!action) return 'Session ready';
  const names = {inspect:'Observe emulator screen',find_tap:'Tap',tap:'Tap coordinates',swipe:'Swipe',launch:'Launch Nuvio',relaunch:'Relaunch Nuvio',wait:'Wait',key:'Press key',text:'Enter text',rotate:'Rotate display',engine_report:'Inspect download queue',engine_checkpoint:'Check data preservation',install_from_run:'Install QA update in place',offline:'Change test network availability',reboot:'Reboot emulator',storage:'Inspect QA preferences',stop:'End QA session'};
  let detail = action.text || action.key || action.orientation || '';
  if (action.op === 'wait') detail = `${action.seconds || 1}s`;
  if (action.op === 'tap') detail = `${action.x}, ${action.y}`;
  if (action.op === 'swipe') detail = `${action.x1},${action.y1} → ${action.x2},${action.y2}`;
  return (names[action.op] || action.op) + (detail ? ` · ${detail}` : '');
};
function locked(message) {
  $('login').hidden = false;
  $('dashboard').hidden = true;
  $('login-error').textContent = message || '';
}
async function login(token) {
  try {
    const res = await fetch('/api/session', {method:'POST',credentials:'same-origin',headers:{'Content-Type':'application/json'},body:JSON.stringify({token})});
    if (!res.ok) throw new Error('The view token is invalid or has expired. Ask for a new temporary link.');
    $('token').value = '';
    await refresh();
  } catch (error) { locked(error.message); }
}
async function refresh() {
  if (polling || document.hidden) return;
  polling = true;
  try {
    const response = await fetch('/api/state', {cache:'no-store',credentials:'same-origin'});
    if (response.status === 401) { locked('Open the private session link to connect. Access is temporary.'); return; }
    if (!response.ok) throw new Error('Observer temporarily unavailable');
    const state = await response.json();
    $('login').hidden = true;
    $('dashboard').hidden = false;
    $('status').textContent = state.status === 'observing' ? '● Observer connected' : state.status;
    const stale = state.frameAgeSeconds === null || state.frameAgeSeconds > 60;
    $('status').classList.toggle('warn', stale || state.status !== 'observing');
    $('expiry').textContent = `Access expires in ${Math.ceil(state.expiresInSeconds / 60)} min`;
    $('run-link').href = `https://github.com/Bbbbbbbb349dj/AndroidForge/actions/runs/${encodeURIComponent(state.run)}`;
    $('last-action').textContent = friendly(state.lastAction);
    $('action-detail').textContent = state.note;
    $('queue-count').textContent = state.pendingRounds;
    $('next-action').textContent = state.inferredNextAction ? `Next / in progress (inferred): ${friendly(state.inferredNextAction)}` : (state.pendingRounds ? 'An operator round is queued or running; exact action timing is unavailable.' : 'No next action queued.');
    $('frame-age').textContent = state.frameAgeSeconds === null ? 'Waiting for capture' : `Frame age: ${state.frameAgeSeconds}s${stale ? ' · delayed' : ''}`;
    $('captured-at').textContent = state.frameAt ? new Date(state.frameAt).toLocaleTimeString() : 'No frame yet';
    $('connection-error').textContent = state.error || state.actionError || '';
    $('hierarchy').textContent = state.hierarchy || 'No UI hierarchy is available for this observation.';
    $('logs').textContent = state.logs || 'Logs are unavailable or the capture timed out. This is not a passing test verdict.';
    $('diagnostics').textContent = JSON.stringify({observation:state.observationLabel,frame:state.imageLabel,foreground:state.foreground,captureErrors:state.captureErrors,actionError:state.actionError}, null, 2);
    const items = [...state.history].reverse();
    $('activity-count').textContent = `${items.length} observations`;
    $('timeline').replaceChildren(...items.map(item => {
      const li = document.createElement('li');
      const title = document.createElement('span'); title.className = 'timeline-title'; title.textContent = friendly(item.action);
      const time = document.createElement('span'); time.className = 'timeline-time'; time.textContent = `${item.at ? new Date(item.at).toLocaleTimeString() : ''} · ${item.error ? 'Observation error' : item.label}`;
      li.append(title,time); return li;
    }));
    if (state.imageLabel && state.imageLabel !== frameLabel) {
      const frame = await fetch(`/api/screen?frame=${encodeURIComponent(state.imageLabel)}`, {cache:'no-store',credentials:'same-origin'});
      if (frame.status === 200) {
        const blob = await frame.blob();
        const next = URL.createObjectURL(blob);
        const previous = objectURL;
        $('screen').src = next;
        $('screen').hidden = false;
        $('empty-frame').hidden = true;
        objectURL = next;
        frameLabel = state.imageLabel;
        if (previous) URL.revokeObjectURL(previous);
      }
    }
  } catch (error) { $('connection-error').textContent = `${error.message}. Retrying automatically…`; }
  finally { polling = false; }
}
$('login-form').addEventListener('submit', event => {event.preventDefault(); login($('token').value.trim());});
(async () => {
  const fragment = new URLSearchParams(location.hash.slice(1));
  const token = fragment.get('view');
  // View credentials stay out of server/proxy access logs, query strings and referrers.
  if (location.hash) history.replaceState(null, '', location.pathname);
  if (token) await login(token); else await refresh();
  setInterval(refresh, 3000);
  document.addEventListener('visibilitychange', () => {if (!document.hidden) refresh();});
})();
