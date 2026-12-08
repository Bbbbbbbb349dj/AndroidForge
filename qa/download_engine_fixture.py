#!/usr/bin/env python3
"""Disposable API36 Downloads-interface fixtures. Never targets a release/physical device.
Media is generated locally. No public ADB, real account, copyrighted episode or provider token.
"""
import hashlib
import json
from pathlib import Path
import re
import socket
import sqlite3
import struct
import subprocess
import tempfile
import threading
import time
from urllib.parse import urlsplit, parse_qs
import uuid
import xml.etree.ElementTree as ET
import exploratory_fixture as fixture

LOCK = threading.Lock()
COUNTS = {}
EVENTS = []
ROOT = fixture.DATA / 'engine'


def prepare():
    ROOT.mkdir(parents=True, exist_ok=True)
    def ff(*args):
        subprocess.run(['ffmpeg', '-hide_banner', '-loglevel', 'error', '-y', *map(str,args)], check=True)
    sample = ROOT/'sample.mp4'
    if not sample.exists():
        ff('-f','lavfi','-i','testsrc2=size=320x180:rate=24','-f','lavfi','-i','sine=frequency=660:sample_rate=48000',
           '-t','8','-c:v','libx264','-preset','ultrafast','-crf','34','-g','48','-c:a','aac','-b:a','48k','-movflags','+faststart',sample)
    if not (ROOT/'sample.mkv').exists():
        ff('-i',sample,'-c','copy',ROOT/'sample.mkv')
    if not (ROOT/'recovery.mkv').exists():
        # Valid Matroska Void padding keeps an eight-second legal sample large enough
        # for real in-flight interruptions without manufacturing long copyrighted media.
        with (ROOT/'recovery.mkv').open('wb') as out:
            out.write((ROOT/'sample.mkv').read_bytes())
            size=64*1024*1024
            out.write(b'\xec'+struct.pack('>Q',(1<<56)|size))
            out.truncate(out.tell()+size)
    if not (ROOT/'large.mp4').exists():
        with (ROOT/'large.mp4').open('wb') as output:
            output.write(sample.read_bytes())
            size=96*1024*1024
            output.write(struct.pack('>I4s',size,b'free'))
            output.truncate(output.tell()+size-8)
    if not (ROOT/'hls'/'index.m3u8').exists():
        (ROOT/'hls').mkdir(exist_ok=True)
        ff('-i',sample,'-c','copy','-f','hls','-hls_time','2','-hls_list_size','0',ROOT/'hls'/'index.m3u8')
    if not (ROOT/'dash'/'index.mpd').exists():
        (ROOT/'dash').mkdir(exist_ok=True)
        ff('-i',sample,'-c','copy','-f','dash','-seg_duration','2',ROOT/'dash'/'index.mpd')
    ff('-i',sample,'-an','-c','copy',ROOT/'video.mp4')
    ff('-i',sample,'-vn','-c','copy',ROOT/'audio.m4a')
    (ROOT/'manifest.json').write_text(json.dumps({p.relative_to(ROOT).as_posix():dict(bytes=p.stat().st_size,
        sha256=hashlib.sha256(p.read_bytes()).hexdigest()) for p in ROOT.rglob('*') if p.is_file() and p.name!='manifest.json'},indent=2))


def items():
    now=int(time.time()*1000)
    result=[]
    for count in (28,48,100):
        for number in range(1,count+1):
            name=f'engine-{count}-{number:03}'
            url=f'{fixture.BASE}/engine/sample.mp4?episode={name}'
            audio=None; kind=None
            if count==28:
                if number==1: url=f'{fixture.BASE}/engine/large.mp4'
                elif number==2: url=f'{fixture.BASE}/engine/disconnect.mp4'
                elif number==3: url=f'{fixture.BASE}/engine/stall.mp4'
                elif number==4: url=f'{fixture.BASE}/engine/unavailable.mp4'
                elif number==5: url=f'{fixture.BASE}/engine/expired.mp4'
                elif number==6: url=f'{fixture.BASE}/engine/opaque-hls'
                elif number==7: url=f'{fixture.BASE}/engine/opaque-dash'
                elif number==8: url=f'{fixture.BASE}/engine/video.mp4';audio=f'{fixture.BASE}/engine/audio.m4a'
                elif number==9: url=f'{fixture.BASE}/engine/sample.mkv'
            item=dict(id=name,contentType='series',parentMetaId=f'qa:engine:{count}',parentMetaType='series',
                videoId=f'qa:engine:{count}:1:{number}',title=f'QA Engine Batch {count}',seasonNumber=1,episodeNumber=number,
                episodeTitle=f'Episode {number}',streamTitle='QA Synthetic 1080p',providerName='Nuvio Isolated QA',
                providerAddonId=f'addon:org.nuvio.qa.synthetic:{fixture.BASE}/manifest.json',sourceUrl=url,sourceAudioUrl=audio,streamFormat=kind,
                fileName=name+('.mkv' if count==28 and number==9 else '.mp4'),status='Paused',createdAtEpochMs=now+len(result),updatedAtEpochMs=now,
                sourceProfileId=1,sourceAccountId='local_user',sourceResolvedAtEpochMs=now)
            if count==28 and number==5:
                item['sourceRefreshPreference']=dict(addonId=f'addon:org.nuvio.qa.synthetic:{fixture.BASE}/manifest.json',addonName='Nuvio Isolated QA',
                    sourceName=None,releaseName='qa synthetic',sourceHost='10.0.2.2',quality='1080p',audioVariant=None)
            result.append(item)
    return result


