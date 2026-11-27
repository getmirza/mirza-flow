# Testing the Mirza full keyboard on the emulator (uln)

Reader: an agent working on a full keyboard work package. Every step below was run on 24 Nov 2026 (F1) with
`qalam-emu` (Android 15, screen 1080×1920). Coordinates are for that screen; take a screenshot if a tap misses.

## Rules

1. Use only `qalam-emu`. It is one emulator, shared by every session on uln.
2. Run `qalam-emu status` first. If it says `running` and you did not start it, another session uses it: wait and retry.
3. Use it for at most 60 minutes. Run `qalam-emu stop` when you finish, also when you fail.
4. Never install a build on a real phone and never send a build to anyone.

## 1. Build

```sh
cd fullkeyboard
./gradlew --max-workers=4 :mirza:testDebugUnitTest :mirza:assembleDebug   # → mirza/build/outputs/apk/debug/mirza-debug.apk
./gradlew --max-workers=4 :mirza:assembleRelease                           # → mirza/build/outputs/apk/release/mirza-release.apk
./gradlew --stop                                                            # when you finish
```

- The app module is `:mirza`. `:ime:app` is only the engine library.
- Use the release build for speed numbers (`speed_baseline.txt` is from a release build).
- Other sessions run `./gradlew --stop` and that kills a running build. To keep your build alive, give it its own daemon
  registry: add `-Dorg.gradle.daemon.registry.base=/tmp/<your-wp>-gradle-daemons` to every command, and stop it at the
  end with the same flag plus `--stop`.

## 2. Start the emulator and install

```sh
qalam-emu status                 # expected: "not running"
qalam-emu start 60               # expected: "booted"
adb install -r mirza/build/outputs/apk/debug/mirza-debug.apk   # expected: "Success"
```

- The debug and release builds have different signatures. To change from one to the other, run
  `adb uninstall app.getmirza.keyboard.full` first.
- After a fresh install, Android can need a few seconds before it lists the keyboard. Repeat until it is listed:
  `adb shell ime list -a -s | grep getmirza.keyboard.full`.

## 3. Select the keyboard

```sh
adb shell ime enable app.getmirza.keyboard/app.getmirza.qalam.FlowKeyboardService
adb shell ime set app.getmirza.keyboard/app.getmirza.qalam.FlowKeyboardService
```

Expected: `selected for user #0`.

## 4. Open a text field

```sh
adb shell am start -a android.intent.action.SENDTO -d sms:7777   # Messages, new message to 7777
adb shell input tap 500 1772                                       # the message field; the keyboard opens
```

- The first open after an install is voice mode (big blue microphone). Tap the keyboard key at the top left,
  `adb shell input tap 115 1003`, to get the keys. The keyboard then reopens in keys. («⋯» is at the top right:
  `adb shell input tap 965 1003`.)
- Back gesture: `adb shell input swipe 0 1500 500 1500 200` (from the left edge, over the keyboard) and
  `adb shell input swipe 0 600 500 600 200` (above it). `adb shell dumpsys input_method | grep -m1 mInputShown` says
  whether the keyboard is still shown.
- If "System UI isn't responding" shows (the server is busy), tap «انتظار» (wait): `adb shell input tap 750 1092`.
- To empty the field: `adb shell input keycombination 113 29; adb shell input keyevent 67` (select all, delete).

## 5. Type

Persian keys, number row on (row y: digits 1140, letters 1280 / 1420 / 1560, space bar 1700). Example «سلام»:

```sh
adb shell input tap 167 1420   # س
adb shell input tap 487 1420   # ل
adb shell input tap 590 1420   # ا
adb shell input tap 908 1420   # م
adb shell input tap 524 1700   # space
```

Expected: the word is in the field and the top bar shows up to 3 suggestions.

## 6. Swipe

`input swipe` has only two points. Use `motionevent` for a path through several keys (here س → ل → ا → م):

```sh
adb shell 'input motionevent DOWN 167 1420; for x in 220 280 340 400 460 487 520 560 590 650 720 800 870 908; do input motionevent MOVE $x 1420; done; input motionevent UP 908 1420'
```

Expected (seen on 24 Nov): «سلام» is written, suggestions «سلام / سیم / زن».

## 7. Read the speed meter (`MirzaSpeed`)

The keyboard writes one summary line every 200 letters.

```sh
adb logcat -c
# type at least 200 letters, or run the speed guard in your emulator session:
scripts/speed_check.sh
adb logcat -d -s MirzaSpeed
```

Example line (release build, 24 Nov, 1.0.14):
`MirzaSpeed: key_reaction n=297 p50=87 p95=214; char_written n=200 p50=95 p95=205; suggestions n=170 p50=0 p95=2; ...`
`speed_check.sh` exercises the default Persian keys, then checks typing integrity, lifecycle timings and frame deadlines.
[SPEED.md](SPEED.md) documents the fixture, verified release task and physical-phone procedure.

## 8. Screenshots and logs

```sh
adb exec-out screencap -p > /tmp/<name>.png
adb logcat -d | grep -i "FATAL\|<your tag>"
adb shell run-as app.getmirza.keyboard.full ls files     # app files (debug build only)
```

## 9. Finish

```sh
qalam-emu stop      # expected: "stopped"
qalam-emu status    # expected: "not running"
```
