"""Read-only continuous-playback observation in a disposable emulator.
No screenshot/UIAutomator calls occur during the sampling interval. SF/UI rates
are not decoded video FPS. Keep native decoder, media metrics and compositor
readbacks separate; an unavailable counter is a limitation, not zero FPS.
"""
import json
import hashlib
from pathlib import Path
import subprocess
import time

VLC_PACKAGE = 'org.videolan.vlc'
FIXTURE_URL = 'http://10.0.2.2:8090/media/qa-pattern-180.mp4'


def sample(adb, folder, package, seconds):
    if package not in ('com.nuvio.app', 'com.nuviodebug.com', VLC_PACKAGE):
        raise ValueError('Only the isolated reference/target players may be observed')
    seconds = min(60, max(15, int(seconds)))
    folder = Path(folder); folder.mkdir(parents=True, exist_ok=True)
    errors = []

    def read(name, *command):
        try:
            text = adb(*command, timeout=15)
        except Exception as exc:
            errors.append(name + ': ' + str(exc)); text = ''
        (folder / (name + '.txt')).write_text(text)
        return text

    boot_before = read('boot-before', 'shell', 'cat', '/proc/sys/kernel/random/boot_id')
    pid_before = read('pid-before', 'shell', 'pidof', package)
    read('properties', 'shell', 'getprop')
    read('codec-before', 'shell', 'dumpsys', 'media.codec')
    read('layers-before', 'shell', 'dumpsys', 'SurfaceFlinger', '--list')
    read('gfx-reset', 'shell', 'dumpsys', 'gfxinfo', package, 'reset')
    read('sf-enable', 'shell', 'dumpsys', 'SurfaceFlinger', '--timestats', '-clear', '-enable')
    started = time.monotonic()
    time.sleep(seconds)
    elapsed = time.monotonic() - started
    # End the compositor window before slow diagnostic reads.
    sf = read('sf-timestats', 'shell', 'dumpsys', 'SurfaceFlinger', '--timestats', '-dump')
    read('sf-disable', 'shell', 'dumpsys', 'SurfaceFlinger', '--timestats', '-disable')
    codec = read('codec-after', 'shell', 'dumpsys', 'media.codec')
    media = read('media-metrics', 'shell', 'dumpsys', 'media.metrics')
    gfx = read('gfx-framestats', 'shell', 'dumpsys', 'gfxinfo', package, 'framestats')
    logs = read('logcat', 'logcat', '-d', '-t', '4000', '-v', 'threadtime')
    read('foreground-after', 'shell', 'dumpsys', 'activity', 'activities')
    boot_after = read('boot-after', 'shell', 'cat', '/proc/sys/kernel/random/boot_id')
    pid_after = read('pid-after', 'shell', 'pidof', package)
    crashes = read('crash-buffer', 'logcat', '-b', 'crash', '-d', '-t', '180', '-v', 'threadtime')
    selected_logs = '\n'.join(line for line in logs.splitlines() if any(tag in line for tag in
        ('PlaybackPerf', 'RenderGeometry', 'ParentalGuide', 'Surface attached', 'Surface detached',
         'droppedFrames', 'severe playback lag', 'video_output_stalled', 'firstFrame', 'c2.goldfish', 'libvlc')))
    # Retain all identifying/counter lines, not a tail full of audio/histogram bins.
    # Full raw files above remain the authoritative evidence.
    sf_counters = '\n'.join(line for line in sf.splitlines() if any(token in line for token in
        ('statsStart', 'statsEnd', 'Time', 'Duration', 'layerName', 'packageName', 'uid =',
         'totalFrames', 'droppedFrames', 'lateAcquireFrames', 'totalTimelineFrames', 'jankyFrames',
         'JankyFrames', 'displayRefreshRate', 'renderRate', 'averageFPS', 'frameRate =')))
    media_counters = '\n'.join(line for line in media.splitlines() if any(token in line.lower() for token in
        ('codec', 'video', 'framerate', 'dropped', 'framesrendered', 'framesdecoded')))
    fixture = Path('qa-fixture-data/media/qa-pattern-180.mp4')
    fixture_sha256 = hashlib.sha256(fixture.read_bytes()).hexdigest() if fixture.exists() else None
    # Store exact, bounded excerpts, never manufacture frame counts from UI clocks.
    report = dict(package=package, requested_seconds=seconds, sampling_elapsed_seconds=elapsed,
        screenshot_or_uiautomator_during_interval=False, errors=errors, fixture_sha256=fixture_sha256,
        boot_before=boot_before.strip(), boot_after=boot_after.strip(),
        pid_before=pid_before.strip(), pid_after=pid_after.strip(), crash_buffer=crashes[-5000:],
        compositor=sf_counters[:8500], decoder=codec[-4000:], media_metrics=media_counters[-6500:],
        ui_framestats=gfx[:1800], playback_logs=selected_logs[-6500:],
        limitation='SF/UI counters are not decoder output FPS; full raw counters saved separately. Emulator is not physical Moto.')
    (folder/'report.json').write_text(json.dumps(report, indent=2))
    return json.dumps(report)


def recording_frames(adb, folder, root, repo, sha, run, publish, timestamps):
    from PIL import Image
    import base64
    import io
    records = sorted(Path(root).glob('interaction-*.mp4'))
    if not records:
        raise ValueError('Stop an actual screen recording first')
    if not isinstance(timestamps, list) or not 1 <= len(timestamps) <= 10:
        raise ValueError('Review1–10 actual recording timestamps per request')
    clip = records[-1]
    labels = []
    for index, timestamp in enumerate(timestamps):
        timestamp = float(timestamp)
        if not 0 <= timestamp < 180:
            raise ValueError('Timestamp outside bounded recording')
        raw = subprocess.check_output(['ffmpeg', '-v', 'error', '-ss', str(timestamp), '-i', str(clip),
            '-frames:v', '1', '-f', 'image2pipe', '-vcodec', 'png', '-threads', '1', '-'], timeout=30)
        image = Image.open(io.BytesIO(raw)).convert('RGB'); image.thumbnail((960, 960))
        output = io.BytesIO(); image.save(output, format='JPEG', quality=65)
        label = Path(folder).name + f'-motion-{index:02}'
        publish(repo, sha, run, label, dict(recording=clip.name, timestamp_seconds=timestamp,
            image_base64=base64.b64encode(output.getvalue()).decode(), nodes=[],
            limitation='Actual screenrecord frame; not a mockup or FPS acceptance.'))
        labels.append(label)
    return json.dumps(dict(recording=clip.name, frame_labels=labels))
