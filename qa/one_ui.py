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
    return path
def tap(*labels):
    for attempt in range(3):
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
    if tap('Default','Guest','Profile 1','User 1'):shot('03-profile')
time.sleep(6)
shot('04-initial')
if tap('Home'):
    shot('05-home')
    shell('input','swipe',525,1750,525,465,650)
    time.sleep(2)
    shot('06-scroll')
for i,label in enumerate(['Search','Library','Downloads'],7):
    if tap(label):shot(str(i)+'-'+label)
if not shell('pidof','com.nuvio.one').strip():raise RuntimeError('app not running')
