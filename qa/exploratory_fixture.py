#!/usr/bin/env python3
"""Synthetic product-QA data and loopback-only addon. No personal account/API keys.
Seeds a disposable debuggable emulator installation via run-as; never production.
"""
import argparse
from functools import partial
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
import json
from pathlib import Path
import subprocess
import time
from urllib.parse import unquote, urlsplit
import xml.etree.ElementTree as ET

PACKAGE='com.nuviodebug.com'
BASE='http://10.0.2.2:8090'
DATA=Path('qa-fixture-data')
TITLES=[('qa:movie:harbor','movie','Harbor Lights'),('qa:series:orbit','series','Orbit Station'),
        ('qa:anime:garden','series','Paper Garden'),('qa:movie:ridge','movie','The Quiet Ridge'),
        ('qa:series:night','series','Night Dispatch'),('qa:movie:rain','movie','Rain Atlas')]


def metas():
    result=[]
    for i,(ident,kind,name) in enumerate(TITLES):
        item=dict(id=ident,type=kind,name='QA · '+name,poster=f'{BASE}/art/{i}.png',
            background=f'{BASE}/art/wide-{i}.png',description='Isolated synthetic QA fixture. No commercial media or personal account.',
            releaseInfo='2025',genres=['Animation' if i==2 else 'Drama'],runtime='2 min')
        if kind=='series':
            item['videos']=[dict(id=f'{ident}:1:{e}',title=f'QA Episode {e}',season=1,episode=e,
                released='2025-01-01T00:00:00.000Z',thumbnail=f'{BASE}/art/wide-{i}.png') for e in range(1,4)]
        result.append(item)
    return result


class Handler(SimpleHTTPRequestHandler):
    def log_message(self,*args):
        pass
    def do_GET(self):
        path=unquote(urlsplit(self.path).path)
        if path.startswith('/engine/'):
            import download_engine_fixture
            if download_engine_fixture.handle(self): return
        value=None
        if path=='/manifest.json':
            value=dict(id='org.nuvio.qa.synthetic',version='1.0.0',name='Nuvio Isolated QA',
                description='Local authorized fixtures only',resources=['catalog','meta','stream','subtitles'],types=['movie','series'],
                idPrefixes=['qa:'],catalogs=[dict(type=t,id='qa-'+t,name='QA '+t.title()) for t in ['movie','series']])
        elif path.startswith('/catalog/'):
            kind=path.split('/')[2]; value=dict(metas=[m for m in metas() if m['type']==kind])
        elif path.startswith('/meta/'):
            ident=path.rsplit('/',1)[-1].removesuffix('.json')
            value=dict(meta=next((m for m in metas() if m['id']==ident),None))
        elif path.startswith('/stream/'):
            value=dict(streams=[dict(name='QA Synthetic 1080p',title='Authorized generated test pattern',
                url=f'{BASE}/engine/renewed.mp4' if 'qa:engine:28:1:5' in path else f'{BASE}/media/qa-pattern-180.mp4',behaviorHints=dict(filename='QA.Pattern.2025.1080p.mp4'),
                subtitles=[dict(id='qa-en',url=f'{BASE}/media/qa-en.srt',lang='en')])])
        elif path.startswith('/subtitles/'):
            value=dict(subtitles=[dict(id='qa-en',url=f'{BASE}/media/qa-en.srt',lang='en')])
        if value is not None:
            body=json.dumps(value).encode(); self.send_response(200)
            self.send_header('Content-Type','application/json'); self.send_header('Content-Length',str(len(body)))
            self.end_headers(); self.wfile.write(body); return
        super().do_GET()


