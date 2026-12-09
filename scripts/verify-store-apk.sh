#!/usr/bin/env bash
# Release gate for the store builds of the FULL keyboard (Cafe Bazaar, Myket). Owner's order (9 Dec 2026): every
# release is tested and checked for this before it goes to a store.
#
# Usage: scripts/verify-store-apk.sh <apk> <bazaar|myket> [versionName versionCode]
#   Without the version, it is read from fullkeyboard/mirza/build.gradle of this checkout.
#
# Everything is read from the finished, signed APK (dexdump, aapt2, apksigner), never from the source. Every check is
# run and printed as PASS or FAIL; the exit code is 1 when any check fails. It never prints a key.
# The Gradle store build runs it after :mirza:assembleRelease (-Pstore=...): see checkStoreApk in fullkeyboard/mirza/build.gradle.
# Documented in keyboard/UPDATES.md, section "Store release gate".
set -euo pipefail
export LC_ALL=C  # byte-wise text tools: dexdump output mixes MUTF-8 and binary

usage() { echo "usage: $0 <apk> <bazaar|myket> [versionName versionCode]" >&2; exit 2; }
[ $# -eq 2 ] || [ $# -eq 4 ] || usage
apk=$1
store=$2
case "$store" in bazaar|myket) ;; *) usage ;; esac
[ -f "$apk" ] || { echo "FAIL: no APK at $apk" >&2; exit 2; }

