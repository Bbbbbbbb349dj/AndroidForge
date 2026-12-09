# Android subtitle viewport correction

## Source-level causes
- Android Native timed text used a raw bottom-aligned Text without window safety or the shared style renderer.
- Compose constrained the text block to the parent height before placing it, and translated outline padding down a second time. A multiline draw could exceed its measured box; shadow bleed was not reserved.
- VLC's VideoHelper gives the subtitle SurfaceView the same LayoutParams as the resized video. Zoom/Original (and scaling the whole VLCVideoLayout for manual zoom) therefore move subtitle glyphs outside the visible viewport.
- The primary ASS surface used the entire transformed video rectangle, including negative Zoom margins. Its C compositor discarded images crossing the right/bottom edge instead of safely blending them, and didn't bound negative dirty coordinates.
- Media3 native SubtitleView reserved only temporary bottom controls, not display cutouts, visible system bars or the actual visible post-transform video rectangle. ASS video-effect output was cropped with video.
- mpv used sub-pos from saved offset without current window insets, control clearance or the renderer's OSD margins.

## Changes
- Shared visible-rectangle intersection and full-block bottom anchoring. Compose measures every line with unbounded height, includes stroke/shadow in measured height, places the complete block upward, and uses the real local viewport/window position. No font-size reduction.
- Native timed text uses that same overlay; complex/unsupported native subtitle formats retain the existing Media3 fallback. Timing/delay and track-selection paths are unchanged.
- Media3 SubtitleView receives safe local padding independent of video sizing. ASS is rendered in an independent overlay rather than burned into frames before crop/zoom.
- Primary ASS margins are intersected with the screen. Native compositing translates the full glyph block into the safe rectangle without mutating libass-owned cached images; clips partial bitmaps safely rather than dropping them; bounds dirty rectangles before writing.
- VLC uses the same libVLC decoder and native subpicture renderer, with independent video/subtitle surfaces instead of VideoHelper's shared resized LayoutParams. Only the video is zoomed. Subtitle window geometry follows the actual visible safe rectangle and control clearance.
- mpv uses the native OSD window/margin readback, window-relative subtitle margins, safe insets and independent subtitle placement; property writes remain on its serialized owner thread. ASS scaling-only override retains authored fonts/colours unless Customize ASS is selected.
- Subtitle appearance now persists bottom margin in dp and an optional vertical-position override (0 top, 100 bottom) using existing appearance storage; existing bottom offset remains available.

## Verification and boundaries
No emulator, formal tests or native playback verification was performed, per the standing handoff instruction. Compilation and signed packaging are separate evidence, not proof of visual correctness. Portrait/landscape, cutouts, font-size changes, all resize modes, embedded/external formats and each engine require device validation.

ASS/SSA/WebVTT/SRT are supported only where the selected engine/parser already supports them; this change does not invent codec support or replace parsers. Author-positioned ASS signs can require translation to stay visible. Content whose complete block is physically taller/wider than the safe screen cannot be made fully visible while simultaneously preserving its size and avoiding scrolling; no automatic shrinking is introduced.

VLC 3.6.5's Java API does not expose live per-subpicture measured bounds or arbitrary authored-ASS vertical overrides. Its native placement is retained inside the independent safe subtitle window; the new free vertical-position override is applied by Compose/mpv/primary ASS, not advertised as universal native VLC ASS placement. Full VLC dynamic font/style parity remains a limitation, not a verified claim.
