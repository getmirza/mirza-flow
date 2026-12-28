#!/usr/bin/env bash
# Run on uln. Builds a release-signed APK from <git-ref> and publishes it at https://getmirza.ir/app/:
#   mirza-qalam-<version>.apk   this version (kept for rollback)
#   mirza-qalam.apk             stable "latest" link
#   latest.json                 update_url = the versioned file (the Iranian CDN caches APKs), read by ai-toolkit GET /api/ai/v1/dictation/config (the in-app update check)
# Usage: scripts/publish-release.sh <git-ref> [min_version]
#        scripts/publish-release.sh --notes-only [git-ref]   refresh only the user notes in latest.json
#   min_version: installs below it get a dialog they cannot dismiss. Default: keep the current value.
#   The notes are the top CHANGELOG.md section; users see them in the update dialog.
# Rollback: copy an older mirza-qalam-<v>.apk over mirza-qalam.apk and restore latest.json.bak.
#
# Test builds: scripts/publish-release.sh --beta <git-ref>
#   publishes to .../app/beta/ instead (its own latest.json). Only test builds (built with
#   -PupdateChannel=beta, which this does) look there; the public release above is untouched.
#
# The keyboard app («کیبرد صوتی میرزا», module :keyboard): scripts/publish-release.sh --app keyboard --beta <git-ref>
#   publishes mirza-keyboard-<version>.apk and its own latest.json under ./beta/keyboard/, with the notes from
#   keyboard/CHANGELOG.md. It has test builds only so far (no public release).
set -euo pipefail
DEST=${MIRZA_DOWNLOADS_DIR:-/home/mahdi/Projects/mirza/mirza-web/downloads}
BASE_URL=${MIRZA_DOWNLOADS_URL:-https://getmirza.ir/app}
repo=${QALAM_REPO:-$(cd "$(dirname "$0")/.." && pwd)}
[ -d "$DEST" ] || { echo "downloads dir $DEST is missing" >&2; exit 1; }
channel=stable
module=app
while [ $# -gt 0 ]; do
  case "$1" in
    --beta) channel=beta; shift ;;
    --app) module=${2:?--app needs a name (keyboard)}; shift 2 ;;
    *) break ;;
  esac
done
case "$module" in
  app) prefix=mirza-qalam; notes_file=CHANGELOG.md; default_min=0.6.0 ;;
  keyboard) prefix=mirza-keyboard; notes_file=keyboard/CHANGELOG.md; default_min=0.1.0
    [ "$channel" = beta ] || { echo "the keyboard app has test builds only: use --beta" >&2; exit 1; } ;;
  *) echo "unknown app $module (app or keyboard)" >&2; exit 1 ;;
esac
if [ "$channel" = beta ]; then
  DEST="$DEST/beta"; BASE_URL="$BASE_URL/beta"
fi
if [ "$module" = keyboard ]; then
  DEST="$DEST/keyboard"; BASE_URL="$BASE_URL/keyboard"
fi
mkdir -p "$DEST"

# Top changelog section (read from stdin), minus the build-file line and markdown marks.
user_notes() { awk '/^## /{n++} n==1 && /^- /' | grep -v 'فایل بیلد' | sed -E 's/\*\*//g; s/`//g; s/^- /• /'; }

if [ "${1:-}" = "--notes-only" ]; then
  ref=${2:-origin/main}
  git -C "$repo" fetch -q origin
  top=$(git -C "$repo" show "$ref:$notes_file" | grep -m1 '^## ' | grep -oE 'v[0-9.]+' | tr -d v)
  live=$(jq -r .latest_version "$DEST/latest.json")
  [ "$top" = "$live" ] || { echo "top CHANGELOG version $top != published $live; publish a build instead" >&2; exit 1; }
  notes=$(git -C "$repo" show "$ref:$notes_file" | user_notes)
  cp "$DEST/latest.json" "$DEST/latest.json.bak"
  jq --arg log "$notes" '.changelog = $log' "$DEST/latest.json" > "$DEST/.latest.json.tmp"
  mv "$DEST/.latest.json.tmp" "$DEST/latest.json" && chmod 644 "$DEST/latest.json"
  git -C "$repo" show "$ref:$notes_file" > "$DEST/.notes.md.tmp"
  mv "$DEST/.notes.md.tmp" "$DEST/notes.md"
  chmod 644 "$DEST/notes.md"
  echo "notes for $live updated:"; jq -r .changelog "$DEST/latest.json"
  exit 0
