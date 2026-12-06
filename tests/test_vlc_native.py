import struct
import sys
import unittest
import tempfile
import zipfile
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "scripts"))
from verify_vlc_native import verify_elf, verify_apk


class VlcElfTest(unittest.TestCase):
    def elf(self, alignment):
        data = bytearray(128)
        data[:6] = b"\x7fELF\x02\x01"
        struct.pack_into("<Q", data, 32, 64)
        struct.pack_into("<HH", data, 54, 56, 1)
        struct.pack_into("<I", data, 64, 1)
        struct.pack_into("<Q", data, 112, alignment)
        return data

    def test_accepts_16k_and_larger(self):
        for alignment in (16384, 65536):
            verify_elf(self.elf(alignment), "libvlc.so")

    def test_rejects_truncated_or_incongruent_load_segments(self):
        for length in (0, 16, 63, 119):
            with self.subTest(length=length), self.assertRaises(ValueError):
                verify_elf(self.elf(16384)[:length], "libvlc.so")
        data = self.elf(16384)
        struct.pack_into("<Q", data, 72, 4096)
        with self.assertRaises(ValueError):
            verify_elf(data, "libvlc.so")

    def test_rejects_4k_or_non_elf(self):
        for data in (self.elf(4096), bytes(128)):
            with self.assertRaises(ValueError):
                verify_elf(data, "libvlc.so")


    def test_apk_checks_arm64_libraries_and_can_reject_retired_engine(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "fixture.apk"
            with zipfile.ZipFile(path, "w") as archive:
                archive.writestr("lib/arm64-v8a/libdecoder.so", self.elf(16384))
            self.assertEqual(1, verify_apk(path, forbid_retired_engines=True))
            with zipfile.ZipFile(path, "a") as archive:
                archive.writestr("lib/arm64-v8a/libvlc.so", self.elf(16384))
            with self.assertRaisesRegex(ValueError, "Removed VLC"):
                verify_apk(path, forbid_retired_engines=True)

    def test_apk_rejects_bad_alignment_and_missing_arm64(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "fixture.apk"
            with zipfile.ZipFile(path, "w") as archive:
                archive.writestr("lib/arm64-v8a/libdecoder.so", self.elf(4096))
            with self.assertRaises(ValueError):
                verify_apk(path)
            with zipfile.ZipFile(path, "w") as archive:
                archive.writestr("lib/x86_64/libdecoder.so", self.elf(16384))
            with self.assertRaisesRegex(ValueError, "No ARM64"):
                verify_apk(path)