def prepare():
    from PIL import Image,ImageDraw
    (DATA/'art').mkdir(parents=True,exist_ok=True); (DATA/'media').mkdir(exist_ok=True)
    for i,(_,_,title) in enumerate(TITLES):
        for wide,size in [(False,(360,540)),(True,(960,540))]:
            image=Image.new('RGB',size,[(24,55,75),(70,36,92),(23,87,67),(105,59,28),(38,40,90),(88,32,52)][i])
            draw=ImageDraw.Draw(image); draw.rectangle((18,18,size[0]-18,size[1]-18),outline='white',width=3)
            draw.text((30,60),'NUVIO QA\n\n'+title+'\n\nSynthetic fixture',fill='white',font_size=24)
            image.save(DATA/'art'/f'{"wide-" if wide else ""}{i}.png')
    media=DATA/'media'/'qa-pattern-180.mp4'
    if not media.exists():
        chapters=DATA/'media'/'chapters.ffmeta'
        chapters.write_text(';FFMETADATA1\n[CHAPTER]\nTIMEBASE=1/1000\nSTART=0\nEND=12000\ntitle=Intro\n[CHAPTER]\nTIMEBASE=1/1000\nSTART=12000\nEND=180000\ntitle=Main feature\n')
        subprocess.run(['ffmpeg','-hide_banner','-loglevel','error','-y','-f','lavfi','-i','testsrc2=size=640x360:rate=24',
            '-f','lavfi','-i','sine=frequency=440:sample_rate=48000','-f','ffmetadata','-i',str(chapters),'-map_metadata','2','-map_chapters','2','-t','180','-c:v','libx264','-preset','ultrafast',
            '-crf','34','-c:a','aac','-b:a','64k','-movflags','+faststart',str(media)],check=True)
    (DATA/'media'/'qa-en.srt').write_text('1\n00:00:01,000 --> 00:01:00,000\nAuthorized English QA subtitle.\n\n2\n00:01:05,000 --> 00:02:30,000\nSynthetic media, no personal data.\n')


def adb(*args,input=None,binary=False):
    p=subprocess.run(['adb',*args],input=input,capture_output=True)
    if p.returncode:
        raise RuntimeError('ADB fixture operation failed: '+p.stderr.decode(errors='replace')+' '+p.stdout.decode(errors='replace'))
    return p.stdout if binary else p.stdout.decode()


def write_private(path,body):
    # Fixed QA package; both path and content are generated locally, never command input.
    if not path.startswith(('shared_prefs/','files/')) or '..' in path:
        raise ValueError('Unsafe fixture path')
    temp=DATA/'seed.tmp'; temp.write_bytes(body if isinstance(body,bytes) else body.encode())
    adb('push',str(temp),'/data/local/tmp/nuvio-qa-seed')
    adb('shell','run-as',PACKAGE,'mkdir','-p',str(Path(path).parent))
    subprocess.run(['adb','shell',f'run-as {PACKAGE} sh -c \'cat /data/local/tmp/nuvio-qa-seed > {path}\''],check=True,capture_output=True)


def pref(name,values):
    root=ET.Element('map')
    for key,value in values.items():
        if isinstance(value,bool): ET.SubElement(root,'boolean',name=key,value=str(value).lower())
        elif isinstance(value,int): ET.SubElement(root,'int',name=key,value=str(value))
        else: ET.SubElement(root,'string',name=key).text=value if isinstance(value,str) else json.dumps(value)
    write_private('shared_prefs/'+name+'.xml',ET.tostring(root,encoding='utf-8',xml_declaration=True))


