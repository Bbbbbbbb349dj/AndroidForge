# Public FFmpeg headers for the software-video JNI bridge

Source: https://github.com/FFmpeg/FFmpeg/tree/ebbe65a1fe9d2bde928c3aff7b9da609fda151df

These unmodified public headers and their local include dependencies target
libavcodec **63**, libavutil **61**, and libswscale **10**, matching the libraries
observed in `io.github.abdallahmehiz:mpv-android-lib:0.2.1` during actual API36
instrumentation. They replace the previously vendored FFmpeg 8 headers (62/60/9).
`libavutil/avconfig.h` remains the generated little-endian Android configuration.
See COPYING.LGPLv2.1 and each header's copyright/license notice.

This pins the header source, not the provenance of the upstream prebuilt binary.
No FFmpeg implementation or binary has been replaced here. The JNI loader still
checks all three ABI major versions and every used symbol before accessing public
structures; do not suppress that check to make incompatible libraries load.

When changing the mpv/FFmpeg dependency, verify every packaged ABI and rerun actual
software first-frame decoding. A successful Kotlin/NDK build alone is insufficient.
