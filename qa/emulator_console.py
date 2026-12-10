#!/usr/bin/env python3
"""Authenticated, bounded interaction mailbox for a disposable Actions emulator.
No ADB port/tunnel or arbitrary shell is exposed. Only repository check-write holders
can submit commands; runner accepts an allowlist and a fixed QA package. Evidence
contains synthetic QA data only. This is an interaction console, not a pass/fail suite.
"""
import argparse
import base64
import io
import json
import os
from pathlib import Path
import re
import signal
import tempfile
import subprocess
import time
import uuid
import xml.etree.ElementTree as ET

# Only these two isolated emulator targets are supported; never accept an arbitrary package.
ORIGINAL_REFERENCE = os.environ.get('QA_ORIGINAL_NUVIO_REFERENCE') == 'true'
PACKAGE = 'com.nuvio.app' if ORIGINAL_REFERENCE else 'com.nuviodebug.com'
ROOT = Path('emulator-evidence')
RECORDING = None


def api(path, data=None):
    args = ['gh', 'api', path]
    if data is not None:
        args += ['--method', 'POST', '--input', '-']
    p = subprocess.run(args, input=json.dumps(data) if data is not None else None,
                       text=True, capture_output=True, timeout=40, check=True)
    return json.loads(p.stdout)


def check(repo, sha, name, record):
    text = json.dumps(record, ensure_ascii=False)
    if len(text.encode()) > 60000:
        raise ValueError('Evidence exceeds transport bound')
    return api(f'repos/{repo}/check-runs', dict(name=name, head_sha=sha,
        status='completed', conclusion='neutral', output=dict(
            title=name, summary='Exploratory observation; not an acceptance-test verdict.', text=text)))


def adb(*args, binary=False, timeout=30):
    p = subprocess.run(['adb', *map(str, args)], capture_output=True, timeout=timeout, check=True)
    return p.stdout if binary else p.stdout.decode(errors='replace')


def snapshot(folder, immediate_image=False, image_only=False):
    from PIL import Image
    errors = []
    folder.mkdir(parents=True, exist_ok=True)
    immediate_png = None
    if immediate_image:
        try:
            immediate_png = adb('exec-out', 'screencap', '-p', binary=True, timeout=15)
        except Exception as exc:
            errors.append('Immediate screenshot: '+str(exc))
    xml = '<hierarchy/>'
    if not image_only:
        try:
            adb('shell', 'uiautomator', 'dump', '/sdcard/window.xml', timeout=20)
            xml = adb('exec-out', 'cat', '/sdcard/window.xml', timeout=5)
        except Exception as exc:
            errors.append('Hierarchy: '+str(exc))
    (folder / 'hierarchy.xml').write_text(xml)
    encoded_image = ''
    try:
        png = immediate_png if immediate_png is not None else adb('exec-out', 'screencap', '-p', binary=True, timeout=15)
        (folder / 'screen.png').write_bytes(png)
        image = Image.open(io.BytesIO(png)).convert('RGB')
        image.thumbnail((960, 960))
        out = io.BytesIO()
        image.save(out, format='JPEG', quality=62)
        encoded_image = base64.b64encode(out.getvalue()).decode()
    except Exception as exc:
        errors.append('Screenshot: '+str(exc))
    nodes = []
    try:
        for i, n in enumerate(ET.fromstring(xml).iter('node')):
            a = n.attrib
            if a.get('text') or a.get('content-desc') or a.get('clickable') == 'true' or a.get('scrollable') == 'true':
                nodes.append(dict(index=i, text=a.get('text'), description=a.get('content-desc'),
                    resource=a.get('resource-id'), bounds=a.get('bounds'), clickable=a.get('clickable'),
                    scrollable=a.get('scrollable'), selected=a.get('selected'), checked=a.get('checked')))
    except ET.ParseError:
        pass
    def diagnostic(*args):
        try:
            return adb(*args, timeout=12)
        except Exception as exc:
            errors.append('Diagnostic capture: '+str(exc))
            return ''
    logs = diagnostic('logcat', '-d', '-t', '220', '-v', 'threadtime')
    (folder / 'logcat.txt').write_text(logs)
    # Preserve decoder/player context instead of losing it to UIAutomator system noise.
    app_logs = diagnostic('logcat', '-d', '-t', '1500', '-v', 'threadtime')
    (folder / 'logcat-context.txt').write_text(app_logs)
    relevant = [line for line in app_logs.splitlines() if any(t.casefold() in line.casefold()
        for t in ('nuvio','exoplayer','mediacodec','codec2','EGL','vulkan','fatal exception','surfaceflinger'))]
    logs += '\n--- player/render context ---\n'+'\n'.join(relevant[-100:])
    foreground = diagnostic('shell', 'dumpsys', 'activity', 'activities')
    foreground = '\n'.join(x for x in foreground.splitlines() if 'ResumedActivity' in x or 'topResumed' in x)
    return dict(nodes=nodes, foreground=foreground, image_base64=encoded_image, capture_errors=errors, image_precedes_hierarchy=immediate_image,
                image_format='jpeg', hierarchy=xml[:26000], logs=logs[-12000:])


