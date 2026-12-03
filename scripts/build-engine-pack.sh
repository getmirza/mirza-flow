#!/usr/bin/env bash
# Run on uln. Builds the on-device speech engine packs that the app downloads on demand (the engine is
# NOT inside the APK: it is ~25 MB per phone type, and only people who want offline typing need it).
#
# Output (default dist/engine/):
#   qalam-engine-<version>-<abi>.zip   engine.jar (the engine's code, dexed) + libsherpa-onnx-jni.so
#   engine.json                        sizes and SHA-256 of every pack
# The SHA-256 values are pinned in app/.../EnginePack.kt: the app refuses a pack that does not match.
# After changing the engine version, run this, paste the new hashes into EnginePack.kt, then publish
# the packs with scripts/publish-engine.sh.
# Usage: scripts/build-engine-pack.sh [output-dir]
set -euo pipefail

VERSION=2.0.1
AAR_URL="https://github.com/k2-fsa/sherpa-onnx/releases/download/v$VERSION/sherpa-onnx-static-link-onnxruntime-$VERSION.aar"
AAR_SHA256=07e042d97f3a6bd5b7fe74d4eef0513dc01a714b16c15a903250095aba43a575
ABIS="arm64-v8a armeabi-v7a x86_64"

repo=$(cd "$(dirname "$0")/.." && pwd)
out=${1:-$repo/dist/engine}
sdk=${ANDROID_HOME:-/opt/android-sdk}
d8=$(ls -d "$sdk"/build-tools/*/d8 | sort -V | tail -1)
android_jar=$(ls -d "$sdk"/platforms/android-*/android.jar | sort -V | tail -1)
work=$(mktemp -d /tmp/qalam-engine.XXXXXX)
trap 'rm -rf "$work"' EXIT
mkdir -p "$out"

curl -fsSL -o "$work/engine.aar" "$AAR_URL"
echo "$AAR_SHA256  $work/engine.aar" | sha256sum -c - >/dev/null || { echo "engine AAR checksum mismatch" >&2; exit 1; }

unzip -q "$work/engine.aar" -d "$work/aar"
mkdir -p "$work/dex"
"$d8" --release --min-api 26 --lib "$android_jar" --output "$work/dex" "$work/aar/classes.jar"
[ -f "$work/dex/classes.dex" ] || { echo "d8 produced no classes.dex" >&2; exit 1; }
(cd "$work/dex" && zip -q -X engine.jar classes.dex)

json='{"version":"'"$VERSION"'","packs":{}}'
for abi in $ABIS; do
  lib="$work/aar/jni/$abi/libsherpa-onnx-jni.so"
  [ -f "$lib" ] || { echo "no $abi library in the AAR" >&2; exit 1; }
  pack="qalam-engine-$VERSION-$abi.zip"
  stage="$work/stage-$abi"; mkdir -p "$stage"
  cp "$work/dex/engine.jar" "$lib" "$stage/"
  rm -f "$out/$pack"
  (cd "$stage" && zip -q -X -9 "$out/$pack" engine.jar libsherpa-onnx-jni.so)
  sha=$(sha256sum "$out/$pack" | cut -d' ' -f1)
  size=$(stat -c%s "$out/$pack")
  json=$(echo "$json" | jq --arg abi "$abi" --arg file "$pack" --arg sha "$sha" --argjson size "$size" \
    '.packs[$abi] = {file: $file, sha256: $sha, size: $size}')
  echo "$abi  $size bytes  $sha"
done
echo "$json" | jq . > "$out/engine.json"
echo "wrote $out"
