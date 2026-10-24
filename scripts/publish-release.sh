#!/usr/bin/env bash
# Run on uln. Builds a release-signed APK from <git-ref> and publishes it at https://getmirza.ir/app/:
#   mirza-qalam-<version>.apk   this version (kept for rollback)
#   mirza-qalam.apk             stable "latest" link
#   latest.json                 update_url = the versioned file (the Iranian CDN caches APKs), read by ai-toolkit GET /api/ai/v1/dictation/config (the in-app update check)
# Usage: scripts/publish-release.sh <git-ref> [min_version]
#   min_version: installs below it get a dialog they cannot dismiss. Default: keep the current value.
# Rollback: copy an older mirza-qalam-<v>.apk over mirza-qalam.apk and restore latest.json.bak.
set -euo pipefail
ref=${1:?usage: publish-release.sh <git-ref> [min_version]}
min_arg=${2:-}
DEST=${MIRZA_DOWNLOADS_DIR:-/home/mahdi/Projects/mirza/mirza-web/downloads}
BASE_URL=${MIRZA_DOWNLOADS_URL:-https://getmirza.ir/app}
repo=$(cd "$(dirname "$0")/.." && pwd)

[ -d "$DEST" ] || { echo "downloads dir $DEST is missing" >&2; exit 1; }
wt=$(mktemp -d /tmp/qalam-release.XXXXXX)
cleanup() { git -C "$repo" worktree remove --force "$wt" >/dev/null 2>&1 || rm -rf "$wt"; }
trap cleanup EXIT
git -C "$repo" fetch -q origin
git -C "$repo" worktree add -q --detach "$wt" "$ref"
cd "$wt"
[ -f "$repo/local.properties" ] && cp "$repo/local.properties" .  # sdk.dir
echo "building $(git log --oneline -1)"
./gradlew --no-daemon -q :app:testReleaseUnitTest :app:assembleRelease

apk=app/build/outputs/apk/release/app-release.apk
[ -f "$apk" ] || { echo "no signed APK: is ~/.mirza/signing/qalam.properties present?" >&2; exit 1; }
sdk=${ANDROID_HOME:-$(grep -oP '^sdk.dir=\K.*' local.properties 2>/dev/null || echo "$HOME/Android/Sdk")}
signer=$(ls -d "$sdk"/build-tools/*/apksigner | sort -V | tail -1)
"$signer" verify --print-certs "$apk" | grep -m1 "certificate SHA-256"

version=$(grep -oP 'versionName = "\K[^"]+' app/build.gradle.kts)
code=$(grep -oP 'versionCode = \K[0-9]+' app/build.gradle.kts)
# Top changelog section, minus the build-file line and markdown marks.
changelog=$(awk '/^## /{n++} n==1 && /^- /' CHANGELOG.md | grep -v 'فایل بیلد' \
  | sed -E 's/\*\*//g; s/`//g; s/^- /• /')
min=$min_arg
if [ -z "$min" ] && [ -f "$DEST/latest.json" ]; then min=$(jq -r '.min_version // empty' "$DEST/latest.json"); fi
min=${min:-0.6.0}

name="mirza-qalam-$version.apk"
cp "$apk" "$DEST/.$name.tmp" && mv "$DEST/.$name.tmp" "$DEST/$name"
cp "$apk" "$DEST/.latest.apk.tmp" && mv "$DEST/.latest.apk.tmp" "$DEST/mirza-qalam.apk"
[ -f "$DEST/latest.json" ] && cp "$DEST/latest.json" "$DEST/latest.json.bak"
jq -n --arg v "$version" --argjson c "$code" --arg min "$min" --arg url "$BASE_URL/$name" --arg stable "$BASE_URL/mirza-qalam.apk" \
  --arg log "$changelog" --arg sha "$(sha256sum "$apk" | cut -d' ' -f1)" \
  --argjson size "$(stat -c %s "$apk")" --arg commit "$(git rev-parse --short HEAD)" \
  '{latest_version:$v, version_code:$c, min_version:$min, update_url:$url, stable_url:$stable,
    changelog:$log, sha256:$sha, size_bytes:$size, commit:$commit}' > "$DEST/.latest.json.tmp"
mv "$DEST/.latest.json.tmp" "$DEST/latest.json"
chmod 644 "$DEST"/*.apk "$DEST/latest.json"
echo "published $version ($code) -> $BASE_URL/$name (stable: $BASE_URL/mirza-qalam.apk)"
cat "$DEST/latest.json"