def recovery_items():
    """Additional paused rows, never replacing any existing completed/partial records."""
    now=int(time.time()*1000)
    result=[]
    for number in range(1,9):
        group=1 if number<=4 else (2 if number<=6 else 3)
        name=f'engine-recovery-{number:03}'
        result.append(dict(id=name,contentType='series',parentMetaId=f'qa:recovery:{group}',parentMetaType='series',
            videoId=f'qa:recovery:{group}:1:{number}',title=f'QA Recovery {group}',seasonNumber=1,episodeNumber=number,
            episodeTitle=f'Recovery {number}',streamTitle='QA Recovery MKV H264 AAC',providerName='Nuvio Isolated QA',
            providerAddonId=f'addon:org.nuvio.qa.synthetic:{fixture.BASE}/manifest.json',sourceUrl=f'{fixture.BASE}/engine/recovery.mkv?episode={name}',
            fileName=name+'.mkv',status='Paused',createdAtEpochMs=now+number,updatedAtEpochMs=now,
            sourceProfileId=1,sourceAccountId='local_user',sourceResolvedAtEpochMs=now))
    return result


def seed():
    if fixture.adb('shell','getprop','ro.kernel.qemu').strip() != '1':
        raise SystemExit('Refusing to seed a physical device')
    fixture.adb('shell','run-as',fixture.PACKAGE,'id')
    fixture.adb('shell','am','force-stop',fixture.PACKAGE)
    # Preserve fixture.seed's existing completed files/history; append only authorized paused rows.
    import xml.etree.ElementTree as ET
    raw=fixture.adb('exec-out','run-as',fixture.PACKAGE,'cat','shared_prefs/nuvio_downloads.xml')
    xml=ET.fromstring(raw)
    old=json.loads(next(x.text for x in xml if x.get('name')=='downloads_payload_1'))
    additions=items()+recovery_items()
    assert not ({r['id'] for r in old['items']} & {r['id'] for r in additions}), 'Never reseed existing histories'
    old['items'] += additions
    fixture.pref('nuvio_downloads',{'downloads_payload_1':old})
    fixture.pref('nuvio_auth',{'anonymous_user_id':'local_user'})
    fixture.pref('nuvio_downloads_settings',{'max_download_concurrency':3,'max_series_episode_concurrency':3,
        'max_concurrent_shows':3,'allow_mobile_data_downloads':True})
    (fixture.DATA/'engine-seed.json').write_text(json.dumps(dict(counts=[28,48,100],accepted=184,recovery_rows=8,
        entry='Paused fixtures imported through existing download history; actual queue starts only through Downloads UI Resume controls.',
        cases={i['id']:i['sourceUrl'].split('/engine/')[-1] for i in items()[:8]}),indent=2))


