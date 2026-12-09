# Build343 — playback frame-drop follow-up (no tests requested)

User observation: build342 now plays the downloaded HEVC Main10/AAC 5.1 episode,
but drops frames/lags compared with VLC. Actual phone decoder/effects telemetry
has not been supplied. Smooth playback on that phone is not yet established.

## Playback changes

- The bundled software renderer previously advertised full support merely because
  HEVC was Main10, including when extension priority placed it before MediaCodec.
  It now consults the shared MediaCodec selector and checks actual hardware format
  support (codec profile/level, resolution, frame rate). If hardware supports the
  format, the CPU renderer does not advertise HANDLED ahead of it. An actual
  forced software recovery still overrides this decision, retaining the startup fix.
- Intentional no-effects sessions (decoder recovery, tunneling, and the new
  performance-direct mode) are excluded from shader-setting reconciliation. The
  old reconciliation could see enabled saved effects versus an intentionally empty
  pipeline and repeatedly rebuild the player on each new player instance.
- Following observed sustained frame drops (at least 12 drops, at least one second
  observation, at least 15% of the nominal frame budget), an active effects pipeline
  can be disabled once per source. Rebuild direct video output and use ASS subtitle
  overlay rather than video effects; preserve media position, audio selection and
  subtitle selection. Do not change global settings, encoded resolution, language,
  source, decoder recovery count or existing files. This does not claim to make an
  unsupported CPU-only codec real-time or to guarantee physical hardware behavior.
- Decoder recovery also uses subtitle overlay instead of retaining an expensive
  ASS video-effect path. Existing bounded AAC/stereo sink recovery remains intact.

## Preservation / validation limits

No VLC integration, timeout increase, download engine edit, download/history reset,
network probe requirement, preview, emulator or screen capture. Runtime and host
regressions are not executed, in accordance with the standing user instruction.
The signed build-only workflow compiles/packages and retains the pinned Player330
signer and package. Build success alone is not proof of smooth playback.