fi

ref=${1:?usage: publish-release.sh <git-ref> [min_version] | --notes-only [git-ref]}
min_arg=${2:-}
wt=$(mktemp -d /tmp/qalam-release.XXXXXX)
cleanup() { git -C "$repo" worktree remove --force "$wt" >/dev/null 2>&1 || rm -rf "$wt"; }
trap cleanup EXIT
git -C "$repo" fetch -q origin
git -C "$repo" worktree add -q --detach "$wt" "$ref"
cd "$wt"
[ -f "$repo/local.properties" ] && cp "$repo/local.properties" .  # sdk.dir
echo "building $(git log --oneline -1)"
# Every new build has its own number (owner, 11 Dec): a published version is never given to different code.
if [ -f "$DEST/latest.json" ]; then
  old_version=$(jq -r .latest_version "$DEST/latest.json"); old_code=$(jq -r .version_code "$DEST/latest.json")
  new_version=$(grep -oP 'versionName = "\K[^"]+' $module/build.gradle.kts)
  new_code=$(grep -oP 'versionCode = \K[0-9]+' $module/build.gradle.kts)
  published=$(git rev-parse -q --verify "$(jq -r .commit "$DEST/latest.json")^{commit}" || true)
  if [ "$published" != "$(git rev-parse HEAD)" ] &&
     { [ -f "$DEST/$prefix-$new_version.apk" ] || [ "$new_version" = "$old_version" ] || [ "$new_code" -le "$old_code" ]; }; then
    echo "bump first: $new_version ($new_code) is used or not newer than the published $old_version ($old_code); raise versionName and versionCode in $module/build.gradle.kts" >&2
    exit 1
  fi
fi
# A phone on a nightly version (scripts/publish-nightly.sh) must be able to move on to this one: another name, and a higher
# name needs a higher code. An older line (a public fix below the nightly) is fine: those phones are not offered it.
nightly=${MIRZA_DOWNLOADS_DIR:-/home/mahdi/Projects/mirza/mirza-web/downloads}/beta/alpha.json
if [ "$module" = app ] && [ -f "$nightly" ]; then
  n_version=$(jq -r .latest_version "$nightly"); n_code=$(jq -r .version_code "$nightly")
  v=$(grep -oP 'versionName = "\K[^"]+' app/build.gradle.kts); c=$(grep -oP 'versionCode = \K[0-9]+' app/build.gradle.kts)
  if [ "$v" = "$n_version" ] || { [ "$(printf '%s\n' "$v" "$n_version" | sort -V | tail -1)" = "$v" ] && [ "$c" -le "$n_code" ]; }; then
    echo "bump first: $v ($c) does not follow the nightly $n_version ($n_code)" >&2; exit 1
  fi
fi
# The shared module's tests (sign-in, dictation, keyboard) run for either app.
./gradlew --no-daemon -q -PupdateChannel="$channel" :dictation:testDebugUnitTest :$module:testDebugUnitTest :$module:assembleRelease

