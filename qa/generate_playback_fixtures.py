#!/usr/bin/env python3
"""Generate legal synthetic playback fixtures; never downloads media or bundles FFmpeg.

Pass a local FFmpeg executable with libx264/AAC. Outputs belong outside Git (default
.cache/playback-fixtures). Large MKV uses EBML Void + sparse storage, not 5GB of data.
This is test tooling, NOT the Android app's conversion fallback.
"""
import argparse
import hashlib
import json
from pathlib import Path
import shutil
import subprocess

SEGMENT = 0x18538067
SEEK_HEAD = 0x114D9B74
SEEK = 0x4DBB
SEEK_ID = 0x53AB
SEEK_POSITION = 0x53AC
CUES = 0x1C53BB6B
VOID = 0xEC


def vint(data, offset, keep_marker=False):
    if offset >= len(data) or not data[offset]:
        raise ValueError('Invalid or truncated EBML variable integer')
    width = 1
    marker = 0x80
    while not data[offset] & marker:
        width += 1
        marker >>= 1
    if offset + width > len(data):
        raise ValueError('Truncated EBML variable integer')
    raw = int.from_bytes(data[offset:offset + width], 'big')
    return (raw if keep_marker else raw & ((1 << (7 * width)) - 1)), width


def children(data, start, end):
    offset = start
    while offset < end:
        identifier, id_width = vint(data, offset, True)
        size, size_width = vint(data, offset + id_width)
        payload = offset + id_width + size_width
        stop = payload + size
        if stop > end:
            raise ValueError('EBML element exceeds parent')
        yield identifier, offset, payload, stop, size_width
        offset = stop


def size_vint(size, width=None):
    if size < 0 or size >= (1 << 56) - 1:
        raise ValueError('Negative or overflowing EBML size')
    if width is None:
        width = next(i for i in range(1, 9) if size < (1 << (7 * i)) - 1)
    if size >= (1 << (7 * width)) - 1:
        raise ValueError('EBML size overflow')
    return ((1 << (7 * width)) | size).to_bytes(width, 'big')


