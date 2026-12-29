#!/usr/bin/env bash
# Puts a public version of the full keyboard on the site: https://getmirza.ir/app/keyboard-full/
# The first step of every release, before the stores (owner, 29 Dec 2026).
# Usage: publish-keyboard-release.sh <apk> <notes-file> <commit>
# Rollback: copy latest.json.bak-<old code> over latest.json and mirza-keyboard-<old>.apk over mirza-keyboard.apk.
set -euo pipefail
apk=$1 notes=$2 commit=$3
dir=${MIRZA_DOWNLOADS:-/home/mahdi/Projects/mirza/mirza-web/downloads}/keyboard-full
url=https://getmirza.ir/app/keyboard-full
tools=$(ls -d "${ANDROID_HOME:-/opt/android-sdk}"/build-tools/*/ | sort -V | tail -1)
badging=$("$tools/aapt2" dump badging "$apk" | sed -n 1p)
field() { sed -E "s/.* $1='([^']*)'.*/\1/" <<<"$badging"; }
signer() { "$tools/apksigner" verify --print-certs "$1" | sed -n 's/.*SHA-256 digest: //p' | sed -n 1p; }
[[ $badging == *"name='app.getmirza.keyboard'"* ]] || { echo "not the keyboard" >&2; exit 1; }
[[ -s $notes ]] || { echo "no notes" >&2; exit 1; }
name=$(field versionName) code=$(field versionCode)
[[ $name =~ ^[0-9]+(\.[0-9]+)*$ ]] || { echo "$name is a test build" >&2; exit 1; }
old=$(jq .version_code "$dir/latest.json")
(( code > old )) || { echo "version code $code is not above $old" >&2; exit 1; }
# Android refuses an update signed with another key.
[[ -n $(signer "$apk") && $(signer "$apk") == "$(signer "$dir/mirza-keyboard.apk")" ]] || { echo "signed with another key" >&2; exit 1; }
# A store build has no updater of its own: its people would never hear of the next site version.
permissions=$("$tools/aapt2" dump permissions "$apk")
[[ $permissions == *REQUEST_INSTALL_PACKAGES* ]] || { echo "not the site build" >&2; exit 1; }
file=mirza-keyboard-$name.apk
install -m 644 "$apk" "$dir/$file.tmp" && mv "$dir/$file.tmp" "$dir/$file"
sum=$(sha256sum "$apk" | cut -d' ' -f1)
# The new file must be served before anyone is told about it.
[[ $(curl -fsS "$url/$file" | sha256sum | cut -d' ' -f1) == "$sum" ]] || { echo "the site does not serve $file" >&2; exit 1; }
cp "$dir/latest.json" "$dir/latest.json.bak-$old"
jq -n --arg v "$name" --argjson c "$code" --arg u "$url/$file" --rawfile n "$notes" --argjson s "$(stat -c %s "$apk")" \
  --arg h "$sum" --arg k "$commit" \
  '{latest_version:$v, version_code:$c, update_url:$u, size_bytes:$s, sha256:$h, changelog:($n|rtrimstr("\n")), min_sdk:26, commit:$k}' > "$dir/latest.json.tmp"
chmod 644 "$dir/latest.json.tmp"
install -m 644 "$apk" "$dir/mirza-keyboard.apk.tmp" && mv "$dir/mirza-keyboard.apk.tmp" "$dir/mirza-keyboard.apk"
mv "$dir/latest.json.tmp" "$dir/latest.json"
[[ $(curl -fsS "$url/latest.json" | jq .version_code) == "$code" ]] && echo "on the site: $name ($code)" \
  || { echo "latest.json is not served yet" >&2; exit 1; }
