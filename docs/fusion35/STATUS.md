# v1.35 feedback fixes
- Opaque menu content surface, hide regular playback controls while menus open. No playback-wide gradient.
- Document-provider content:// playback explicitly uses Media3. Local seek-preview warm-up disabled to reduce concurrent native extraction. This is a targeted mitigation; crash stack trace remains necessary to establish the local-file crash root cause.
- Dedicated GPU-next post-color-management shader, with adjustable brightness, contrast, saturation, gamma and same-frame split preview. Original left half bypasses the grade; visible divider is drawn by the shader. Does not imply native HDR support, AI enhancement or successful pixel rendering merely because native properties were accepted. HDR/unknown transfer bypasses custom grade unless SDR output correction is accepted. Native equalizer fallback if shader is not supported.
- Device playback, shader execution, local URI behavior and crash regression remain unverified until tested on a physical phone.