def handle(handler):
    path=urlsplit(handler.path).path
    if not path.startswith('/engine/'): return False
    with LOCK:
        COUNTS[path]=COUNTS.get(path,0)+1; count=COUNTS[path]
    if path=='/engine/unavailable.mp4' or path=='/engine/expired.mp4':
        handler.send_error(404 if 'unavailable' in path else 410);return True
    target=path.removeprefix('/engine/')
    if target in ('disconnect.mp4','stall.mp4','renewed.mp4'): target='sample.mp4'
    if target=='opaque-hls':target='hls/index.m3u8'
    if target=='opaque-dash':target='dash/index.mpd'
    # Relative references in opaque manifests need their original directory as a redirect base.
    if path in ('/engine/opaque-hls','/engine/opaque-dash'):
        handler.send_response(302);handler.send_header('Location','/engine/'+target);handler.send_header('Content-Length','0');handler.end_headers();return True
    file=(ROOT/target).resolve()
    if not file.is_relative_to(ROOT.resolve()) or not file.is_file(): handler.send_error(404);return True
    size=file.stat().st_size
    match=re.fullmatch(r'bytes=(\d+)-(\d*)',handler.headers.get('Range',''))
    start=int(match[1]) if match else 0;end=min(int(match[2]) if match and match[2] else size-1,size-1)
    if start>=size: handler.send_error(416);return True
    handler.send_response(206 if match else 200)
    types={'.m3u8':'application/vnd.apple.mpegurl','.mpd':'application/dash+xml','.ts':'video/mp2t','.m4a':'audio/mp4','.m4s':'video/iso.segment','.mkv':'video/x-matroska'}
    handler.send_header('Content-Type',types.get(file.suffix,'video/mp4'))
    handler.send_header('Content-Length',str(end-start+1));handler.send_header('Accept-Ranges','bytes')
    handler.send_header('ETag','"qa-'+str(size)+'-'+file.name+'"')
    if match:handler.send_header('Content-Range',f'bytes {start}-{end}/{size}')
    handler.end_headers()
    fail=path=='/engine/disconnect.mp4' and end-start>1 and count<=2
    stall=path=='/engine/stall.mp4' and end-start>1 and count<=2
    request_id=uuid.uuid4().hex
    episode=parse_qs(urlsplit(handler.path).query).get('episode',[path])[0]
    event=dict(kind='start',request_id=request_id,episode=episode,path=path,range=handler.headers.get('Range'),start=start,end=end,disconnect=fail,stall=stall,time=time.time())
    log_event(event)
    sent=0
    try:
        with file.open('rb') as media:
            media.seek(start);remaining=end-start+1;sent=0
            while remaining:
                block=media.read(min(16384 if file.name=='recovery.mkv' else 65536,remaining))
                if not block:break
                handler.wfile.write(block);handler.wfile.flush();sent+=len(block);remaining-=len(block)
                if stall and sent>=65536: time.sleep(67);stall=False
                if fail and sent>=(end-start+1)//2:
                    handler.connection.shutdown(socket.SHUT_RDWR);handler.connection.close();break
                if file.name=='large.mp4':time.sleep(.045)
                if file.name=='recovery.mkv':time.sleep(.20)
    except (BrokenPipeError,ConnectionResetError,OSError):pass
    finally:
        log_event(dict(kind='end',request_id=request_id,episode=episode,path=path,sent=sent,time=time.time()))
    return True


def log_event(event):
    with LOCK:
        EVENTS.append(event)
        with (ROOT/'requests.jsonl').open('a') as log: log.write(json.dumps(event)+'\n')


def overlap_summary(events):
    # Only actual response bodies, excluding one-byte capability probes. Count files,
    # not parallel range connections within a file. Half-open start/end intervals.
    active={}; peak=0; peak_episodes=[]
    for event in sorted(events,key=lambda e:e['time']):
        ident=event.get('request_id')
        if not ident: continue
        if event['kind']=='start' and event['end']-event['start']>1:
            active[ident]=event['episode']
        elif event['kind']=='end': active.pop(ident,None)
        episodes=sorted(set(active.values()))
        if len(episodes)>peak: peak=len(episodes);peak_episodes=episodes
    return dict(max_overlapping_file_bodies=peak,episodes_at_peak=peak_episodes,
        limitation='Server-side response intervals; socket buffers and transport loss may delay end detection. Pair with app byte progress.')


