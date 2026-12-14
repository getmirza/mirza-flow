#!/usr/bin/env bash
# Builds the Rust swipe decoder (swipe-core) for the phone ABIs into swipe-core/target/jniLibs/<abi>/.
# The app loads it through NativeSwipeDecoder; without it the Java decoder answers (same results, slower).
set -euo pipefail
cd "$(dirname "$0")/../swipe-core"
SDK="${ANDROID_HOME:-/opt/android-sdk}"
NDK="${ANDROID_NDK_HOME:-$(ls -d "$SDK"/ndk/* | sort -V | tail -1)}"
BIN="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"
API=26
export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$BIN/aarch64-linux-android$API-clang"
export CARGO_TARGET_ARMV7_LINUX_ANDROIDEABI_LINKER="$BIN/armv7a-linux-androideabi$API-clang"
export CARGO_TARGET_X86_64_LINUX_ANDROID_LINKER="$BIN/x86_64-linux-android$API-clang"
export CARGO_NET_OFFLINE="${CARGO_NET_OFFLINE:-true}"
for pair in aarch64-linux-android:arm64-v8a armv7-linux-androideabi:armeabi-v7a x86_64-linux-android:x86_64; do
  t="${pair%%:*}"; abi="${pair##*:}"
  cargo build --release --features jni --target "$t"
  mkdir -p "target/jniLibs/$abi"
  "$BIN/llvm-strip" -o "target/jniLibs/$abi/libmirza_swipe_core.so" "target/$t/release/libmirza_swipe_core.so"
done
# The host library for the JVM tests (NativeSwipeDecoderTest).
cargo build --release --features jni
ls -l target/jniLibs/*/libmirza_swipe_core.so target/release/libmirza_swipe_core.so
