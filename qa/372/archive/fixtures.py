from pathlib import Path
from zipfile import ZipFile, ZIP_STORED, ZIP_DEFLATED
import gzip,tarfile,struct,zlib,subprocess
if any(Path(".").glob("*.input")) or Path("video.mkv").exists():
 raise SystemExit("Use an empty scratch directory")
subprocess.run(["ffmpeg","-loglevel","error","-n","-f","lavfi","-i","testsrc2=size=640x360:rate=24:duration=3","-f","lavfi","-i","sine=frequency=440:duration=3","-c:v","libx264","-threads","2","-c:a","aac","video.mkv"],check=True)
subprocess.run(["zip","-q","-P","fixture","badpassword.zip","video.mkv"],check=True)
Path("badpassword.zip").rename("badpassword.input")
raw=Path("video.mkv").read_bytes()
def zipped(name,entries,method=ZIP_STORED):
 with ZipFile(name+".input","w",compression=method) as z:
  for filename,data in entries:z.writestr(filename,data)
zipped("single",[("file with spaces #.bin",raw),("file with spaces #.en.srt",b"1\n00:00:00,100 --> 00:00:02,000\nTest")],ZIP_DEFLATED)
zipped("batch",[(f"Title S01E{i:02}.mkv",raw if i==2 else raw[:2048]) for i in range(1,31)])
zipped("badambiguous",[("a",raw),("b",raw)])
zipped("badtraversal",[("../out",raw)])
zipped("badnested",[("nested",Path("single.input").read_bytes())])
zipped("badcount",[(str(i),b"") for i in range(513)])
zipped("badbomb",[("fake",bytes(2000000))],ZIP_DEFLATED)
zipped("badwrong",[("S02E02",raw)])
zipped("badhtml",[("a.mkv",b"<html>access denied")])
Path("badbroken.input").write_bytes(Path("single.input").read_bytes()[:20000])
Path("gzip.input").write_bytes(gzip.compress(raw))
with tarfile.open("tar.input","w",format=tarfile.USTAR_FORMAT) as f:f.add("video.mkv")
with tarfile.open("badlink.input","w",format=tarfile.USTAR_FORMAT) as f:
 link=tarfile.TarInfo("video.mkv");link.type=tarfile.SYMTYPE;link.linkname="/tmp/notallowed";f.addfile(link)
def pack(fmt,*a):return struct.pack("<"+fmt,*a)
def block(t,flags,data):
 b=pack("BHH",t,flags,len(data)+7)+data
 return pack("H",zlib.crc32(b)&65535)+b
name=b"episode.mkv"
Path("rar.input").write_bytes(b"Rar!\x1a\x07\0"+block(0x73,0,bytes(6))+block(0x74,0x8000,pack("IIBIIBBHI",len(raw),len(raw),3,zlib.crc32(raw),0,20,48,len(name),0o100644)+name)+raw+block(0x7b,0,b""))
def v(n):
 return bytes([n]) if n<128 else bytes([128|(n&127)])+v(n>>7)
def hdr(b):
 b=v(len(b))+b
 return pack("I",zlib.crc32(b))+b
Path("rar5.input").write_bytes(b"Rar!\x1a\x07\x01\0"+hdr(v(1)+v(0)+v(0))+hdr(v(2)+v(2)+v(len(raw))+v(4)+v(len(raw))+v(0o100644)+pack("I",zlib.crc32(raw))+v(0)+v(1)+v(len(name))+name)+raw+hdr(v(5)+v(4)+v(0)))
import ctypes as c
lib=c.CDLL("libarchive.so.13")
lib.archive_write_new.restype=lib.archive_entry_new.restype=c.c_void_p
w=c.c_void_p(lib.archive_write_new())
assert lib.archive_write_set_format_7zip(w)==0
assert lib.archive_write_open_filename(w,b"seven.input")==0
entry=c.c_void_p(lib.archive_entry_new())
lib.archive_entry_set_pathname(entry,b"video.mkv")
lib.archive_entry_set_filetype(entry,0o100000)
lib.archive_entry_set_perm(entry,0o644)
lib.archive_entry_set_size(entry,c.c_longlong(len(raw)))
assert lib.archive_write_header(w,entry)==0
assert lib.archive_write_data(w,raw,len(raw))==len(raw)
assert lib.archive_write_close(w)==0
lib.archive_write_free(w)
lib.archive_entry_free(entry)

zipped("badabsolute",[("/tmp/out",raw)])
zipped("badcrc",[("vid.mkv",raw)])
bad=bytearray(Path("badcrc.input").read_bytes())
bad[bad.index(raw)+30000]^=1
Path("badcrc.input").write_bytes(bad)