def preservation_checkpoint():
    """Read-only external QA snapshot. Never used by the application transfer path."""
    records={}
    downloads=[]
    for pref in ('nuvio_library','nuvio_watch_progress','nuvio_downloads'):
        raw=fixture.adb('exec-out','run-as',fixture.PACKAGE,'cat',f'shared_prefs/{pref}.xml')
        xml=ET.fromstring(raw)  # Missing/unreadable preferences must fail, not hash an error string.
        records[pref]=dict(sha256=hashlib.sha256(raw.encode()).hexdigest(),bytes=len(raw))
        if pref=='nuvio_downloads':
            downloads=json.loads(next(n.text for n in xml if n.get('name')=='downloads_payload_1'))['items']
    files=fixture.adb('shell','run-as',fixture.PACKAGE,'ls','-ln','files/downloads')
    # Only the three initial, 18MiB synthetic completed fixtures, not arbitrary files.
    original_hashes={}
    for number in range(3):
        name=f'qa-{number}.mp4'
        original_hashes[name]=fixture.adb('shell','run-as',fixture.PACKAGE,'sha256sum','files/downloads/'+name).split()[0]
    identities=sorted((x['id'],x['fileName'],x['videoId']) for x in downloads)
    identity_digest=hashlib.sha256(json.dumps(identities,separators=(',',':')).encode()).hexdigest()
    result=dict(preferences=records,download_record_count=len(downloads),
        download_identities_sha256=identity_digest,original_completed_files=original_hashes,
        recovery_records=[dict(id=x['id'],status=x['status'],bytes=x.get('downloadedBytes',0)) for x in downloads if x['id'].startswith('engine-recovery-')],
        file_listing=files[-14000:])
    destination=Path('emulator-evidence');destination.mkdir(exist_ok=True)
    (destination/f'preservation-{time.time_ns()}.json').write_text(json.dumps(result,indent=2))
    return json.dumps(result)


def report():
    root=Path('emulator-evidence');root.mkdir(exist_ok=True)
    with tempfile.TemporaryDirectory() as temp:
        base=Path(temp)/'queue-v2.db'
        for suffix in ('','-wal','-shm'):
            p=subprocess.run(['adb','exec-out','run-as',fixture.PACKAGE,'cat','files/download-transfers/queue-v2.db'+suffix],capture_output=True)
            if p.returncode==0:(Path(str(base)+suffix)).write_bytes(p.stdout)
        connection=sqlite3.connect(base)
        rows=connection.execute('select filename,status,bytes,phase from transfers').fetchall();connection.close()
    grouped={str(size):{} for size in (28,48,100)}
    grouped['recovery']={}
    for filename,status,bytes_,phase in rows:
        for size in grouped:
            if filename.startswith('engine-'+size+'-'):grouped[size][status]=grouped[size].get(status,0)+1
    result=dict(groups=grouped,rows=[dict(file=r[0],status=r[1],bytes=r[2],phase=r[3]) for r in rows if r[0].startswith('engine-')],
        files=fixture.adb('shell','run-as',fixture.PACKAGE,'ls','-l','files/downloads')[-14000:],
        cache=subprocess.run(['adb','shell','run-as',fixture.PACKAGE,'du','-sk','no_backup/download-engine-v2'],capture_output=True,text=True).stdout,
        events=[json.loads(line) for line in (ROOT/'requests.jsonl').read_text().splitlines()][-50:] if (ROOT/'requests.jsonl').exists() else [])
    probes={}
    for number in (1,2,3,6,7,8,9):
        name=f'engine-28-{number:03}'+('.mkv' if number==9 else '.mp4')
        if not any(r[0]==name and r[1]=='Completed' for r in rows): continue
        if number==1: continue  # Large content is exercised through UI; do not copy 96 MiB into every observation.
        media=subprocess.run(['adb','exec-out','run-as',fixture.PACKAGE,'cat','files/downloads/'+name],capture_output=True)
        if media.returncode: continue
        local=root/name;local.write_bytes(media.stdout)
        probe=subprocess.run(['ffprobe','-v','error','-show_entries','stream=codec_name,codec_type,duration','-of','json',str(local)],capture_output=True,text=True)
        decode=subprocess.run(['ffmpeg','-hide_banner','-v','error','-i',str(local),'-f','null','-'],capture_output=True,text=True,timeout=30)
        probes[name]=dict(bytes=len(media.stdout),sha256=hashlib.sha256(media.stdout).hexdigest(),probe=json.loads(probe.stdout or '{}'),decode_exit=decode.returncode,decode_errors=decode.stderr[-2000:])
    all_events=[json.loads(line) for line in (ROOT/'requests.jsonl').read_text().splitlines()] if (ROOT/'requests.jsonl').exists() else []
    result['server_overlap']=overlap_summary(all_events)
    result['media_probes']=probes
    (root/'download-engine-report.json').write_text(json.dumps(result,indent=2))
    return json.dumps(dict(groups=grouped, special_cases=sorted([r for r in result['rows'] if r['file'].startswith('engine-28-')],key=lambda r:r['file'])[:8], media_probes=probes, total_records=len(rows), cache=result['cache'], recovery_rows=[r for r in result['rows'] if r['file'].startswith('engine-recovery-')], server_overlap=result['server_overlap'], last_requests=result['events'][-16:]))


if __name__=='__main__':
    import sys
    {'prepare':prepare,'seed':seed,'report':lambda:print(report())}[sys.argv[1]]()
