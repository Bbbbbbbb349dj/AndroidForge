#!/usr/bin/env bash
# Build independent CLI tools; never replace the MPV-linked avcodec ABI.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
NDK="${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-}}"
: "${NDK:?Set ANDROID_NDK_HOME to an installed Android NDK}"
TC="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"
CC="$TC/aarch64-linux-android24-clang"
CXX="$TC/aarch64-linux-android24-clang++"
WORK="${FUSION_NATIVE_WORK:-$(mktemp -d)}"
mkdir -p "$WORK"
WORK="$(cd "$WORK" && pwd)"
PREFIX="$WORK/prefix"
X264_REV=b35605ace3ddf7c1a5d67a2eb553f034aef41d55
FFMPEG_TAG=n8.1.3
JOBS="${FUSION_JOBS:-2}"
git clone --filter=blob:none https://github.com/mirror/x264.git "$WORK/x264"
git -C "$WORK/x264" checkout --detach "$X264_REV"
(
 cd "$WORK/x264"
 CC="$CC" CXX="$CXX" AR="$TC/llvm-ar" RANLIB="$TC/llvm-ranlib" STRIP="$TC/llvm-strip" ./configure --host=aarch64-linux-android --prefix="$PREFIX" --enable-static --enable-pic --disable-cli --disable-opencl
 make -j"$JOBS" && make install
)
git clone --depth 1 --branch "$FFMPEG_TAG" https://github.com/FFmpeg/FFmpeg.git "$WORK/ffmpeg"
(
 cd "$WORK/ffmpeg"
 PKG_CONFIG_PATH="$PREFIX/lib/pkgconfig" PKG_CONFIG_LIBDIR="$PREFIX/lib/pkgconfig" ./configure \
   --target-os=android --arch=aarch64 --enable-cross-compile --cc="$CC" --cxx="$CXX" \
   --ar="$TC/llvm-ar" --ranlib="$TC/llvm-ranlib" --nm="$TC/llvm-nm" --strip="$TC/llvm-strip" \
   --enable-gpl --enable-libx264 --enable-pic --enable-static --disable-shared \
   --disable-autodetect --disable-network --disable-doc --disable-debug --disable-ffplay \
   --disable-avdevice --enable-small --pkg-config-flags=--static \
   --extra-cflags="-I$PREFIX/include -fPIE" --extra-ldflags="-L$PREFIX/lib -pie -Wl,-z,max-page-size=16384"
 make -j"$JOBS" ffmpeg ffprobe
)
OUT="$ROOT/androidApp/src/main/jniLibs/arm64-v8a"
mkdir -p "$OUT" "$ROOT/docs/fusion3"
for name in ffmpeg ffprobe; do
 install -m755 "$WORK/ffmpeg/$name" "$OUT/libfusion_${name}.so"
 "$TC/llvm-readelf" -h -l "$OUT/libfusion_${name}.so" > "$ROOT/docs/fusion3/$name-elf.txt"
done
{
 git -C "$WORK/ffmpeg" rev-parse HEAD
 git -C "$WORK/x264" rev-parse HEAD
 sha256sum "$OUT"/libfusion_*.so
} > "$ROOT/docs/fusion3/native-build.txt"
# Exact corresponding source and configuration for distribution alongside binaries.
mkdir -p "$ROOT/native-source-output"
git -C "$WORK/ffmpeg" archive --format=tar.gz --prefix=ffmpeg/ HEAD > "$ROOT/native-source-output/ffmpeg-source.tar.gz"
git -C "$WORK/x264" archive --format=tar.gz --prefix=x264/ HEAD > "$ROOT/native-source-output/x264-source.tar.gz"
cp "$WORK/ffmpeg/ffbuild/config.log" "$ROOT/native-source-output/ffmpeg-config.log"
cp "$WORK/ffmpeg/ffbuild/config.mak" "$ROOT/native-source-output/ffmpeg-config.mak"
cp "$0" "$ROOT/native-source-output/build-fusion-ffmpeg.sh"
