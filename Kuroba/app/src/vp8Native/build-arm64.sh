#!/usr/bin/env bash
set -euo pipefail

if [[ $# != 3 ]]; then
    echo "Usage: bash $0 <libvpx-1.16.0.tar.gz> <Android NDK 28.2.13676358> <output directory>" >&2
    exit 2
fi

archive=$(realpath "$1")
ndk=$(realpath "$2")
mkdir -p "$3"
output=$(realpath "$3")
script_dir=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)

echo "7a479a3c66b9f5d5542a4c6a1b7d3768a983b1e5c14c60a9396edc9b649e015c  $archive" | sha256sum --check
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
tar -xzf "$archive" -C "$work"
source_dir="$work/libvpx-1.16.0"
toolchain="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
compiler="$toolchain/aarch64-linux-android23-clang"

mkdir "$work/build"
cd "$work/build"
CC="$compiler" CXX="$compiler++" AS="$compiler" LD="$compiler" \
    AR="$toolchain/llvm-ar" STRIP="$toolchain/llvm-strip" \
    "$source_dir/configure" --target=arm64-android-gcc --enable-pic \
    --disable-vp8-encoder --disable-vp9 --disable-examples --disable-tools \
    --disable-docs --disable-unit-tests --disable-webm-io --disable-libyuv --size-limit=8192x8192
make -j "${VP8_BUILD_JOBS:-4}" libvpx.a

mkdir -p "$output/jniLibs/arm64-v8a" "$output/assets/licenses/libvpx"
"$compiler" -std=c11 -O3 -shared -fvisibility=hidden -Wall -Wextra -Wno-unused-parameter \
    -Wl,--exclude-libs,ALL -Wl,--no-undefined -Wl,-z,max-page-size=16384 \
    -I "$source_dir" "$script_dir/kuroba_vp8.c" libvpx.a -landroid -lm \
    -o "$output/jniLibs/arm64-v8a/libkuroba_vp8.so"
cp "$source_dir/LICENSE" "$source_dir/PATENTS" "$output/assets/licenses/libvpx/"
