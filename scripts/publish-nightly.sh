#!/usr/bin/env bash
# Offers a built, signed Qalam APK as the nightly version, only to accounts with the switch (server: DICTATION_ALPHA_USERS,
# `GET /dictation/developer` -> alpha_updates), and sends the same file to the admin chat. Run on uln.
# Usage: scripts/publish-nightly.sh <apk> [changelog]      notes = the top section of CHANGELOG.md, which must be the APK's version
# The public list (latest.json) and the testers' list (beta/latest.json) are not touched.
# Rollback: cp alpha.json.bak alpha.json in the beta folder (a phone that already updated keeps its version).
# Build: ./gradlew :app:assembleRelease -PupdateChannel=beta -PagentUrl=...
set -euo pipefail
apk=${1:?usage: publish-nightly.sh <apk> [changelog]}
log=${2:-$(cd "$(dirname "$0")/.." && pwd)/CHANGELOG.md}
top=${MIRZA_DOWNLOADS_DIR:-/home/mahdi/Projects/mirza/mirza-web/downloads}
dir=$top/beta
site=${MIRZA_DOWNLOADS_URL:-https://getmirza.ir/app}/beta
die() { echo "$1" >&2; exit 1; }
tools=$(ls -d "${ANDROID_HOME:-/opt/android-sdk}"/build-tools/*/ | sort -V | tail -1)
badging=$("$tools/aapt2" dump badging "$apk" | sed -n 1p)
field() { sed -E "s/.* $1='([^']*)'.*/\1/" <<<"$badging"; }
[[ $badging == *"name='app.getmirza.qalam'"* ]] || die "not Qalam"
version=$(field versionName) code=$(field versionCode)
[[ $version =~ ^[0-9]+(\.[0-9]+)+$ ]] || die "bad version $version"
grep -m1 '^## ' "$log" | grep -qF "(v$version)" || die "the top of $log is not $version"
notes=$(awk '/^## /{n++} n==1 && /^- /' "$log" | grep -v 'فایل بیلد' | sed -E 's/\*\*//g; s/`//g; s/^- /• /')
# Android refuses an update signed with another key.
signer() { "$tools/apksigner" verify --print-certs "$1" | sed -n 's/.*certificate SHA-256 digest: //p' | sed -n 1p; }
own=$(signer "$apk"); [[ -n $own && $own == "$(signer "$top/mirza-qalam.apk")" ]] || die "signed with another key"
# The app compares the version name, Android the code: both must be above every version offered so far.
for l in "$top/latest.json" "$dir/latest.json" "$dir/alpha.json"; do
  [[ -f $l ]] || continue
  old=$(jq -r .latest_version "$l")
  (( code > $(jq .version_code "$l") )) || die "code $code is not above $l"
  [[ $old != "$version" && $(printf '%s\n' "$old" "$version" | sort -V | tail -1) == "$version" ]] || die "version $version is not above $old"
done
name=mirza-qalam-$version.apk
sha=$(sha256sum "$apk" | cut -d' ' -f1)
# The very same file may be there from a run that stopped half way; other code never gets a used number.
[[ ! -e $dir/$name || $(sha256sum "$dir/$name" | cut -d' ' -f1) == "$sha" ]] || die "$name was published before; raise the version"
install -m 644 "$apk" "$dir/.$name.tmp" && mv "$dir/.$name.tmp" "$dir/$name"
[[ $(curl -fsS "$site/$name" | sha256sum | cut -d' ' -f1) == "$sha" ]] || die "the site does not serve $name; nothing is offered"
rm -f "$dir/alpha.json.bak"
[[ ! -f $dir/alpha.json ]] || cp "$dir/alpha.json" "$dir/alpha.json.bak"
jq -n --arg v "$version" --argjson c "$code" --arg u "$site/$name" --arg n "$notes" --argjson s "$(stat -c %s "$apk")" --arg h "$sha" \
  '{latest_version:$v, version_code:$c, update_url:$u, changelog:$n, sha256:$h, size_bytes:$s}' > "$dir/.alpha.json.tmp"
chmod 644 "$dir/.alpha.json.tmp" && mv "$dir/.alpha.json.tmp" "$dir/alpha.json"
[[ $(curl -fsS "$site/alpha.json" | jq .version_code) == "$code" ]] || {
  if [[ -f $dir/alpha.json.bak ]]; then cp "$dir/alpha.json.bak" "$dir/alpha.json"; else rm -f "$dir/alpha.json"; fi
  die "the site does not serve alpha.json; nothing is offered"
}
echo "offered: $version ($code)"
key=$(sed -n 's/^RELEASE_NOTIFY_API_KEY=//p' "${BOT_ENV:-/home/mahdi/Projects/mirza/mirza-bot/.env}" | tr -d "\"'\r")
[[ -n $key ]] || die "offered, but not sent: no bot key"
printf 'x-api-key: %s\n' "$key" | curl -sS --fail-with-body --max-time 180 -X POST -H @- -H "Content-Type: application/octet-stream" --data-binary "@$apk" \
  "https://getmirza.ir/api/bot/v1/releases/artifact?file_name=$name&caption=$(jq -rn --arg v "میرزا قلم $version (شبانه)" '$v|@uri')&platform=telegram"
echo; echo "size here: $(stat -c %s "$apk")"
