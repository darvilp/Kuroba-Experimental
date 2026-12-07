#!/usr/bin/env bash
set -euo pipefail

if [[ $# != 3 ]]; then
    echo "Usage: bash $0 <libvpx-1.16.0.tar.gz> <Android NDK 28.2.13676358> <output directory>" >&2
    exit 2
fi

if ! command -v nasm >/dev/null; then
    echo "Install NASM to build libvpx for x86 and x86-64." >&2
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

build_abi() (
    abi=$1
    target=$2
    compiler="$toolchain/$3-clang"
    assembler=${4:-$compiler}
    mkdir "$work/$abi"
    cd "$work/$abi"
    CC="$compiler" CXX="$compiler++" AS="$assembler" LD="$compiler" \
        AR="$toolchain/llvm-ar" STRIP="$toolchain/llvm-strip" \
        "$source_dir/configure" --target="$target" --enable-pic \
        --disable-vp8-encoder --disable-vp9 --disable-examples --disable-tools \
        --disable-docs --disable-unit-tests --disable-webm-io --disable-libyuv --size-limit=8192x8192
    make -j "${VP8_BUILD_JOBS:-4}" libvpx.a
    mkdir -p "$output/jniLibs/$abi"
    library="$output/jniLibs/$abi/libkuroba_vp8.so"
    "$compiler" -std=c11 -O3 -shared -fvisibility=hidden -Wall -Wextra -Wno-unused-parameter \
        -Wl,--exclude-libs,ALL -Wl,--no-undefined -Wl,-z,max-page-size=16384 \
        -I "$source_dir" "$script_dir/kuroba_vp8.c" libvpx.a -landroid -lm \
        -o "$library"
    "$toolchain/llvm-strip" --strip-unneeded "$library"
)

build_abi arm64-v8a arm64-android-gcc aarch64-linux-android23
build_abi armeabi-v7a armv7-android-gcc armv7a-linux-androideabi23
build_abi x86 x86-android-gcc i686-linux-android23 nasm
build_abi x86_64 x86_64-android-gcc x86_64-linux-android23 nasm
mkdir -p "$output/assets/licenses/libvpx"
cp "$source_dir/LICENSE" "$source_dir/PATENTS" "$output/assets/licenses/libvpx/"