apk=$module/build/outputs/apk/release/$module-release.apk
[ -f "$apk" ] || { echo "no signed APK: is ~/.mirza/signing/qalam.properties present?" >&2; exit 1; }
sdk=${ANDROID_HOME:-$(grep -oP '^sdk.dir=\K.*' local.properties 2>/dev/null || echo "$HOME/Android/Sdk")}
signer=$(ls -d "$sdk"/build-tools/*/apksigner | sort -V | tail -1)
"$signer" verify --print-certs "$apk" | grep -m1 "certificate SHA-256"

version=$(grep -oP 'versionName = "\K[^"]+' $module/build.gradle.kts)
code=$(grep -oP 'versionCode = \K[0-9]+' $module/build.gradle.kts)
changelog=$(user_notes < "$notes_file")
min=$min_arg
if [ -z "$min" ] && [ -f "$DEST/latest.json" ]; then min=$(jq -r '.min_version // empty' "$DEST/latest.json"); fi
min=${min:-$default_min}

name="$prefix-$version.apk"
cp "$apk" "$DEST/.$name.tmp" && mv "$DEST/.$name.tmp" "$DEST/$name"
cp "$apk" "$DEST/.latest.apk.tmp" && mv "$DEST/.latest.apk.tmp" "$DEST/$prefix.apk"
[ -f "$DEST/latest.json" ] && cp "$DEST/latest.json" "$DEST/latest.json.bak"
jq -n --arg v "$version" --argjson c "$code" --arg min "$min" --arg url "$BASE_URL/$name" --arg stable "$BASE_URL/$prefix.apk" \
  --arg log "$changelog" --arg sha "$(sha256sum "$apk" | cut -d' ' -f1)" \
  --argjson size "$(stat -c %s "$apk")" --arg commit "$(git rev-parse --short HEAD)" \
  '{latest_version:$v, version_code:$c, min_version:$min, update_url:$url, stable_url:$stable,
    changelog:$log, sha256:$sha, size_bytes:$size, commit:$commit}' > "$DEST/.latest.json.tmp"
mv "$DEST/.latest.json.tmp" "$DEST/latest.json"
# The whole changelog, for the site's release notes page (getmirza.ir/blog/releases reads $DEST/notes.md).
cp "$notes_file" "$DEST/.notes.md.tmp"
mv "$DEST/.notes.md.tmp" "$DEST/notes.md"
chmod 644 "$DEST"/*.apk "$DEST/latest.json" "$DEST/notes.md"
echo "published $version ($code) -> $BASE_URL/$name (stable: $BASE_URL/$prefix.apk)"
cat "$DEST/latest.json"

# A public Qalam release also gets its page on the site (owner, 27 Nov). A failure here does not undo the release:
# it is reported, and `scripts/site-release-post.py CHANGELOG.md` can be run again.
if [ "$channel" = stable ] && [ "$module" = app ]; then
  post=scripts/site-release-post.py; [ -f "$post" ] || post="$repo/scripts/site-release-post.py"
  python3 -I "$post" "$notes_file" || echo "WARNING: the site page was not published; run scripts/site-release-post.py $notes_file" >&2
fi

# The owner gets the very file that was published (signed, plain name) in the admin chat. A failure only warns:
# the release is already out.
if [ "${prefix}" = mirza-qalam ]; then
  key=$(sed -n 's/^RELEASE_NOTIFY_API_KEY=//p' "${BOT_ENV:-/home/mahdi/Projects/mirza/mirza-bot/.env}" 2>/dev/null | tr -d "\"'\r") || true
  caption="میرزا قلم $version"
  [ "$channel" = beta ] && caption="$caption (آزمایشی)"
  if [ -n "$key" ] && printf 'x-api-key: %s\n' "$key" | curl -sS --fail-with-body --max-time 180 -o /dev/null -X POST -H @- \
      -H "Content-Type: application/octet-stream" --data-binary "@$DEST/$name" \
      "https://getmirza.ir/api/bot/v1/releases/artifact?file_name=$name&caption=$(jq -rn --arg v "$caption" '$v|@uri')&platform=telegram"; then
    echo "sent $name to the admin chat"
  else
    echo "warning: $name was not sent to the admin chat" >&2
  fi
fi
