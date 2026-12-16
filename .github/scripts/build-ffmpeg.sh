#!/usr/bin/env bash
# Builds a small static FFmpeg for arm64 Android: every demuxer, the Matroska muxer, file protocol, parsers, bsfs.
# No decoders/encoders: downloads are remuxed losslessly (stream copy).
set -euo pipefail
VER=${FFMPEG_VERSION:-n9.0.2}
NDK=${ANDROID_NDK_HOME:-${ANDROID_NDK_LATEST_HOME}}
OUT=$(pwd)/app/src/main/cpp/ffmpeg/arm64-v8a
API=26
[ -f "$OUT/lib/libavformat.a" ] && { echo "FFmpeg already built"; exit 0; }
WORK=$(mktemp -d)
curl -fsSL "https://github.com/FFmpeg/FFmpeg/archive/refs/tags/${VER}.tar.gz" | tar xz -C "$WORK"
cd "$WORK/FFmpeg-${VER}"
TC=$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin
./configure \
  --prefix="$OUT" --target-os=android --arch=aarch64 --enable-cross-compile \
  --cc="$TC/aarch64-linux-android${API}-clang" --cxx="$TC/aarch64-linux-android${API}-clang++" \
  --ar="$TC/llvm-ar" --ranlib="$TC/llvm-ranlib" --strip="$TC/llvm-strip" --nm="$TC/llvm-nm" \
  --enable-static --disable-shared --enable-pic \
  --disable-programs --disable-doc --disable-debug --disable-autodetect \
  --disable-everything --disable-avdevice --disable-avfilter --disable-swscale --disable-swresample \
  --enable-demuxers --enable-muxer=matroska --enable-protocol=file,crypto,data \
  --enable-parsers --enable-bsfs --enable-zlib \
  --extra-cflags="-O2 -fvisibility=hidden -ffunction-sections -fdata-sections"
make -j"$(nproc)"
make install
ls -la "$OUT/lib"
