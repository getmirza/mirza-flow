#!/bin/bash
# Checks that a release APK still has every Kotlin method the offline engine pack calls (see mirza/proguard-rules.pro).
# R8 cannot see those calls; a missing one breaks «صدای من» and offline dictation at run time (15 Dec 2026).
# Usage: check-engine-pack-refs.sh <apk> <engine.jar>
set -euo pipefail
APK=$1; JAR=$2
B=${ANDROID_HOME:-/opt/android-sdk}/build-tools/$(ls ${ANDROID_HOME:-/opt/android-sdk}/build-tools | tail -1)
T=$(mktemp -d); trap 'rm -rf $T' EXIT
unzip -q -o "$JAR" classes.dex -d $T/jar
unzip -q -o "$APK" 'classes*.dex' -d $T/apk
"$B/dexdump" -d $T/jar/classes.dex 2>/dev/null | grep -o "invoke-[a-z/]* {[^}]*}, Lkotlin/[^ ]*" | sed 's/.*}, //' | sort -u > $T/refs
for f in $T/apk/classes*.dex; do "$B/dexdump" $f 2>/dev/null; done > $T/apkdump
missing=0
while IFS= read -r ref; do
  cls=${ref%%;.*}; rest=${ref#*;.}; name=${rest%%:*}; sig=${rest#*:}
  # The class (or, for a facade like ArraysKt, one of its parts) must declare the method with this signature.
  if ! awk -v c="'${cls}" '/Class descriptor/ {inc = index($0, c) > 0} inc' $T/apkdump | grep -A2 "name *: '${name//\$/\\\$}'" | grep -qF "type          : '$sig'"; then
    echo "MISSING $ref"; missing=1
  fi
done < $T/refs
[ $missing = 0 ] && echo "ok: $(wc -l < $T/refs) Kotlin references of the engine pack are in the APK"
exit $missing
