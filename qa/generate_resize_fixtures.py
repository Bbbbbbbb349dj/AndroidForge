#!/usr/bin/env python3
"""Synthetic 60s H264/AAC/tx3g resize matrix; no external media or user data."""
import argparse
import json
import shutil
import subprocess
from pathlib import Path


def generate(ffmpeg, output):
    output.mkdir(parents=True, exist_ok=True)
    subtitle = output / 'resize-subtitles.srt'
    subtitle.write_text('1\n00:00:00,000 --> 00:01:00,000\nResize track continuity fixture\n')
    rows = []
    for name, width, height, bars in [('16x9', 640, 360, False), ('21x9', 840, 360, False),
                                     ('4x3', 480, 360, False), ('encoded-bars', 640, 360, True)]:
        path = output / f'resize-{name}.mp4'
        source = f'testsrc2=size={width}x{height}:rate=24'
        if bars:
            source += ',drawbox=x=0:y=0:w=iw:h=48:color=black:t=fill,drawbox=x=0:y=ih-48:w=iw:h=48:color=black:t=fill'
        subprocess.run([ffmpeg, '-hide_banner', '-loglevel', 'error', '-y',
                        '-f', 'lavfi', '-i', source,
                        '-f', 'lavfi', '-i', 'sine=frequency=440:sample_rate=48000',
                        '-f', 'lavfi', '-i', 'sine=frequency=880:sample_rate=48000', '-i', str(subtitle),
                        '-map', '0:v', '-map', '1:a', '-map', '2:a', '-map', '3:s',
                        '-t', '60', '-c:v', 'libx264', '-preset', 'ultrafast', '-crf', '32', '-pix_fmt', 'yuv420p',
                        '-g', '24', '-c:a', 'aac', '-b:a', '64k', '-c:s', 'mov_text',
                        '-metadata:s:a:0', 'language=eng', '-metadata:s:a:1', 'language=hin',
                        '-metadata:s:s:0', 'language=eng', '-movflags', '+faststart', str(path)], check=True)
        rows.append(dict(file=path.name, width=width, height=height, encoded_bars=bars, duration_seconds=60))
    (output / 'resize-fixtures.json').write_text(json.dumps(rows, indent=2) + '\n')
    return rows


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output', type=Path, default=Path('.cache/playback-fixtures'))
    parser.add_argument('--ffmpeg', default=shutil.which('ffmpeg'))
    args = parser.parse_args()
    if not args.ffmpeg:
        import imageio_ffmpeg
        args.ffmpeg = imageio_ffmpeg.get_ffmpeg_exe()
    print(json.dumps(generate(args.ffmpeg, args.output), indent=2))


if __name__ == '__main__':
    main()
