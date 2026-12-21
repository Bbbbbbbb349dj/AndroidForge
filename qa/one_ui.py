"""Guest-only UI smoke check on a fresh ephemeral Android emulator."""
from pathlib import Path
import subprocess, time, re, xml.etree.ElementTree as ET

out=Path("captures")
def adb(*args):
    return subprocess.check_output(["adb", *map(str,args)],timeout=120)
def shell(*args):
    return adb('shell',*args).decode(errors='replace')
def shot(label):
    path=out/(label+'.png')
    path.write_bytes(adb('exec-out','screencap','-p'))
    try:
        shell('uiautomator','dump','/sdcard/one.xml')
        root=ET.fromstring(adb('exec-out','cat','/sdcard/one.xml'))
        labels=[(n.get('text') or n.get('content-desc'),n.get('bounds')) for n in root.iter('node') if n.get('package')=='com.nuvio.one' and (n.get('text') or n.get('content-desc'))]
        print(label,labels[:45],flush=True)
    except Exception: pass
    return path
def tap(*labels):
    for attempt in range(2):
        try:
            shell('uiautomator','dump','/sdcard/one.xml')
            root=ET.fromstring(adb('exec-out','cat','/sdcard/one.xml'))
        except Exception:
            time.sleep(2)
            continue
        for label in labels:
            for n in root.iter('node'):
                if n.get('package')!='com.nuvio.one':continue
                values=[n.get(k,'').strip().lower() for k in ('text','content-desc')]
                if label.lower() not in values:continue
                x,y,r,b=map(int,re.findall(r'\d+',n.get('bounds')))
                shell('input','tap',(x+r)//2,(y+b)//2)
                print('Opened',label,flush=True)
                time.sleep(4)
                return True
        time.sleep(1)
    return False
print(shell('getprop','ro.product.cpu.abilist'))
print(adb('install','-r','Nuvio One.apk'))
shell('wm','size','1080x2400')
shell('wm','density','400')
print(shell('am','start','-W','-n','com.nuvio.one/com.nuvio.app.MainActivity'))
time.sleep(12)
shot('01-launch')
if tap('Continue Without Account','Continue as guest'):
    shot('02-guest')
    if tap('Add Profile'):
        shot('03-create')
        if tap('Profile name'):
            shell('input','text','Cinema')
            time.sleep(1)
            shell('input','keyevent','KEYCODE_BACK')
            time.sleep(2)
            tap('Create Profile','Save')
            shot('04-created')
    tap('Cinema','Default','Guest','Profile 1','User 1')
time.sleep(7)
shot('05-initial')
for label in ('Not now','Skip','No thanks','Continue'):
    if tap(label):
        shot('06-'+label)
        break
time.sleep(4)
shot('07-home')
import exploratory_fixture as sample
import threading, functools, shutil
sample.BASE='http://127.0.0.1:8090'
adb('reverse','tcp:8090','tcp:8090')
(sample.DATA/'art').mkdir(exist_ok=True,parents=True)
(sample.DATA/'media').mkdir(exist_ok=True,parents=True)
shutil.copy('one.mp4',sample.DATA/'media/qa-pattern-180.mp4')
for i in range(6):
    for prefix,scale in [('', '240:360'),('wide-', '640:360')]:
        subprocess.run(['ffmpeg','-loglevel','error','-ss',str(i+1),'-i','one.mp4','-frames:v','1','-vf',f'scale={scale},hue=h={60*i}',str(sample.DATA/f'art/{prefix}{i}.png')],check=True)
server=sample.ThreadingHTTPServer(('127.0.0.1',8090),functools.partial(sample.Handler,directory=str(sample.DATA)))
threading.Thread(target=server.serve_forever,daemon=True).start()
if tap('Browse add-ons'):
    shot('07-addons')
    if tap('Addon URL'):
        shell('input','text',sample.BASE+'/manifest.json')
        time.sleep(2)
        shell('input','keyevent','KEYCODE_BACK')
        time.sleep(2)
        tap('Install Addon','Add Addon')
        time.sleep(7)
        shot('07-install')
        tap('OK','Done','Close')
    shell('am','force-stop','com.nuvio.one')
    shell('am','start','-W','-n','com.nuvio.one/com.nuvio.app.MainActivity')
    time.sleep(9)
    tap('Cinema')
    time.sleep(8)
    shot('07-catalogue')
shell('input','swipe',525,1850,525,400,680)
time.sleep(2)
shot('08-scroll')
for i,label in enumerate(['Search','Library','Downloads'],9):
    if tap(label):shot(str(i)+'-'+label)
if not shell('pidof','com.nuvio.one').strip():raise RuntimeError('app not running')
adb('push','one.mp4','/sdcard/Download/one.mp4')
shell('am','broadcast','-a','android.intent.action.MEDIA_SCANNER_SCAN_FILE','-d','file:///sdcard/Download/one.mp4')
time.sleep(4)
uri='content://media/external/video/media'
rows=shell('content','query','--uri',uri,'--projection','_id:_display_name')
match=re.search(r'_id=(\d+), _display_name=one.mp4',rows)
video=uri+'/'+match[1] if match else 'content://com.android.externalstorage.documents/document/primary%3ADownload%2Fone.mp4'
print(shell('am','start','-W','-n','com.nuvio.one/com.nuvio.app.LocalVideoPlayerActivity','-a','android.intent.action.VIEW','--grant-read-uri-permission','-d',video,'-t','video/mp4'))
time.sleep(9)
shot('12-playback')
shell('input','tap',400,520)
time.sleep(.7)
shot('13-controls')
