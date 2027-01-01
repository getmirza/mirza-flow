#!/usr/bin/env bash
# Run on uln. Builds libqalam_tinyasr.so (tinyasr engine + JNI shim) for the phone types the app supports and puts
# them in dictation/src/main/jniLibs/<abi>/. tinyasr is Apache-2.0 since 2026-12 (5144cc9d, used before, was GPL-3.0-or-later).
# Usage: native/tinyasr/build.sh
set -euo pipefail
TINYASR_COMMIT=c2e03f26442ab2e4b9e14c3919a85eede2f86d84
repo=$(cd "$(dirname "$0")/../.." && pwd)
sdk=${ANDROID_HOME:-/opt/android-sdk}
ndk=$(ls -d "$sdk"/ndk/* | sort -V | tail -1)
tc=$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin
work=$(mktemp -d /tmp/qalam-tinyasr.XXXXXX); trap 'rm -rf "$work"' EXIT
curl -fsSL "https://github.com/dkaraush/tinyasr/archive/$TINYASR_COMMIT.tar.gz" | tar xz -C "$work"
src=$work/tinyasr-$TINYASR_COMMIT
# rust target : android abi : clang triple. No armeabi-v7a: tinyasr has no 32-bit ARM code (351 compile errors, 31 Dec),
# and the app ships only arm64 libraries, so 32-bit phones keep the sherpa-onnx models (ModelRuntime.TINYASR.abis).
for t in "aarch64-linux-android arm64-v8a aarch64-linux-android26"; do
  set -- $t
  rustup target add "$1" >/dev/null
  linker=$tc/$3-clang
  var=CARGO_TARGET_$(echo "$1" | tr 'a-z-' 'A-Z_')_LINKER
  (cd "$src" && env "$var=$linker" CC="$linker" cargo build --release --features c-api --target "$1" 2>&1 | tail -1)
  mkdir -p "$repo/dictation/src/main/jniLibs/$2"
  "$linker" -shared -O2 -fPIC -I"$src/include" "$repo/native/tinyasr/qalam_tinyasr.c" \
    -Wl,--whole-archive "$src/target/$1/release/libtinyasr.a" -Wl,--no-whole-archive \
    -Wl,-z,max-page-size=16384 -llog -lm -ldl -o "$repo/dictation/src/main/jniLibs/$2/libqalam_tinyasr.so"
  "$tc/llvm-strip" "$repo/dictation/src/main/jniLibs/$2/libqalam_tinyasr.so"
  ls -la "$repo/dictation/src/main/jniLibs/$2/libqalam_tinyasr.so"
done
