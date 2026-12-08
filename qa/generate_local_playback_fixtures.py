#!/usr/bin/env python3
"""Small synthetic codecs only; no user media or network input."""
import json
from pathlib import Path
import shutil
import subprocess
import imageio_ffmpeg

root = Path('.cache/local-playback-fixtures')
root.mkdir(parents=True, exist_ok=True)
ffmpeg = shutil.which('ffmpeg') or imageio_ffmpeg.get_ffmpeg_exe()
rows = [
    ('h264.mp4', 'libx264', 'yuv420p'), ('h264.mkv', 'libx264', 'yuv420p'),
    ('h264-10.mkv', 'libx264', 'yuv420p10le'),
    ('hevc.mp4', 'libx265', 'yuv420p'), ('hevc-10.mkv', 'libx265', 'yuv420p10le'),
    ('av1.mkv', 'libaom-av1', 'yuv420p'), ('av1-10.mkv', 'libaom-av1', 'yuv420p10le'),
    ('multi-audio.mkv', 'libx264', 'yuv420p'),
]
for name, codec, pixels in rows:
    command = [ffmpeg, '-hide_banner', '-loglevel', 'error', '-y', '-f', 'lavfi', '-i',
        'testsrc2=size=320x180:rate=24', '-f', 'lavfi', '-i', 'sine=frequency=440:sample_rate=48000']
    if name == 'multi-audio.mkv':
        command += ['-f', 'lavfi', '-i', 'sine=frequency=880:sample_rate=48000']
    command += ['-map', '0:v', '-map', '1:a']
    if name == 'multi-audio.mkv': command += ['-map', '2:a', '-metadata:s:a:0', 'language=eng', '-metadata:s:a:1', 'language=hin']
    command += ['-t', '8', '-c:v', codec, '-pix_fmt', pixels, '-threads', '2', '-c:a', 'aac', '-b:a', '96k']
    if codec == 'libx264': command += ['-preset', 'ultrafast', '-crf', '24']
    elif codec == 'libx265': command += ['-preset', 'ultrafast', '-x265-params', 'pools=1:frame-threads=1:log-level=error']
    else: command += ['-cpu-used', '8', '-crf', '40', '-row-mt', '1']
    if name.endswith('.mp4'): command += ['-movflags', '+faststart']
    command += [str(root/name)]
    subprocess.run(command, check=True)
(root/'matrix.json').write_text(json.dumps([dict(file=n, encoder=c, pixels=p) for n,c,p in rows], indent=2)+'\n')
print('Generated', len(rows), 'synthetic codec/container fixtures')