def element(identifier, payload):
    name = identifier.to_bytes((identifier.bit_length() + 7) // 8, 'big')
    return name + size_vint(len(payload)) + payload


def void_header(total_bytes):
    for width in range(1, 9):
        payload_size = total_bytes - 1 - width
        if 0 <= payload_size < (1 << (7 * width)) - 1:
            return b'\xec' + size_vint(payload_size, width)
    raise ValueError('Cannot represent requested Void extent')


def sparse_tail_mkv(source, destination, minimum_size=5_000_000_000, tail_bytes=61_440):
    data = source.read_bytes()  # Input is the small, generated 3-second sample only.
    top = list(children(data, 0, len(data)))
    _, segment_start, segment_payload, segment_end, segment_size_width = next(x for x in top if x[0] == SEGMENT)
    parts = list(children(data, segment_payload, segment_end))
    cues = next(x for x in parts if x[0] == CUES)
    seek_head = next(x for x in parts if x[0] == SEEK_HEAD)
    cues_start = cues[1]
    # Rebuild existing SeekHead in its original reserved slot. No media/cluster offset moves.
    head_index = parts.index(seek_head)
    head_slot_end = seek_head[3]
    if head_index + 1 < len(parts) and parts[head_index + 1][0] == VOID:
        head_slot_end = parts[head_index + 1][3]
    padding = max(minimum_size - len(data), 16)
    new_cues_offset = cues_start + padding
    entries = []
    for kind, _, payload, stop, _ in children(data, seek_head[2], seek_head[3]):
        if kind in (0xBF, VOID):
            # Old CRC covers the old offsets; omit the optional CRC when rebuilding.
            continue
        if kind != SEEK:
            raise ValueError('Unexpected SeekHead child')
        fields = list(children(data, payload, stop))
        target = next(x for x in fields if x[0] == SEEK_ID)
        position = next(x for x in fields if x[0] == SEEK_POSITION)
        target_id = int.from_bytes(data[target[2]:target[3]], 'big')
        old_position = int.from_bytes(data[position[2]:position[3]], 'big')
        moved_position = old_position + padding if old_position >= cues_start - segment_payload else old_position
        # Eight bytes avoid 32-bit truncation and fit large tail positions without changing clusters.
        entries.append(element(SEEK, element(SEEK_ID, data[target[2]:target[3]]) + element(SEEK_POSITION, moved_position.to_bytes(8, 'big'))))
    new_head = element(SEEK_HEAD, b''.join(entries))
    remainder = head_slot_end - seek_head[1] - len(new_head)
    if remainder < 2:
        raise ValueError('FFmpeg SeekHead reserve too small; fixture was not modified')
    prefix = bytearray(data[:cues_start])
    prefix[seek_head[1]:head_slot_end] = new_head + void_header(remainder) + bytes(remainder - len(void_header(remainder)))
    trailer = data[cues_start:]
    trailing_padding = max(0, tail_bytes - len(trailer))
    if trailing_padding == 1:
        trailing_padding = 2
    total_size = len(data) + padding + trailing_padding
    segment_size_offset = segment_payload - segment_size_width
    prefix[segment_size_offset:segment_payload] = size_vint(total_size - segment_payload, segment_size_width)
    with destination.open('wb') as output:
        output.write(prefix)
        output.write(void_header(padding))
        output.seek(new_cues_offset)
        output.write(trailer)
        if trailing_padding:
            output.write(void_header(trailing_padding))
            output.truncate(total_size)  # Remaining Void payload is a filesystem hole.
    return {'file': destination.name, 'size_bytes': total_size, 'cues_offset': new_cues_offset,
            'cues_range_bytes': total_size - new_cues_offset,
            'allocated_bytes': destination.stat().st_blocks * 512,
            'segment_payload_offset': segment_payload}


def frame_hash(ffmpeg, path):
    result = subprocess.run([ffmpeg, '-v', 'error', '-ss', '1', '-i', str(path), '-map', '0:v:0',
                             '-frames:v', '1', '-an', '-f', 'md5', '-'], check=True, capture_output=True, text=True)
    return result.stdout.strip()


def staged_media_offsets(mp4, mkv):
    data = mp4.read_bytes()
    position = 0
    mp4_pause = None
    while position + 8 <= len(data):
        size = int.from_bytes(data[position:position + 4], 'big')
        header = 8
        if size == 1:
            size = int.from_bytes(data[position + 8:position + 16], 'big')
            header = 16
        if data[position + 4:position + 8] == b'mdat':
            mp4_pause = position + header + 16
            break
        if size < header:
            break
        position += size
    data = mkv.read_bytes()
    segment = next(x for x in children(data, 0, len(data)) if x[0] == SEGMENT)
    cluster = next(x for x in children(data, segment[2], segment[3]) if x[0] == 0x1F43B675)
    if mp4_pause is None:
        raise ValueError('No MP4 media atom for staged fixture')
    return {'mp4_pause_at_byte': mp4_pause, 'mkv_pause_at_byte': cluster[2] + 8}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--ffmpeg', default=shutil.which('ffmpeg'))
    parser.add_argument('--output', type=Path, default=Path('.cache/playback-fixtures'))
    parser.add_argument('--large-size', type=int, default=5_000_000_000)
    args = parser.parse_args()
    if not args.ffmpeg:
        try:
            import imageio_ffmpeg
            args.ffmpeg = imageio_ffmpeg.get_ffmpeg_exe()
        except ImportError:
            parser.error('--ffmpeg is required; alternatively install imageio-ffmpeg==0.8.2')
    args.output.mkdir(parents=True, exist_ok=True)
    def run(*flags):
        subprocess.run([args.ffmpeg, '-hide_banner', '-loglevel', 'error', '-y', *map(str, flags)], check=True)
    fast = args.output / 'compatible-faststart.mp4'
    run('-f', 'lavfi', '-i', 'testsrc2=size=1920x1080:rate=24', '-f', 'lavfi', '-i', 'sine=frequency=440:sample_rate=48000',
        '-t', '3', '-c:v', 'libx264', '-preset', 'ultrafast', '-crf', '32', '-pix_fmt', 'yuv420p', '-g', '24',
        '-c:a', 'aac', '-b:a', '96k', '-movflags', '+faststart', fast)
    tail_mp4 = args.output / 'compatible-tail-moov.mp4'
    run('-i', fast, '-c', 'copy', tail_mp4)
    run('-i', fast, '-c', 'copy', '-movflags', '+frag_keyframe+empty_moov', args.output / 'compatible-fragmented.mp4')
    mkv = args.output / 'compatible-tail-cues.mkv'
    run('-i', fast, '-c', 'copy', mkv)
    large = args.output / 'large-tail-cues.mkv'
    large_info = sparse_tail_mkv(mkv, large, args.large_size)
    run('-i', fast, '-c', 'copy', '-hls_time', '1', '-hls_list_size', '0',
        '-hls_segment_filename', args.output / 'segment-%03d.ts', args.output / 'media.m3u8')
    hashes = {p.name: frame_hash(args.ffmpeg, p) for p in (fast, tail_mp4, mkv, large)}
    if len(set(hashes.values())) != 1:
        raise SystemExit(f'Fixture seek integrity failed: {hashes}')
    manifest = {'generator': 'synthetic FFmpeg testsrc2 + sine; no third-party media',
                'ffmpeg_version': subprocess.run([args.ffmpeg, '-version'], check=True, capture_output=True, text=True).stdout.splitlines()[0],
                'large_mkv': large_info, 'staged_media': staged_media_offsets(fast, mkv), 'frame_at_1_second_hashes': hashes,
                'files': {p.name: {'size_bytes': p.stat().st_size, 'sha256': hashlib.sha256(p.read_bytes()).hexdigest()}
                          for p in args.output.iterdir() if p.is_file() and p != large and p.suffix != '.json'}}
    (args.output / 'fixtures.json').write_text(json.dumps(manifest, indent=2) + '\n')
    print(json.dumps(manifest, indent=2))


if __name__ == '__main__':
    main()
