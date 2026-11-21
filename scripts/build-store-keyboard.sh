#!/usr/bin/env bash
# Builds the STORE version of «کیبرد صوتی میرزا» for ONE store (Cafe Bazaar or Myket) from a git ref, on uln.
# Usage: scripts/build-store-keyboard.sh <bazaar|myket> [git-ref] [-PmyketRsaKey=...] (default ref: origin/main)
#
# Each store has its own build (keyboard module, build type "bazaar" or "myket"), so each store's payment is
# separate. What makes it a store build: no self-update, no REQUEST_INSTALL_PACKAGES, never the test channel,
# BuildConfig.STORE set to the store. Same package name and signing key as the site and test builds.
# It publishes NOTHING: no getmirza.ir download folder, no beta channel, no latest.json.
# Output: ~/store-builds/keyboard/<store>/<version>/mirza-keyboard-<store>-<version>.apk and its .sha256.
set -euo pipefail

repo=$(cd "$(dirname "$0")/.." && pwd)
store=${1:-}
case "$store" in
  bazaar) task=assembleBazaar ;;
  myket) task=assembleMyket ;;
  *) echo "usage: $0 <bazaar|myket> [git-ref] [-PmyketRsaKey=...]" >&2; exit 2 ;;
esac
if [[ ${2:-} == -P* || -z ${2:-} ]]; then
  ref=origin/main
  gradle_args=("${@:2}")
else
  ref=$2
  gradle_args=("${@:3}")
fi

# Refuse a Myket build before fetching or creating a worktree when its public app key is unavailable. Never print it.
if [ "$store" = myket ]; then
  has_myket_key=false
  [[ "${ORG_GRADLE_PROJECT_myketRsaKey:-}" =~ [^[:space:]] ]] && has_myket_key=true
  for arg in "${gradle_args[@]}"; do
    if [[ "$arg" == -PmyketRsaKey=* ]]; then
      key_arg=${arg#-PmyketRsaKey=}
      [[ "$key_arg" =~ [^[:space:]] ]] && has_myket_key=true
    fi
  done
  if [ "$has_myket_key" = false ] && [ -f "$HOME/.gradle/gradle.properties" ] &&
      grep -Eq '^[[:space:]]*myketRsaKey[[:space:]]*=[[:space:]]*[^[:space:]#]+' "$HOME/.gradle/gradle.properties"; then
    has_myket_key=true
  fi
  if [ "$has_myket_key" = false ]; then
    echo "FAIL: myketRsaKey is missing or empty; set it in ~/.gradle/gradle.properties, ORG_GRADLE_PROJECT_myketRsaKey, or -PmyketRsaKey" >&2
    exit 1
  fi
fi
out_root=${STORE_BUILDS_DIR:-$HOME/store-builds/keyboard}/$store
wt=$(mktemp -d /tmp/keyboard-store.XXXXXX)
cleanup() { git -C "$repo" worktree remove --force "$wt" >/dev/null 2>&1 || rm -rf "$wt"; }
trap cleanup EXIT
git -C "$repo" fetch -q origin
git -C "$repo" worktree add -q --detach "$wt" "$ref"
cd "$wt"
[ -f "$repo/local.properties" ] && cp "$repo/local.properties" .  # sdk.dir
echo "building $(git log --oneline -1)"

./gradlew "${gradle_args[@]}" --no-daemon -q :dictation:testDebugUnitTest :keyboard:testDebugUnitTest :keyboard:$task
apk=keyboard/build/outputs/apk/$store/keyboard-$store.apk
[ -f "$apk" ] || { echo "no signed store APK: is ~/.mirza/signing/qalam.properties present?" >&2; exit 1; }

sdk=${ANDROID_HOME:-$(grep -oP '^sdk.dir=\K.*' local.properties 2>/dev/null || echo "$HOME/Android/Sdk")}
tools=$(ls -d "$sdk"/build-tools/*/ | sort -V | tail -1)
# Prove the store rules on the finished build, not on the source.
bc=keyboard/build/generated/source/buildConfig/$store/app/getmirza/keyboard/BuildConfig.java
grep -q 'IN_APP_UPDATE = false' "$bc" || { echo "FAIL: the store build still has in-app update on" >&2; exit 1; }
grep -q 'UPDATE_CHANNEL = "stable"' "$bc" || { echo "FAIL: the store build is not on the stable channel" >&2; exit 1; }
grep -q "STORE = \"$store\"" "$bc" || { echo "FAIL: the build is not marked as the $store build" >&2; exit 1; }
perms=$("$tools"aapt2 dump permissions "$apk")
if grep -q REQUEST_INSTALL_PACKAGES <<<"$perms"; then echo "FAIL: the store APK asks to install packages" >&2; exit 1; fi
tree=$("$tools"aapt2 dump xmltree --file AndroidManifest.xml "$apk")
if grep -q 'app\.getmirza\.qalam\.UpdateReceiver' <<<"$tree"; then
  echo "FAIL: the store APK still has the update receiver" >&2; exit 1
fi
# Payment: each store build carries only its own store's library, and no store build links to the site's payment page
# (Cafe Bazaar's rule, ticket 3518329: a digital product of the Bazaar build is paid only through Bazaar).
dex=$(unzip -p "$apk" 'classes*.dex' | strings)
if grep -q 'getmirza\.ir/dashboard/billing' <<<"$dex"; then echo "FAIL: the store APK links to the site's payment page" >&2; exit 1; fi
if [ "$store" = bazaar ]; then
  grep -q 'ir/cafebazaar/poolakey/Payment' <<<"$dex" || { echo "FAIL: the Bazaar APK has no Bazaar billing" >&2; exit 1; }
  grep -q 'BazaarSubscriptionActivity' <<<"$tree" || { echo "FAIL: the Bazaar APK has no purchase screen" >&2; exit 1; }
  if grep -q 'ir/myket/billingclient' <<<"$dex"; then echo "FAIL: the Bazaar APK carries Myket billing" >&2; exit 1; fi
else
  grep -q 'ir/myket/billingclient/IabHelper' <<<"$dex" || { echo "FAIL: the Myket APK has no Myket billing" >&2; exit 1; }
  grep -q 'MyketSubscriptionActivity' <<<"$tree" || { echo "FAIL: the Myket APK has no purchase screen" >&2; exit 1; }
  if grep -q 'ir/cafebazaar/poolakey' <<<"$dex"; then
    echo "FAIL: the Myket APK carries Bazaar's billing library" >&2; exit 1
  fi
fi
badging=$("$tools"aapt2 dump badging "$apk")
grep -q "package: name='app.getmirza.keyboard'" <<<"$badging" || { echo "FAIL: wrong package name" >&2; exit 1; }
version=$(grep -oP "versionName='\K[^']+" <<<"$badging" | head -1)
echo "$badging" | grep -E "^package:"
"$tools"apksigner verify --print-certs "$apk" | grep -m1 "certificate SHA-256"

dest="$out_root/$version"
mkdir -p "$dest"
cp "$apk" "$dest/mirza-keyboard-$store-$version.apk"
(cd "$dest" && sha256sum "mirza-keyboard-$store-$version.apk" > "mirza-keyboard-$store-$version.apk.sha256")
echo "$store APK: $dest/mirza-keyboard-$store-$version.apk"
