#!/usr/bin/env bash
# Release gate: the downloaded speech engine pack (EnginePack.kt) runs on top of the app's own classes. Its code is
# plain Kotlin, so it calls the Kotlin standard library that is inside the APK. R8 shrinks that library to what the
# app itself uses, so a method only the pack needs can be gone: 1.2.0-alpha10 had no Intrinsics.checkNotNullParameter,
# and «صدای من» and offline typing failed with NoSuchMethodError (GlitchTip MIRZA-QALAM-1E, 15 Dec 2026).
#
# Usage: scripts/verify-engine-pack-apk.sh <apk> [engine-pack.zip]
#   Without a pack: the published arm64 pack in $MIRZA_DOWNLOADS_DIR/engine, else downloaded from EnginePack.BASE_URL.
# Checks every Kotlin class, method and field the pack names: each must be in the APK (on the class or a superclass).
# Prints PASS or the missing names with FAIL; the exit code is 1 when anything is missing. Only reads the files.
set -euo pipefail
export LC_ALL=C

[ $# -ge 1 ] && [ $# -le 2 ] || { echo "usage: $0 <apk> [engine-pack.zip]" >&2; exit 2; }
apk=$1
[ -f "$apk" ] || { echo "FAIL: no APK at $apk" >&2; exit 2; }
repo=$(cd "$(dirname "$0")/.." && pwd)
pack_kt="$repo/dictation/src/main/java/app/getmirza/qalam/EnginePack.kt"
version=$(sed -n 's/.*const val VERSION = "\([^"]*\)".*/\1/p' "$pack_kt")
base_url=$(sed -n 's/.*const val BASE_URL = "\([^"]*\)".*/\1/p' "$pack_kt")
name="qalam-engine-$version-arm64-v8a.zip"  # every ABI's pack has the same engine.jar

sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
for props in "$repo/fullkeyboard/local.properties" "$repo/local.properties"; do
  [ -n "$sdk" ] && break
  [ -f "$props" ] && sdk=$(sed -n 's/^sdk\.dir=//p' "$props")
done
sdk=${sdk:-/opt/android-sdk}
dexdump=$(ls -d "$sdk"/build-tools/*/dexdump 2>/dev/null | sort -V | tail -1)
[ -x "$dexdump" ] || { echo "FAIL: dexdump not found under $sdk/build-tools" >&2; exit 2; }

work=$(mktemp -d "${TMPDIR:-/tmp}/verify-engine-pack.XXXXXX")
trap 'rm -rf "$work"' EXIT
pack=${2:-${MIRZA_DOWNLOADS_DIR:-/home/mahdi/Projects/mirza/mirza-web/downloads}/engine/$name}
if [ ! -f "$pack" ]; then
  pack="$work/$name"
  curl -fsSL -o "$pack" "$base_url/$name" || { echo "FAIL: no engine pack (looked for $name)" >&2; exit 2; }
fi

unzip -q -o "$pack" engine.jar -d "$work"
unzip -q -o "$work/engine.jar" 'classes*.dex' -d "$work/pack"
unzip -q -o "$apk" 'classes*.dex' -d "$work/apk"
for dex in "$work"/pack/classes*.dex; do "$dexdump" -d "$dex" 2>/dev/null; done > "$work/pack.dump"
for dex in "$work"/apk/classes*.dex; do "$dexdump" "$dex" 2>/dev/null; done > "$work/apk.dump"

# What the pack names from Kotlin: "Lkotlin/...;" classes and "Lkotlin/...;.name:type" methods and fields.
grep -aoE "Lkotlin/[A-Za-z0-9_/\$]+;(\.[A-Za-z0-9_<>\$]+:[^ ]+)?" "$work/pack.dump" | sort -u > "$work/needed"

# In the APK: each class with its superclass ("C <class> <super>") and each member ("M <class>.<name>:<type>").
awk '
  /Class descriptor  :/ { c = $4; gsub("\047", "", c); print "C", c, "-" }
  /Superclass        :/ { s = $3; gsub("\047", "", s); print "S", c, s }
  /^      name          :/ { n = $3; gsub("\047", "", n) }
  /^      type          :/ { t = $3; gsub("\047", "", t); print "M", c "." n ":" t }
' "$work/apk.dump" > "$work/have"

missing=$(awk '
  NR == FNR {
    if ($1 == "C") cls[$2] = 1
    else if ($1 == "S") sup[$2] = $3
    else mem[$2] = 1
    next
  }
  {
    i = index($0, ";.")
    if (i == 0) { if (!($0 in cls)) print; next }
    k = substr($0, 1, i); rest = substr($0, i + 1)
    # A member is found on its class or on a superclass, as the runtime resolves it.
    while (k != "" && !((k rest) in mem)) k = sup[k]
    if (k == "") print
  }
' "$work/have" "$work/needed")

if [ -n "$missing" ]; then
  echo "FAIL: the engine pack ($name) needs Kotlin code that R8 removed from $apk:"
  echo "$missing" | sed 's/^/  /'
  echo "Keep it in fullkeyboard/mirza/proguard-rules.pro (section \"engine pack\")."
  exit 1
fi
echo "PASS: all $(wc -l < "$work/needed") Kotlin names the engine pack uses are in the APK"