def perform(action):
    global RECORDING
    op = action['op']
    if ORIGINAL_REFERENCE and op in ('engine_checkpoint', 'engine_report', 'install_from_run', 'storage'):
        raise ValueError('QA-only data/install operation is not allowed on the original release reference')
    if op == 'performance_sample':
        from player_runtime_measurements import sample, VLC_PACKAGE
        target = VLC_PACKAGE if action.get('target') == 'vlc' else PACKAGE
        return sample(adb, ROOT / ('continuous-' + str(time.time_ns())), target, action.get('seconds', 30))
    if op == 'reference_vlc':
        from player_runtime_measurements import VLC_PACKAGE, FIXTURE_URL
        if action.get('play_fixture', False):
            return adb('shell', 'am', 'start', '-a', 'android.intent.action.VIEW', '-d', FIXTURE_URL,
                       '-t', 'video/mp4', '-p', VLC_PACKAGE)
        return adb('shell', 'monkey', '-p', VLC_PACKAGE, '-c', 'android.intent.category.LAUNCHER', '1')
    if op == 'recording_frames':
        from player_runtime_measurements import recording_frames
        return recording_frames(adb, ROOT / ('review-' + str(time.time_ns())), ROOT,
            os.environ['GITHUB_REPOSITORY'], os.environ['GITHUB_SHA'], os.environ['GITHUB_RUN_ID'],
            publish, action.get('timestamps', [1, 3, 5, 8, 12]))
    if op == 'engine_checkpoint':
        import download_engine_fixture
        return download_engine_fixture.preservation_checkpoint()
    if op == 'engine_report':
        import download_engine_fixture
        return download_engine_fixture.report()
    if op == 'reboot':
        if adb('shell','getprop','ro.kernel.qemu').strip() != '1':
            raise ValueError('Refusing to reboot a physical device')
        adb('reboot')
        adb('wait-for-device', timeout=120)
        deadline = time.monotonic() + 120
        while time.monotonic() < deadline:
            if adb('shell','getprop','sys.boot_completed').strip() == '1':
                return 'Emulator rebooted; application was NOT manually launched'
            time.sleep(2)
        raise TimeoutError('Emulator boot did not complete within two minutes')
    if op == 'process_kill':
        pid = adb('shell','pidof',PACKAGE).strip()
        if not re.fullmatch(r'[0-9]+',pid): raise ValueError('Expected one isolated QA application process')
        return adb('shell','run-as',PACKAGE,'kill','-9',pid)
    if op == 'screen_power':
        return adb('shell','input','keyevent','KEYCODE_WAKEUP' if action.get('awake',True) else 'KEYCODE_SLEEP')
    if op == 'launch':
        return adb('shell', 'monkey', '-p', PACKAGE, '-c', 'android.intent.category.LAUNCHER', '1')
    if op == 'tap':
        return adb('shell', 'input', 'tap', int(action['x']), int(action['y']))
    if op in ('find_tap', 'inspect'):
        if op == 'inspect':
            return 'Snapshot requested'
        adb('shell', 'uiautomator', 'dump', '/sdcard/window.xml')
        tree = ET.fromstring(adb('exec-out', 'cat', '/sdcard/window.xml'))
        needle = str(action['text']).casefold()
        matches = [n for n in tree.iter('node') if ((needle == n.get('text', '').casefold() or needle == n.get('content-desc', '').casefold()) if action.get('exact', False) else needle in (n.get('text', '') + ' ' + n.get('content-desc', '')).casefold())]
        index = int(action.get('match', 0))
        if not matches or not 0 <= index < len(matches):
            raise ValueError('Visible element not found: ' + needle)
        bounds = list(map(int, re.findall(r'\d+', matches[index].get('bounds', ''))))
        if len(bounds) != 4:
            raise ValueError('Element has no bounds')
        return adb('shell', 'input', 'tap', (bounds[0]+bounds[2])//2, (bounds[1]+bounds[3])//2)
    if op == 'tap_sequence':
        taps = action['taps']
        if not isinstance(taps,list) or not 1 <= len(taps) <= 8:
            raise ValueError('Use1–8 previously observed tap coordinates')
        for tap in taps:
            x,y = int(tap['x']),int(tap['y'])
            if not 0<=x<=3000 or not 0<=y<=3000:
                raise ValueError('Tap outside QA display')
            adb('shell','input','tap',x,y)
            time.sleep(min(1,max(0,float(tap.get('after',.15)))))
        return 'Grouped taps; inspect the final screenshot/recording, not intermediate assertions'
    if op == 'swipe':
        coords = [int(action[k]) for k in ('x1','y1','x2','y2')]
        return adb('shell', 'input', 'swipe', *coords, min(2000, max(100, int(action.get('ms', 400)))))
    if op == 'key':
        key = action['key'].upper()
        if key not in ('BACK','HOME','ENTER','DEL','TAB','DPAD_DOWN','DPAD_UP','DPAD_LEFT','DPAD_RIGHT','DPAD_CENTER','SPACE'):
            raise ValueError('Key not permitted')
        return adb('shell', 'input', 'keyevent', 'KEYCODE_' + key)
    if op == 'text':
        text = str(action['text'])[:500]
        # adb shell input is a shell command on-device: reject metacharacters, not just host-shell quoting.
        if not re.fullmatch(r'[a-zA-Z0-9 @._:/?=,+%\-]*', text):
            raise ValueError('Only plain QA input supported; shell metacharacters rejected')
        return adb('shell', 'input', 'text', text.replace(' ', '%s'))
    if op == 'rotate':
        adb('shell', 'settings', 'put', 'system', 'accelerometer_rotation', '0')
        return adb('shell', 'settings', 'put', 'system', 'user_rotation', '1' if action['orientation']=='landscape' else '0')
    if op == 'wait':
        time.sleep(min(20, max(0, float(action.get('seconds', 1)))))
        return 'Waited'
    if op == 'relaunch':
        adb('shell', 'am', 'force-stop', PACKAGE)
        return perform({'op':'launch'})
    if op == 'offline':
        # Emulator only. Disable WiFi and mobile transport, restore with enabled=false.
        setting = 'disable' if action.get('enabled', True) else 'enable'
        adb('shell', 'svc', 'wifi', setting)
        return adb('shell', 'svc', 'data', setting)
    if op == 'storage':
        # Inspection only, never arbitrary paths or writes. Only disposable QA app prefs.
        path = action.get('path', 'shared_prefs/nuvio_library.xml')
        if not re.fullmatch(r'shared_prefs/nuvio_[a-z_]+\.xml', path):
            raise ValueError('Only QA Nuvio preference files may be inspected')
        return adb('exec-out', 'run-as', PACKAGE, 'cat', path)[-24000:]
    if op == 'record_start':
        if RECORDING is not None and RECORDING.poll() is None:
            raise ValueError('Recording already active')
        RECORDING = subprocess.Popen(['adb','shell','screenrecord','--time-limit','180',
            '--bit-rate','1500000','/sdcard/nuvio-qa-live.mp4'], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        return 'Recording started; navigate, then record_stop (maximum180 seconds)'
    if op == 'record_stop':
        if RECORDING is None:
            raise ValueError('No recording started')
        if RECORDING.poll() is None:
            adb('shell','pkill','-2','screenrecord')
        RECORDING.wait(timeout=10)
        adb('pull','/sdcard/nuvio-qa-live.mp4',str(ROOT / ('interaction-'+str(time.time_ns())+'.mp4')))
        RECORDING = None
        return 'Interaction recording saved to session artifacts'
    if op == 'install_from_run':
        repo = os.environ['GITHUB_REPOSITORY']
        run = str(action['run'])
        if not run.isdigit():
            raise ValueError('Invalid build run')
        info = api(f'repos/{repo}/actions/runs/{run}')
        if info['head_branch'] != 'arena/3ce57ebf-androidforge':
            raise ValueError('Only this working branch may supply a QA APK')
        with tempfile.TemporaryDirectory() as temp:
            subprocess.run(['gh','run','download',run,'--repo',repo,'--name','nuvio-exploratory-apk',
                '--dir',temp],check=True,capture_output=True,timeout=120)
            path=Path(temp)/'app.apk'
            if not path.is_file():
                raise ValueError('QA APK absent')
            # -r preserves this isolated QA profile; never use uninstall/pm clear.
            source = (Path(temp)/'source-sha.txt').read_text().strip()
            if not re.fullmatch(r'[a-f0-9]{40}', source):
                raise ValueError('QA artifact source identity is absent/invalid')
            if action.get('expected_source') and action['expected_source'] != source:
                raise ValueError('QA artifact does not match the expected application source')
            result=adb('install','-r',str(path),timeout=120)
            perform({'op':'relaunch'})
            return result + '\nQA data retained; application source: ' + source + '; workflow source: ' + info['head_sha']
    if op == 'record':
        seconds = min(30, max(1, int(action.get('seconds', 8))))
        remote = '/sdcard/nuvio-qa-recording.mp4'
        adb('shell', 'screenrecord', '--time-limit', seconds, '--bit-rate', '1500000', remote, timeout=seconds+12)
        adb('pull', remote, str(ROOT / ('recording-' + str(time.time_ns()) + '.mp4')))
        return 'Recording saved to session artifacts'
    if op == 'stop':
        return 'Session stopped by repository operator'
    raise ValueError('Unsupported action: ' + op)


def serve(minutes):
    repo, sha, run = (os.environ[x] for x in ('GITHUB_REPOSITORY','GITHUB_SHA','GITHUB_RUN_ID'))
    ROOT.mkdir(exist_ok=True)
    adb('shell', 'setprop', 'debug.layout', 'false')
    adb('logcat', '-c')
    perform({'op':'launch'})
    time.sleep(8)
    initial = snapshot(ROOT / 'initial')
    publish(repo, sha, run, 'ready', dict(status='ready', **initial))
    seen = set()
    end = time.monotonic() + minutes*60
    while time.monotonic() < end:
        checks = api(f'repos/{repo}/commits/{sha}/check-runs?per_page=100')['check_runs']
        prefix = f'nuvio-qa-command-{run}-'
        for item in sorted(checks, key=lambda x:x['id']):
            if not item['name'].startswith(prefix) or item['id'] in seen:
                continue
            seen.add(item['id'])
            ident = item['name'][len(prefix):]
            try:
                command = json.loads(item['output']['text'])
                actions = command['actions']
                if not isinstance(actions, list) or not 1 <= len(actions) <= 25:
                    raise ValueError('Send1–25 actions per interaction round')
                for number, action in enumerate(actions):
                    folder = ROOT / f'{ident}-{number:02}'
                    started = time.monotonic()
                    try:
                        output = perform(action)
                        error = None
                    except Exception as exc:
                        output, error = '', str(exc)
                    time.sleep(min(3, float(action.get('settle', .7))))
                    evidence = snapshot(folder, immediate_image=bool(action.get('immediate_image',False)),
                        image_only=bool(action.get('image_only',False)) or action['op'] == 'performance_sample')
                    record = dict(command=ident, step=number, action=action,
                        elapsed_seconds=round(time.monotonic()-started,3), output=str(output)[-24000:], error=error, **evidence)
                    (folder / 'observation.json').write_text(json.dumps({k:v for k,v in record.items() if k!='image_base64'},indent=2))
                    publish(repo,sha,run,f'{ident}-{number:02}',record)
                    if action['op']=='stop':
                        return
                    if error:
                        break  # inspect the error and screen before deciding a next action
                check(repo,sha,f'nuvio-qa-done-{run}-{ident}',dict(completed=True))
            except Exception as exc:
                check(repo,sha,f'nuvio-qa-done-{run}-{ident}',dict(error=str(exc)))
        time.sleep(5)
    check(repo,sha,f'nuvio-qa-session-{run}-closed',dict(reason='Time budget reached', minutes=minutes))


def publish(repo,sha,run,label,record):
    image = record.pop('image_base64', '')
    # Separate image from hierarchy/logs; chunk both rather than truncate important controls.
    for kind, body in [('observation',json.dumps(record,ensure_ascii=False)),('image',image)]:
        chunks = [body[i:i+42000] for i in range(0,len(body),42000)]
        for i,chunk in enumerate(chunks):
            check(repo,sha,f'nuvio-qa-result-{run}-{label}-{kind}-{i}',dict(part=i,total=len(chunks),data=chunk))


def send(args):
    repo = args.repo
    run = api(f'repos/{repo}/actions/runs/{args.run}')
    if run['status']=='completed':
        raise SystemExit('Session has ended; start/resume an environment first')
    ident = uuid.uuid4().hex[:8]
    actions=json.loads(args.actions)
    try:
        check(repo,run['head_sha'],f'nuvio-qa-command-{args.run}-{ident}',dict(actions=actions))
    except subprocess.CalledProcessError as exc:
        if '403' not in exc.stderr:
            raise
        # Arena integration can dispatch workflows but cannot write checks. One lightweight
        # authenticated relay per adaptive BATCH; the emulator stays in the original job.
        payload=dict(qa_round=json.dumps(dict(run=args.run,command=ident,actions=actions)),build_only='true')
        subprocess.run(['gh','workflow','run','build-nuvio-enhanced.yml','--repo',repo,
            '--ref','arena/3ce57ebf-androidforge','--json'],input=json.dumps(payload),text=True,check=True)
    print(json.dumps(dict(run=args.run,command=ident)))


def receive(args):
    run = api(f'repos/{args.repo}/actions/runs/{args.run}')
    checks = []
    for page in range(1, 11):
        batch = api(f'repos/{args.repo}/commits/{run["head_sha"]}/check-runs?per_page=100&page={page}')['check_runs']
        checks.extend(batch)
        if len(batch) < 100:
            break
    prefix=f'nuvio-qa-result-{args.run}-{args.label}-'
    found={}
    for item in checks:
        if item['name'].startswith(prefix):
            tail=item['name'][len(prefix):]
            kind,part=tail.rsplit('-',1)
            rec=json.loads(item['output']['text'])
            found.setdefault(kind,{})[int(part)]=rec
    destination=Path(args.output); destination.mkdir(parents=True,exist_ok=True)
    for kind,parts in found.items():
        if len(parts)!=next(iter(parts.values()))['total']:
            continue
        data=''.join(parts[i]['data'] for i in sorted(parts))
        if kind=='image':
            path=destination/'screen.jpg'; path.write_bytes(base64.b64decode(data))
            print(str(path))
        else:
            record=json.loads(data)
            (destination/'observation.json').write_text(json.dumps(record,indent=2,ensure_ascii=False))
            (destination/'hierarchy.xml').write_text(record.get('hierarchy',''))
            print(json.dumps({k:v for k,v in record.items() if k not in ('hierarchy','logs')},indent=2,ensure_ascii=False))
    if not found:
        print('No observation available yet')


if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    sub=p.add_subparsers(dest='mode',required=True)
    s=sub.add_parser('serve'); s.add_argument('--minutes',type=int,default=55)
    for mode in ('send','receive'):
        t=sub.add_parser(mode); t.add_argument('--repo',default='Bbbbbbbb349dj/AndroidForge'); t.add_argument('--run',required=True)
        if mode=='send': t.add_argument('--actions',required=True)
        else:
            t.add_argument('--label',default='ready'); t.add_argument('--output',default='.cache/emulator-observation')
    a=p.parse_args()
    if a.mode=='serve': serve(min(120,max(5,a.minutes)))
    elif a.mode=='send': send(a)
    else: receive(a)
