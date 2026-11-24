#!/usr/bin/env bash
# Speed guard for the Mirza full keyboard (spec س۸, owner 24 Nov: "the keyboard must be really fast").
# Types 225 letters on the emulator (qalam-emu running, Mirza keys open in a text field, number row on) and reads the
# keyboard's own speed meter (logcat tag MirzaSpeed). Fails when a median or worst-5% time is more than 30% (and
# 10 ms) worse than speed_baseline.txt. Usage: scripts/speed_check.sh
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
adb shell am force-stop app.getmirza.keyboard.full
adb shell ime set app.getmirza.keyboard.full/.MirzaFullKeyboardService >/dev/null
adb shell am start -a android.intent.action.SENDTO -d sms:7777 >/dev/null
sleep 5
adb shell input tap 500 1772   # the message field
sleep 4
adb logcat -c
adb shell 'for i in $(seq 1 25); do for p in "60 1215" "167 1215" "273 1375" "380 1375" "487 1535" "590 1215" "697 1375" "803 1535" "572 1693"; do input tap $p; done; done'
line=$(adb logcat -d -s MirzaSpeed | grep "char_written" | tail -1)
echo "$line"
[ -n "$line" ] || { echo "FAIL: no speed report (fewer than 200 letters reached the app?)"; exit 1; }
fail=0
while read -r name p50 p95; do
  [[ -z "$name" || "$name" == \#* ]] && continue
  got=$(echo "$line" | grep -o "$name n=[0-9]* p50=[0-9]* p95=[0-9]*")
  g50=$(echo "$got" | sed 's/.*p50=\([0-9]*\).*/\1/'); g95=$(echo "$got" | sed 's/.*p95=\([0-9]*\)/\1/')
  for pair in "p50 $p50 $g50" "p95 $p95 $g95"; do
    set -- $pair
    limit=$(( $2 * 13 / 10 > $2 + 10 ? $2 * 13 / 10 : $2 + 10 ))
    if (( $3 > limit )); then echo "WORSE: $name $1 $3 ms (baseline $2, limit $limit)"; fail=1; fi
  done
done < "$here/speed_baseline.txt"
(( fail == 0 )) && echo "OK: no measurement worse than the baseline"
exit $fail
