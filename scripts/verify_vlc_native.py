"""Check native ELF PT_LOAD alignment for Android's 16 KiB page-size requirement.

This checks ELF load segments, not ZIP alignment or whether a decoder works.
"""
import argparse
from pathlib import Path
import struct
import zipfile


def verify_elf(data, name):
    def invalid(reason):
        raise ValueError(f'{name}: {reason}')
    if len(data) < 16 or data[:4] != b'\x7fELF':
        invalid('not an ELF file')
    if data[5] not in (1, 2):
        invalid('unknown byte order')
    order = '<' if data[5] == 1 else '>'
    if data[4] == 2:
        if len(data) < 64:
            invalid('truncated ELF64 header')
        offset = struct.unpack_from(order + 'Q', data, 32)[0]
        size, count = struct.unpack_from(order + 'HH', data, 54)
        header_size, align_offset, value_type = 56, 48, 'Q'
    elif data[4] == 1:
        if len(data) < 52:
            invalid('truncated ELF32 header')
        offset = struct.unpack_from(order + 'I', data, 28)[0]
        size, count = struct.unpack_from(order + 'HH', data, 42)
        header_size, align_offset, value_type = 32, 28, 'I'
    else:
        invalid('unknown ELF class')
    if size < header_size or count == 0 or offset + size * count > len(data):
        invalid('invalid/truncated program header table')
    loads = 0
    for index in range(count):
        start = offset + size * index
        if struct.unpack_from(order + 'I', data, start)[0] != 1:
            continue
        loads += 1
        alignment = struct.unpack_from(order + value_type, data, start + align_offset)[0]
        if alignment < 16384 or alignment & (alignment - 1):
            invalid('PT_LOAD alignment is not a power of two >= 16384')
        if data[4] == 2:
            file_offset, virtual_address = struct.unpack_from(order + 'QQ', data, start + 8)
        else:
            file_offset, virtual_address = struct.unpack_from(order + 'II', data, start + 4)
        if file_offset % 16384 != virtual_address % 16384:
            invalid('PT_LOAD file offset and virtual address are not 16KiB congruent')
    if not loads:
        invalid('no PT_LOAD segments')


def verify_apk(apk, forbid_retired_engines=False):
    """Validate every ARM64 library, with optional current-contract VLC exclusion.

    The legacy module name is retained for historical packaging-script imports.
    This verifies ELF alignment, not decoder performance or Android installation.
    """
    with zipfile.ZipFile(apk) as archive:
        names = [name for name in archive.namelist()
                 if name.startswith('lib/arm64-v8a/') and name.endswith('.so')]
        if not names:
            raise ValueError('No ARM64 native libraries found')
        if forbid_retired_engines:
            retired = [name for name in names if 'vlc' in Path(name).name.lower()]
            if retired:
                raise ValueError('Removed VLC engine bundled in APK: ' + ', '.join(retired))
        for name in names:
            verify_elf(archive.read(name), name)
        return len(names)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('apk', type=Path)
    parser.add_argument('--forbid-retired-engines', action='store_true')
    args = parser.parse_args()
    count = verify_apk(args.apk, forbid_retired_engines=args.forbid_retired_engines)
    print(f'{count} ARM64 native libraries have >=16KiB PT_LOAD alignment')