def seed():
    # Guard: this script cannot target a device unless it is the Android emulator.
    if adb('shell','getprop','ro.kernel.qemu').strip()!='1':
        raise SystemExit('Refusing to seed a physical device')
    adb('shell','am','force-stop',PACKAGE)
    adb('shell','run-as',PACKAGE,'id')  # release builds intentionally fail this gate
    now=int(time.time()*1000)
    library=[]; progress=[]; downloads=[]; folders=[]
    for i,m in enumerate(metas()):
        cat=['watching','completed','on_hold','plan_to_watch','dropped','favourites'][i]
        library.append(dict(id=m['id'],type=m['type'],name=m['name'],poster=m['poster'],banner=m['background'],
            description=m['description'],mediaCategory='anime' if i==2 else None,savedAtEpochMs=now-i*1000,listKeys=['local:'+cat]))
        if i<3:
            series=m['type']=='series'; video=m['id']+(':1:1' if series else '')
            progress.append(dict(contentType=m['type'],parentMetaId=m['id'],parentMetaType=m['type'],videoId=video,
                title=m['name'],poster=m['poster'],lastPositionMs=30000,durationMs=180000,lastUpdatedEpochMs=now,
                seasonNumber=1 if series else None,episodeNumber=1 if series else None,
                lastSourceUrl=f'{BASE}/media/qa-pattern-180.mp4',providerName='QA Synthetic'))
            name=f'qa-{i}.mp4'; target=f'/data/user/0/{PACKAGE}/files/downloads/{name}'
            write_private('files/downloads/'+name,(DATA/'media'/'qa-pattern-180.mp4').read_bytes())
            skip=dict(videoId=video,parentId=m['id'],season=1 if series else None,episode=1 if series else None,
                releaseIdentity=name,durationMs=180000,checkedAtMs=now,segments=[dict(startTime=5,endTime=12,type='intro',provider='chapters')])
            downloads.append(dict(id=f'qa-download-{i}',contentType=m['type'],parentMetaId=m['id'],parentMetaType=m['type'],
                videoId=video,title=m['name'],poster=m['poster'],seasonNumber=1 if series else None,episodeNumber=1 if series else None,
                streamTitle='QA Synthetic',providerName='QA Synthetic',sourceUrl=f'{BASE}/media/qa-pattern-180.mp4',
                localFileUri='file://'+target,fileName=name,status='Completed',createdAtEpochMs=now,updatedAtEpochMs=now,
                downloadedBytes=(DATA/'media'/'qa-pattern-180.mp4').stat().st_size,offlineSkip=skip))
            side='files/downloads/'+name+'.subtitles/'
            write_private(side+'0.srt',(DATA/'media'/'qa-en.srt').read_text())
            write_private(side+'manifest.json',json.dumps(dict(languagePolicyVersion=2,complete=True,contentKey=video,
                tracks=[dict(sourceUrl='qa-synthetic',fileName='0.srt',language='en',name='QA English')])) )
            write_private(side+'skip.json',json.dumps(skip))
        folders.append(dict(id=f'qa-folder-{i}',name=m['name'],title=m['name'],coverImageUrl=m['poster'],
            tileShape=['poster','landscape','square'][i%3],sources=[dict(provider='addon',addonId='org.nuvio.qa.synthetic',
                type=m['type'],catalogId='qa-'+m['type'])]))
    pref('nuvio_library',{'library_payload_1':dict(items=library,localCategoryOverridesByKey={f'{x["type"]}:{x["id"]}':x['listKeys'] for x in library})})
    pref('nuvio_watch_progress',{'watch_progress_payload_1':dict(entries=progress)})
    pref('nuvio_downloads',{'downloads_payload_1':dict(items=downloads)})
    pref('nuvio_addons',{'installed_manifest_urls_1':BASE+'/manifest.json'})
    collections=[dict(id='qa-collection-a',title='QA Cinema Shelf',viewMode='TABBED_GRID',folders=folders[:3]),
                 dict(id='qa-collection-b',title='QA Evening Picks',viewMode='ROWS',folders=folders[3:])]
    pref('nuvio_collections',{'collections_payload_1':collections})
    pref('nuvio_enhanced_settings',{'enhanced_settings_payload_1':dict(bottomRowStyle='Frosted Glass',bottomRowOpacity=.65,playerBackButtonOnRight=False,playerStatusOverlayEnabled=True)})
    pref('nuvio_player_settings',{'toolbar_layout_1':'sources:v,resize:v,subtitles:v,audio:v,quality:v,episodes:v,speed:v,chapters:v,download:o;v2;align=center',
        'player_show_end_time_1':True,'android_exo_chapters_enabled_1':True,'use_legacy_player_layout_1':True})
    (DATA/'seed-manifest.json').write_text(json.dumps(dict(package=PACKAGE,profile='disposable guest profile1',
        library=library,collections=collections,downloads=len(downloads),continue_watching=len(progress),
        limitations=['No personal accounts. No OpenSubtitles key/account configured. No real CloudStream extension configured.',
        'Incident profile explicitly enables existing Legacy layout and status capsule for visual QA; these are not app defaults.',
        'Synthetic skip metadata is a QA fixture, not provider-validated metadata. Collection JSON seeded through existing import schema.']),indent=2))
    print('Seeded isolated emulator QA data; no personal account accessed')


if __name__=='__main__':
    p=argparse.ArgumentParser();p.add_argument('mode',choices=['prepare','seed','serve']);a=p.parse_args()
    if a.mode=='prepare':prepare()
    elif a.mode=='seed':seed()
    else: ThreadingHTTPServer(('0.0.0.0',8090),partial(Handler,directory=str(DATA))).serve_forever()