repo=$(cd "$(dirname "$0")/.." && pwd)
if [ $# -eq 4 ]; then
  want_name=$3
  want_code=$4
else
  gradle="$repo/fullkeyboard/mirza/build.gradle"
  want_name=$(sed -n "s/^ *versionName '\([^']*\)'.*/\1/p" "$gradle" | head -1)
  want_code=$(sed -n 's/^ *versionCode \([0-9][0-9]*\).*/\1/p' "$gradle" | head -1)
fi
[[ -n "$want_name" && "$want_code" =~ ^[0-9]+$ ]] || { echo "FAIL: no expected versionName/versionCode" >&2; exit 2; }

# The certificate every store release is signed with (1.0.35, 1.0.37): Android refuses an update signed otherwise.
want_signer=43293f45988cbcce30349cd0cae1b09069ecd4d9bd4cceb51a67e4f31523663f
pkg=app.getmirza.keyboard
plan_skus=(dictation_1h_monthly dictation_5h_monthly dictation_10h_monthly)

sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
for props in "$repo/fullkeyboard/local.properties" "$repo/local.properties"; do
  [ -n "$sdk" ] && break
  [ -f "$props" ] && sdk=$(sed -n 's/^sdk\.dir=//p' "$props")
done
sdk=${sdk:-/opt/android-sdk}
tools=$(ls -d "$sdk"/build-tools/*/ 2>/dev/null | sort -V | tail -1)
for tool in aapt2 apksigner dexdump; do
  [ -x "$tools$tool" ] || { echo "FAIL: $tool not found under $sdk/build-tools" >&2; exit 2; }
done

work=$(mktemp -d "${TMPDIR:-/tmp}/verify-store-apk.XXXXXX")
trap 'rm -rf "$work"' EXIT
unzip -q -o "$apk" 'classes*.dex' -d "$work/dex"
# The code of every class: class descriptors, static values (BuildConfig) and each method's instructions.
for dex in "$work"/dex/classes*.dex; do "${tools}dexdump" -d "$dex" 2>/dev/null; done > "$work/dump"
# One line per instruction that names a string or a class, prefixed by the method it is in: "<method> :: <instruction>".
awk '/^[0-9a-f]+: +\|\[[0-9a-f]+\] /{m=$3} /\|[0-9a-f]+: /&&m!=""{print m " :: " substr($0, index($0,"|"))}' "$work/dump" \
  | grep -aE 'const-string|L[a-z]' > "$work/code" || true
cat "$work"/dex/classes*.dex > "$work/dexbytes"  # MUTF-8: a Persian (BMP) string has the same bytes as in UTF-8
"${tools}aapt2" dump badging "$apk" > "$work/badging" 2>/dev/null || true
"${tools}aapt2" dump permissions "$apk" > "$work/permissions" 2>/dev/null || true
"${tools}aapt2" dump xmltree --file AndroidManifest.xml "$apk" > "$work/manifest" 2>/dev/null || true
signer_ok=true
"${tools}apksigner" verify --print-certs "$apk" > "$work/signer" 2>/dev/null || signer_ok=false

failed=0
check() {  # check <id> <what> <command...>: runs the command; prints PASS or FAIL.
  local id=$1 what=$2
  shift 2
  if "$@" >/dev/null 2>&1; then echo "PASS ($id) $what"; else echo "FAIL ($id) $what"; failed=1; fi
}
has_class() { grep -Fq "Class descriptor  : '$1'" "$work/dump"; }
dex_has() { grep -aFq -- "$1" "$work/dexbytes"; }
# A method whose name starts with $1 has an instruction containing $2.
code_has() { awk -v m="$1" -v s="$2" 'index($0, m) == 1 && index($0, s) { found = 1; exit } END { exit !found }' "$work/code"; }
# BuildConfig of the app: the value line after the field's name, exactly.
build_config() {
  awk -v f="$1" "/Class descriptor  : 'Lapp\\/getmirza\\/keyboard\\/BuildConfig;'/{c=1; next} c&&/Class descriptor/{c=0} \
    c&&/name +: '/{n=\$0; sub(/.*name +: '/, \"\", n); sub(/'.*/, \"\", n)} c&&n==f&&/value +: /{v=\$0; sub(/.*value +: /, \"\", v); print v; exit}" "$work/dump"
}
build_config_is() { [ "$(build_config "$1")" = "$2" ]; }
manifest_has() { grep -Fq "$1" "$work/manifest"; }
not() { ! "$@"; }

echo "== $apk ($store, want $want_name / $want_code)"

# (a) The offline Persian engine (tinyasr, Shenava Rizeh 1.5) is inside the app; phones are arm64.
lib_size=$({ unzip -Z -l "$apk" lib/arm64-v8a/libqalam_tinyasr.so 2>/dev/null || true; } | awk 'NR==1{print $4}')
check a "lib/arm64-v8a/libqalam_tinyasr.so present (${lib_size:-0} bytes)" test "${lib_size:-0}" -gt 100000

# (b) The Persian offline list offers Rizeh 1.5 as its default and labels it «پیشنهادی».
check b1 "OfflineModels catalog holds the id rizeh-v15" code_has 'app.getmirza.qalam.OfflineModels.<clinit>' '"rizeh-v15"'
check b1 "OfflineModels catalog holds its folder models/shenava-rizeh-v15" code_has 'app.getmirza.qalam.OfflineModels.<clinit>' '"models/shenava-rizeh-v15"'
rizeh_refs=$(awk 'index($0, "app.getmirza.qalam.OfflineModels.<clinit>") == 1 && index($0, "\"rizeh-v15\"")' "$work/code" | wc -l)
check b2 "rizeh-v15 is named twice in the catalog: its entry and the Persian default ($rizeh_refs)" test "$rizeh_refs" -ge 2
check b3 "the catalog's label «پیشنهادی» is in an OfflineModels label" code_has 'app.getmirza.qalam.OfflineModels.all$lambda$' '"پیشنهادی"'
check b4 "the tinyasr runtime (ModelRuntime.TINYASR) is in the code" code_has 'app.getmirza.qalam.ModelRuntime.<clinit>' '"TINYASR"'
check b5 "the tinyasr engine's Java side is in the code" dex_has qalam_tinyasr

# (c) Package and version.
check c1 "package $pkg, versionName $want_name, versionCode $want_code" \
  grep -Fq "package: name='$pkg' versionCode='$want_code' versionName='$want_name'" "$work/badging"
check c2 "BuildConfig VERSION_NAME and VERSION_CODE match" \
  bash -c "[ \"\$1\" = '\"$want_name\"' ] && [ \"\$2\" = '$want_code' ]" _ "$(build_config VERSION_NAME)" "$(build_config VERSION_CODE)"

# (d) The same signer as the previous releases, and one signer only.
# apksigner 36 prints "Signer #1 certificate SHA-256 digest: …", 37 "V2 Signer: certificate SHA-256 digest: …".
signers=$(sed -n 's/^.*[Ss]igner.* certificate SHA-256 digest: //p' "$work/signer" | sort -u)
check d "signature valid, single signer ${want_signer:0:8}…${want_signer: -5}" \
  bash -c "$signer_ok && [ \"\$1\" = '$want_signer' ]" _ "$signers"

# (e) A store build: no self-update, the stable channel, marked as this store, not a debug build.
check e1 "BuildConfig IN_APP_UPDATE=false" build_config_is IN_APP_UPDATE false
check e2 "BuildConfig STORE=\"$store\"" build_config_is STORE "\"$store\""
check e3 "BuildConfig UPDATE_CHANNEL=\"stable\"" build_config_is UPDATE_CHANNEL '"stable"'
check e4 "BuildConfig DEBUG=false" build_config_is DEBUG false
if [ "$store" = myket ]; then
  # Myket's public RSA key is packaged (checked by shape only; never printed).
  check e5 "BuildConfig MYKET_RSA_KEY is set" \
    bash -c '[[ "$1" =~ ^\"[A-Za-z0-9+/=]{100,}\"$ ]]' _ "$(build_config MYKET_RSA_KEY)"
fi

# (f) The store installs updates itself: the app must not ask to install packages or carry its own installer receivers.
check f1 "no REQUEST_INSTALL_PACKAGES / UPDATE_PACKAGES_WITHOUT_USER_ACTION" \
  not grep -Eq 'REQUEST_INSTALL_PACKAGES|UPDATE_PACKAGES_WITHOUT_USER_ACTION' "$work/permissions" "$work/manifest"
awk '/^ *E: /{e=$2} e=="receiver" && /android:name\(/{print}' "$work/manifest" > "$work/receivers"
check f2 "no update or install receiver of the app ($(wc -l < "$work/receivers") receivers)" \
  not grep -Eq '"app[.]getmirza[.][A-Za-z0-9_.$]*(Update|Install)[A-Za-z0-9_$]*"' "$work/receivers"

# (g) Each store's own billing only; the three dictation plans; no coin packs for sale.
for sku in "${plan_skus[@]}"; do
  check g "plan SKU $sku in SubscriptionPlans" code_has 'app.getmirza.keyboard.SubscriptionPlans.<clinit>' "\"$sku\""
done
check g "no «خرید سکه» (buy coins) string in the code" not dex_has 'خرید سکه'
if [ "$store" = myket ]; then
  check g "Myket billing (ir/myket/billingclient/IabHelper) present" has_class 'Lir/myket/billingclient/IabHelper;'
  check g "MyketSubscriptionActivity in the manifest" manifest_has app.getmirza.keyboard.billing.MyketSubscriptionActivity
  check g "Myket billing permission" grep -Fq ir.mservices.market.BILLING "$work/permissions"
  check g "the Myket purchase screen sells no CoinPacks" not code_has app.getmirza.keyboard.billing.MyketSubscriptionActivity 'Lapp/getmirza/keyboard/CoinPacks;'
  check g "the Myket purchase screen sells the plans (SubscriptionPlans)" code_has app.getmirza.keyboard.billing.MyketSubscriptionActivity 'Lapp/getmirza/keyboard/SubscriptionPlans;'
  check g "no Bazaar billing (Poolakey)" not grep -Eq "Class descriptor  : 'Lir/cafebazaar/poolakey/" "$work/dump"
  check g "no Bazaar purchase screen" not manifest_has BazaarSubscriptionActivity
else
  check g "Bazaar billing (Poolakey) present" has_class 'Lir/cafebazaar/poolakey/Payment;'
  check g "BazaarSubscriptionActivity in the manifest" manifest_has app.getmirza.keyboard.billing.BazaarSubscriptionActivity
  check g "the Bazaar purchase screen sells no CoinPacks" not code_has app.getmirza.keyboard.billing.BazaarSubscriptionActivity 'Lapp/getmirza/keyboard/CoinPacks;'
  check g "no Myket billing" not grep -Eq "Class descriptor  : 'Lir/myket/billingclient/" "$work/dump"
  check g "no Myket purchase screen or permission" not grep -Fq -e MyketSubscriptionActivity -e ir.mservices.market.BILLING "$work/manifest" "$work/permissions"
fi

# (h) A store build never sends the person to the site's payment page (Cafe Bazaar ticket 3518329).
check h "no getmirza.ir/dashboard/billing link" not dex_has getmirza.ir/dashboard/billing

# (i) No hardware feature narrows the store's device list by mistake (Cafe Bazaar, 9 Dec 2026: a required
# android.hardware.faketouch limited 1.0.38 to faketouch devices). Read from aapt2 badging, the features a store sees,
# including those implied by a permission. Other required features are printed as WARN, they do not fail the gate.
sed -n "s/^ *uses-feature: name='\([^']*\)'.*/\1/p" "$work/badging" | sort -u > "$work/features-required"
check i "android.hardware.faketouch is not a required feature" \
  bash -c "grep -q '^package: ' \"\$1\" && ! grep -Fxq android.hardware.faketouch \"\$2\"" _ "$work/badging" "$work/features-required"
while read -r feature; do
  [ "$feature" = android.hardware.faketouch ] && continue
  reason=$(sed -n "s/^ *uses-implied-feature: name='$feature' reason='\(.*\)'$/, implied: \1/p" "$work/badging" | head -1)
  echo "WARN (i) required uses-feature $feature$reason"
done < "$work/features-required"

if [ "$failed" -ne 0 ]; then echo "RESULT: FAIL ($apk is not a releasable $store build)"; exit 1; fi
echo "RESULT: PASS ($store $want_name / $want_code)"
