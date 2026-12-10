# Player330 1.47 (349) — Build346 rendering correction — RUNTIME UNVERIFIED

Source baseline: Build346 v1.44 f3188e0d8cac5c6763df1436bec55564c103e63a. Version code is incremented for an in-place update from existing Player330 installations; package and signer are unchanged. No Eclipse features are included.

- Remove the complete three-interface-style system, preview/settings screen, style-only components, conditional branches, typography/spacing/navigation overrides and state. Use the retained pre-style Nuvio component bodies and unmodified theme palette/tokens. Remove only device_interface_style_v1; no preference-store clear or unrelated-setting migration.
- Media3: one measured content-frame rectangle, calculated from actual viewport and decoded display dimensions/SAR/rotation; native aspect frame FILL prevents a second fit. Remove delayed self-remeasurement and accumulating parent transforms. Native subtitle siblings remain viewport sized.
- VLC: independent video and subtitle native surfaces and decoded-size callback; no whole-layout scaling or VideoHelper orientation swapping. Video-only geometry uses actual container bounds. Native settings limitations are explicit.
- libmpv: native keepaspect/panscan/unscaled mapping, reset incompatible pan/alignment/scaling on transitions, full native surface, serialized surface-size updates and OSD geometry diagnostics. Native mpv handles SAR/rotation.
- Android Native: explicit scale-to-surface contract, measured TextureView transform and decoded SAR/rotation metadata, complete styled timed-text blocks. Unsupported subtitle operations no longer force another engine merely to hide the limitation.
- Subtitles: full multiline measurement including glyph/shadow/stroke/background padding; bottom anchoring; window-local safe insets; independent video/subtitle sizing; configurable horizontal/bottom margins, optional vertical override, supported text line spacing/alignment, existing outline/shadow/background/delay/preview. Oversized Compose text exposes scrolling with a notice rather than silently clipping or reducing its font.
- Native libass compositor bounds dirty regions and clips partial bitmaps safely without modifying libass-owned images, glyph styles, animation, timing or authored placement.
- Player advisory/title/status occupy measured regions rather than overlapping absolute positions. Existing controls, control themes, end-time AM/PM format, clean hidden-controls video and overlay-only layout remain.
- CloudStream gear opens only the extension's registered Plugin.openSettings callback with live Activity/main thread/plugin classloader and original resources/preferences. No generic-settings fallback. Disabled settings-only loads remove provider/extractor registrations; enabled providers promote to normal loading. Missing APIs/resources/errors are reported rather than claiming support.

## Limitations and verification
No runtime certification is claimed. Package/signature/assembly checks are not visual playback evidence. Device checks are still needed for all resize modes, rotations/reverse landscape, PiP, adaptive size changes and supported embedded/external/addon text/bitmap formats.

VLC 3.6.5 exposes no live font/style/arbitrary ASS-position API; those controls are not offered as working live overrides. Native subtitle font size is initialized explicitly; safe-window geometry and subtitle delay use the native engine. ASS/SSA authored styling remains native. Bitmap subtitles retain engine composition; burned-in subtitles remain video pixels and cannot be moved.

Android MediaPlayer does not expose rich embedded/secondary subtitle composition or native subtitle delay; unsupported actions report a limitation without changing engine. Complex subtitles remain available using a manually selected compatible engine. No universal compatibility with every CloudStream host-private class/resource can be promised; native callback errors report actual causes.

Encoded black borders are media content, not a renderer defect; resize geometry does not detect or remove them automatically. No font/video shrinking, permanent subtitle bars, source reload or download-engine replacement is used as a rendering workaround.
