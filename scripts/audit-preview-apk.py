#!/usr/bin/env python3
"""Inspect the archive and require a complete ARM64-only standalone preview."""
import argparse
import collections
import hashlib
import pathlib
import zipfile

def inspect(path):
    print(f"APK: {path.name} ({path.stat().st_size:,} bytes)")
    with path.open("rb") as stream:
        print("SHA256:", hashlib.file_digest(stream, "sha256").hexdigest())
    with zipfile.ZipFile(path) as archive:
        bad = archive.testzip()
        if bad:
            raise ValueError(f"CRC failure: {bad}")
        names = archive.namelist()
        if len(names) != len(set(names)):
            raise ValueError("Duplicate ZIP entries")
        if "AndroidManifest.xml" not in names or "classes.dex" not in names:
            raise ValueError("Missing manifest or main DEX")
        compressed = collections.Counter()
        arm64 = set()
        for info in archive.infolist():
            parts = info.filename.split("/")
            if len(parts) == 3 and parts[0] == "lib" and not info.is_dir():
                compressed[parts[1]] += info.compress_size
                if parts[1] == "arm64-v8a":
                    arm64.add(parts[2])
                    with archive.open(info) as lib:
                        header = lib.read(20)
                    if header[:4] != b"\x7fELF" or header[4:6] != b"\x02\x01" or int.from_bytes(header[18:20], "little") != 183:
                        raise ValueError(f"Not a little-endian AArch64 ELF: {info.filename}")
        print("Native ABI compressed bytes:", dict(compressed))
        print("ARM64 libraries:", ", ".join(sorted(arm64)))
        print("Largest entries (compressed bytes):")
        for info in sorted(archive.infolist(), key=lambda x: x.compress_size, reverse=True)[:20]:
            print(f" {info.compress_size:12,} {info.filename}")
        return set(compressed), arm64

parser = argparse.ArgumentParser()
parser.add_argument("apk", type=pathlib.Path)
parser.add_argument("--original", type=pathlib.Path)
parser.add_argument("--require-arm64", action="store_true")
args = parser.parse_args()
abis, libraries = inspect(args.apk)
if args.require_arm64:
    if abis != {"arm64-v8a"} or not libraries:
        raise ValueError(f"Expected only ARM64, got {abis}")
    if args.original and args.original.is_file():
        print("Original artifact comparison:")
        _, original_libraries = inspect(args.original)
        missing = original_libraries - libraries
        if missing:
            raise ValueError(f"ARM64 native libraries removed: {sorted(missing)}")
        print("All original ARM64 native libraries retained.")
        print(f"APK size savings: {args.original.stat().st_size - args.apk.stat().st_size:,} bytes")
