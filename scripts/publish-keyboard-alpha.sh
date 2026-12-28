#!/usr/bin/env bash
# Offers an alpha of the full keyboard to the accounts with the alpha switch (keyboard/UPDATES.md, section 6).
# Usage: publish-keyboard-alpha.sh <apk> "<notes in Persian>"
set -euo pipefail
apk=$1 notes=$2
dir=${MIRZA_DOWNLOADS:-/home/mahdi/Projects/mirza/mirza-web/downloads}/beta/keyboard-full
tools=$(ls -d "${ANDROID_HOME:-/opt/android-sdk}"/build-tools/*/ | sort -V | tail -1)
badging=$("$tools/aapt2" dump badging "$apk" | sed -n 1p)
field() { sed -E "s/.* $1='([^']*)'.*/\1/" <<<"$badging"; }
[[ $badging == *"name='app.getmirza.keyboard'"* ]] || { echo "not the keyboard" >&2; exit 1; }
name=$(field versionName) code=$(field versionCode)
[[ $name =~ ^[0-9]+(\.[0-9]+)*-alpha[0-9]+$ ]] || { echo "$name is not an alpha" >&2; exit 1; }
# Android refuses an update signed with another key: the same signer as the public version's file.
signer() { "$tools/apksigner" verify --print-certs "$1" | sed -n 's/.*SHA-256 digest: //p' | sed -n 1p; }
public="$dir/../../keyboard-full/$(jq -r '.update_url | split("/") | last' "$dir/../../keyboard-full/latest.json")"
[[ -n $(signer "$apk") && $(signer "$apk") == "$(signer "$public")" ]] || { echo "signed with another key" >&2; exit 1; }
last=$(jq -s 'map(.version_code) | max' "$dir/../../keyboard-full/latest.json" $(ls "$dir/alpha.json" 2>/dev/null || true))
(( code > last )) || { echo "version code $code is not above $last" >&2; exit 1; }
file=mirza-keyboard-$name.apk
install -m 644 "$apk" "$dir/$file.tmp" && mv "$dir/$file.tmp" "$dir/$file"
[[ -f $dir/alpha.json ]] && cp "$dir/alpha.json" "$dir/alpha.json.bak"
jq -n --arg v "$name" --argjson c "$code" --arg u "https://getmirza.ir/app/beta/keyboard-full/$file" --arg n "$notes" \
  --argjson s "$(stat -c %s "$apk")" --arg h "$(sha256sum "$apk" | cut -d' ' -f1)" \
  '{latest_version:$v, version_code:$c, update_url:$u, size_bytes:$s, sha256:$h, changelog:$n, min_sdk:26}' > "$dir/alpha.json.tmp"
chmod 644 "$dir/alpha.json.tmp" && mv "$dir/alpha.json.tmp" "$dir/alpha.json"
got=$(curl -fsS "https://getmirza.ir/app/beta/keyboard-full/$file" | sha256sum | cut -d' ' -f1)
[[ $got == "$(jq -r .sha256 "$dir/alpha.json")" && $(curl -fsS "https://getmirza.ir/app/beta/keyboard-full/alpha.json" | jq .version_code) == "$code" ]] \
  && echo "offered: $name ($code)" || { echo "the site does not serve it" >&2; exit 1; }
