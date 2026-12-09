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
    ('hevc10-aac51-multi.mkv', 'libx265', 'yuv420p10le'),
]
for name, codec, pixels in rows:
    matching_episode = name == 'hevc10-aac51-multi.mkv'
    multi_audio = name in ('multi-audio.mkv', 'hevc10-aac51-multi.mkv')
    video_source = 'testsrc2=size=1920x1080:rate=24000/1001' if matching_episode else 'testsrc2=size=320x180:rate=24'
    def audio_source(frequency):
        if not matching_episode:
            return f'sine=frequency={frequency}:sample_rate=48000'
        # Six real, low-level tone channels, not duplicated stereo or silent placeholders.
        tones = '|'.join(f'0.04*sin(2*PI*{frequency + channel * 55}*t)' for channel in range(6))
        return f'aevalsrc={tones}:s=48000:c=5.1'
    command = [ffmpeg, '-hide_banner', '-loglevel', 'error', '-y', '-f', 'lavfi', '-i',
        video_source, '-f', 'lavfi', '-i', audio_source(440)]
    if multi_audio:
        command += ['-f', 'lavfi', '-i', audio_source(880)]
    command += ['-map', '0:v', '-map', '1:a']
    if multi_audio: command += ['-map', '2:a', '-metadata:s:a:0', 'language=eng', '-metadata:s:a:1', 'language=hin']
    command += ['-t', '8', '-c:v', codec, '-pix_fmt', pixels, '-threads', '2', '-c:a', 'aac', '-b:a', '384k' if matching_episode else '96k']
    if codec == 'libx264': command += ['-preset', 'ultrafast', '-crf', '24']
    elif codec == 'libx265': command += ['-preset', 'ultrafast', '-x265-params', 'pools=1:frame-threads=1:log-level=error']
    else: command += ['-cpu-used', '8', '-crf', '40', '-row-mt', '1']
    if name.endswith('.mp4'): command += ['-movflags', '+faststart']
    command += [str(root/name)]
    subprocess.run(command, check=True)
(root/'matrix.json').write_text(json.dumps([dict(file=n, encoder=c, pixels=p, multiAudio=n in ('multi-audio.mkv', 'hevc10-aac51-multi.mkv'),
    matchingEpisode=n == 'hevc10-aac51-multi.mkv') for n,c,p in rows], indent=2)+'\n')
print('Generated', len(rows), 'synthetic codec/container fixtures')
