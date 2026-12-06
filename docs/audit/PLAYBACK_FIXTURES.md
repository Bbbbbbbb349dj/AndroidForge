# Controlled playback fixtures — executed evidence and limits

These are synthetic `testsrc2` + sine H264/AAC files, not provider/copyrighted media.
Generators/server/tests are tracked; media files, compiler tools and native FFmpeg
are **not** shipped in the app or Git. The test-tool FFmpeg is not an implementation
of the required Android conversion fallback.

## Reproduction

Supply a local FFmpeg with libx264/AAC:

```
python3 qa/generate_playback_fixtures.py --ffmpeg /path/to/ffmpeg
python3 -m unittest discover -s qa -p 'test_*.py' -v
python3 qa/media_fixture_server.py --root .cache/playback-fixtures --host 0.0.0.0 --port 8088
```

Files: compatible1080p fast-start MP4, tail-moov MP4, fragmented MP4, MKV, HLS/TS
and a sparse large MKV. The generated manifest records the actual FFmpeg version,
small-file SHA256 hashes, sizes and decoding checks. To regenerate exact same bits
use the same FFmpeg build; Matroska muxer identifiers can differ between runs.

The large MKV is **5,000,061,372 bytes**, with Cues at **4,999,999,932**, leaving an
exact **61,440-byte** tail. Allocated storage was **2,572,288 bytes**. The generator
inserts an EBML Void extent before existing Cues, rebuilds the SeekHead with Long-
sized positions inside its original reserved header slot, drops its now-obsolete
optional CRC, adjusts Segment size and leaves media cluster offsets unchanged.
Initial generator execution rejected FFmpeg's CRC SeekHead child rather than
silently corrupting it; optional-CRC rebuilding was fixed and generation rerun.
FFmpeg decoded the frame at1s after seeking in MP4, tail-moov MP4, normal MKV and
large sparse MKV to the identical MD5 `6b6362ec7b53314b3d9ab40dbb1e6acc`.
This is evidence for that fixture/seek only, not every seek point or Android engine.

## HTTP scenarios

- `/media/large-tail-cues.mkv?tail_delay_ms=17000`: initial bytes normal, tail
  request delayed17s; supports exact64-bit206/Content-Range/416.
- `/html200`:6617-byte HTML404 document mislabeled video/mp4 with HTTP200.
- `/json200`, `/empty200`, `/http/404`, `/http/429?retry_after=15`, `/http/503`.
- `?ignore_range=1`, `?wrong_range=1`, `?truncate=1`, `?wrong_mime=1`.
- `?header_delay_ms=500`, `?body_delay_ms=500`, `?bytes_per_second=65536`.
- `?version=1/2` changes ETag; If-Match412/If-Range200 follow resource changes.
- `/trace`: bounded sanitized server timings/byte positions, no query/header values.

Do not point a phone to `localhost` on a different machine. Use a reachable test
host/LAN URL or the environment's preview URL; no provider credentials are needed.

## Actual transport measurement (not Android performance)

Executed:

```
python3 qa/measure_fixture_transport.py --samples 3 --tail-delay-ms 17000 \
  --output docs/audit/playback-fixture-transport.json
```

| Controlled request | Median header TTFB | Median body-after-header | Median total | p95/max total |
|---|---:|---:|---:|---:|
| Initial MP4 65,536bytes |1.444ms|0.232ms|1.646ms|1.701ms|
| MKV tail 61,440bytes |17,001.383ms|0.425ms|17,001.747ms|17,001.945ms|

Three samples/scenario; nearest-rank p95 equals the maximum at this small sample
count. The tail delay was deliberately injected. It demonstrates why a high body
rate cannot describe index-request latency. It is **not** evidence of an app speedup,
first-frame timing, decoder improvement, device compatibility, or before/after
comparison. Those mandatory measurements remain unperformed.
