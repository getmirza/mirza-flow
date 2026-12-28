#!/usr/bin/env bash
# Builds a Mirza Rust library for the phone ABIs into <crate>/target/jniLibs/<abi>/, and for this machine.
# Default crate: the swipe decoder (swipe-core, NativeSwipeDecoder). Usage: build_swipe_core.sh [crate dir]
set -euo pipefail
cd "${1:-$(dirname "$0")/../swipe-core}"
LIB="lib$(sed -n 's/^name = "\(.*\)"/\1/p' Cargo.toml | head -1 | tr - _).so"
FEATURES=""; grep -q '^jni = \["dep:jni"\]' Cargo.toml && FEATURES="--features jni"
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
  cargo build --release $FEATURES --target "$t"
  mkdir -p "target/jniLibs/$abi"
  "$BIN/llvm-strip" -o "target/jniLibs/$abi/$LIB" "target/$t/release/$LIB"
done
# The host library for the JVM tests (NativeSwipeDecoderTest).
cargo build --release $FEATURES
ls -l target/jniLibs/*/"$LIB" target/release/"$LIB"
