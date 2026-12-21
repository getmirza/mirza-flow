# Full keyboard speed

F2 covers spec rows س۱–س۸ and پ۱۱. The emulator runs Android 15 at 1080×1920 and 60 Hz with SwiftShader on `uln`. All emulator timings below use signed release APKs. The emulator is useful for detecting regressions under the same workload. The spec's device budgets are verified on physical phones.

## Emulator measurements

Before is the parent release `c2aab171`; after is this branch. All runs are from 26 November 2026, with `speed_check.sh --measure`. Each entry gives ms unless shown as a percentage, as the lowest and highest value over the runs. The host was busy with other builds during every run (load 12 to 50 on 20 cores).

| Row | Workload and measurement | Before (6 runs) | After (2 full runs) | Budget on phones |
|---|---|---:|---:|---|
| س۱ | Legacy 225 taps, touch event to IME draw callback, p50 / p95 | 78–91 / 193–274 | 47–66 / 128–171 | <30 / <50 |
| س۲ | Legacy workload, touch event to editor handoff, p50 / p95 | 88–103 / 184–248 | 28–35 / 117 | <50 p50 to first displayed letter |
| س۲ | 200 paced taps in 20 seconds, exact editor output | Failed in all 4 runs that reached it | **Failed in both runs (2 and 1 letters out of place)** | Zero dropped, reordered or extra characters |
| س۳ | Legacy workload, computation and strip update, p50 / p95 | 1 / 2–10 | 1 / 3–7 | <100 from tap to visible suggestions |
| س۴ | First keys-mode show after app process restart, IME start-view to draw | 22, 33, 46, 65 | 23, 41 | <1,000 from first field tap after reboot |
| س۴ | Five warm shows, IME start-view to draw, p50 / p95 | 11–16 / 14–51 | 13–16 / 16 | <300 from field tap |
| س۵ | Five switches each direction, mode change to IME draw, p50 / p95 | 4–11 / 16–19 | 11 / 17–21 | <150 from tap |
| س۶ | Typing, Android graphics deadline misses (5 runs before) | 91.03–98.25% | 79.26–79.64% | <1% |
| س۶ | Swiping, Android graphics deadline misses (5 runs before) | 78.11–94.77% | 67.38–67.98% | <1% |
| س۷ | Mirza, Gboard and Samsung side by side | Owner phone required | Owner phone required | Mirza at least as fast in س۱–س۴ |
| س۸ | Release gate | Legacy timing script was optional | `:mirza:checkReleaseSpeed` (below) | Candidate fails on out-of-band metrics, missing samples or changed typed sequence |
| پ۱۱ | End-to-end typing speed | See س۱–س۶ | See س۱–س۶ | All speed criteria above |

The six "before" runs: three of the parent release as built, and three (M1, M2, M3) of the parent with only the per-sample speed log of this branch added, so that single opens and switches can be read. The "after" runs were made before the last one-line change (asking for the window insets after the voice panel is built); that line is not on the typing path.

### Where the new baseline rows come from

`speed_baseline.txt` keeps its three old rows and their rule (30% or 10 ms). The five new rows are taken from the parent's repeated runs: the value is the median, and the allowance is the range between the lowest and the highest run, never less than 10 ms. A rerun of the parent therefore passes its own baseline. The comments in the file name the runs and list each value.

Two consequences of the measured spread:

- **The two frame rows cannot fail on this emulator.** The parent misses 91–98% of typing frames and 78–95% of swiping frames from run to run. Median plus range is above 100% for both. They stay in the file so that the gate still demands the samples; a real check of س۶ needs a phone.
- **`open_cold` is wide** (46 ms, allowed up to 89 ms): it is one sample a run and ranged from 22 to 65 ms.

After this branch is merged, take the rows again from its own release (typing was 79%, swiping 68%): that tightens them. Tightening needs no approval; loosening does.

What the numbers show:

- **Press feedback in the keyboard's own window (س۱, س۲, س۶).** Key reaction p50 went from about 80 ms to 47–66 ms, the letter handoff p50 from about 88 ms to 28–35 ms, and typing frame misses from 91–96% to 79%. This is the only measured gain of this work.
- **Voice panel built on its first show (س۴, س۵).** No measurable change: opens and switches are inside the noise. The open marker starts at start-view, so it does not include building the views. The gain, if any, is not shown by these numbers.
- **The first sample after a new install is not usable.** Two runs right after `adb install` logged a first open of 62 and 219 ms.
- **No absolute budget is met on the emulator.** Software graphics make almost every frame late. Phone numbers are still needed (below).

### Fixed defect: letters landed out of place in fast typing (س۲)

At 10 taps per second, a few letters were not written where they were typed: «سلام» became «سلم» and its «ا» was found after the last word. All 200 characters arrived. This happened in the parent release too (7 letters in its run, 1 and 2 in two runs of F2).

Cause (confirmed with a test and a log): `AnySoftKeyboardSuggestions.onUpdateSelection` expected one cursor report per edit and forgot the expectation at the first report. When two letters were typed before the app's reports came back, a late report was taken as the person moving the cursor inside the word. Fix (S2, `fix/full-keyboard-fast-typing-order`): the engine keeps the cursor places its own edits lead to (`ExpectedSelection`) and takes their late reports for its own. Details: `keyboard/progress/S2.md`; tests: `MirzaFastTypingOrderTest`.

Gate with the fix (26 November, `:mirza:checkReleaseSpeed`, 3 runs): 1 run passed, with all 200 characters in order and every measurement inside the baseline allowances. 2 runs stopped before the text check, because the tap injector's own pace check failed on the busy host (one tap 226 ms late; p95 jitter 79 ms). That is the fixture, not the keyboard: run the gate again when it happens. The exact-text check stays as it is.

The parent app emitted no separate open and switch samples. Its numbers come from the meter's summary line (six opens, ten switches); the 33 ms process-restart open was observed separately. Opening samples in the gate now record individual draws. The IME markers exclude any app start and graphics presentation time outside the marked interval. The existing keys marker can be replaced by an up event before the next draw. Character handoff precedes editor rendering. Suggestion processing time excludes its 80 ms scheduling delay and presentation. These distinctions matter when judging the absolute budgets.

### Fixed defect in the gate: Android unselected the keyboard after the stop (K2, 27 November)

The gate stopped with "the keyboard did not open in the benchmark draft within 30 s" (27 November, after the
parentheses work). Cause, found on the emulator: for the cold open the gate runs `am force-stop` on the keyboard
and then `ime set`. About 0.1 s after the stop, Android selects another keyboard (Gboard) in place of the stopped
one (measured three times of three: 96, 103 and 109 ms). An `ime set` that reached the emulator before that moment
was lost. Gboard then opened in the draft, "a keyboard is shown" was true, and the gate waited for a Mirza process
that never started. Whether the run failed was a race between two commands; it did not depend on the build. In a
check with one tap and no second try, two opens of five failed, both with Gboard selected.

Fix (`select_keyboard` in `speed_guard.py`): after the stop the gate waits for Android's change, selects the
keyboard, and goes on only when it has stayed selected for a second. Checked on the emulator: stop, select and open
six times, six opened. When the keyboard still does not open, the message now names the selected keyboard and says
whether any keyboard is shown.

The gate takes the keyboard from the build itself: it reads the APK's manifest (`aapt2 dump xmltree`, from the
newest installed build-tools) and takes the one service that answers `android.view.InputMethod`, as app id and class
name. No id and no class name is fixed in the script, so it followed the change from
`app.getmirza.keyboard.full/.MirzaFullKeyboardService` to `app.getmirza.keyboard/app.getmirza.qalam.FlowKeyboardService`
(seen in the runs of 27 November below: "Keyboard under test: app.getmirza.keyboard/app.getmirza.qalam.FlowKeyboardService").
A build with no keyboard or with two stops the gate. `--measure` (no APK) measures the selected Mirza keyboard, or the
only one installed.

Gate with the fix, on the build before the one-keyboard change (app id `app.getmirza.keyboard.full`, base `aba6516b`;
27 November 2026, `:mirza:checkReleaseSpeed`, one run in a fresh session, release APK SHA-256 `42f5d8aa…762435`): passed. This is the first release run that reached the
comparison with the baseline. Tap pace: mean gap 100.08 ms, p95 jitter 18 ms. Host load about 13 to 25.

| Measurement | p50 / p95 (ms) or share | Baseline limit |
|---|---:|---|
| key_reaction | 63 / 170 | inside |
| char_written | 18 / 116 | inside |
| suggestions | 1 / 4 | inside |
| open_cold | 23 | inside |
| open_warm | 9 / 16 | inside |
| switch | 10 / 17 | inside |
| typing_slow | 88.42% | inside |
| swiping_slow | 75.00% | inside |
| 10 taps a second | all 200 characters in order | exact |

The run before the fix on the same day (base commit `aba6516b`) got past the open by chance and was refused by the
tap injector's own pace check (p95 jitter 52 ms on a host at load 15 to 27): the fixture, not the keyboard.

#### After the one-keyboard change (app id `app.getmirza.keyboard`): no valid run yet

`:mirza:checkReleaseSpeed` was run nine times on the merged build (27 November 2026, 06:00 to 06:56 UTC, release APK
SHA-256 `11332afd…2342290a`, each in its own session). None reached the comparison with the baseline, so the numbers
of the table above are **not** re-recorded for the new id. No limit was changed. What stopped each run:

| Run | Stopped by | Kind |
|---|---|---|
| 1 | another session stopped the Gradle daemons | host |
| 2 | install refused: a newer test build (version code 38) was on the emulator; uninstalled (`EMULATOR_TESTING.md`) | fixture |
| 3, 4 | "System UI isn't responding" dialog covered the draft after the boot; no keyboard could open | host load 40 to 54 |
| 5, 6 | the keyboard was on the English keys (left so by a hand check in between; set back to Persian); the taps did not write the expected text | fixture |
| 7 | install refused: another session had installed a differently signed build; uninstalled | fixture |
| 8, 9 | the tap injector's own pace check: p95 jitter 48 ms and 63 ms (limit: the 10 taps a second must be kept) | host load 27 to 39 |

In every run that installed, the gate printed "Keyboard under test: app.getmirza.keyboard/app.getmirza.qalam.FlowKeyboardService",
selected it and (runs 5, 6, 8 and 9) opened it. Changes from these runs: the failure message names the window in front; and
when that window is Android's not-responding dialog for an app **other than the keyboard under test**, the gate answers
«wait» and goes on (runs 8 and 9 passed the open this way). The keyboard's own dialog is never answered.

Parts measured in runs 8 and 9 before the pace check refused them (not a gate result; the frame shares and the
10 taps a second were not reached):

| Measurement | Run 8, p50 / p95 (ms) | Run 9, p50 / p95 (ms) |
|---|---:|---:|
| key_reaction | 64 / 180 | 59 / 154 |
| char_written | 65 / 169 | 57 / 146 |
| suggestions | 1 / 5 | 1 / 5 |
| open_cold | 73 | 53 |
| open_warm | 18 / 46 | 13 / 16 |
| switch | 5 / 36 | 10 / 50 |

Next: run the gate once while no other Gradle build runs on `uln` (load under about 15), in a fresh session.

### Before trace

`adb shell atrace --async_start -c -b 65536 gfx input view wm am sched binder_driver dalvik` while running the legacy workload against the parent release, then `adb shell atrace --async_stop -z`. The trace includes 225 DOWN and 225 UP dispatches. For PID 3572, nested trace sections had these durations. Totals overlap.

| Slice | Count | p50 (ms) | p95 (ms) |
|---|---:|---:|---:|
| Main thread traversal | 383 | 84.06 | 167.26 |
| Main thread draw of the key preview popup window | 312 | 25.50 | 102.63 |
| Main thread draw of the IME window | 354 | 8.15 | 90.08 |
| RenderThread eglSwapBuffersWithDamageKHR | 666 | 13.78 | 91.30 |
| Main thread record view draw commands | 666 | 0.26 | 1.54 |
| Main thread dispatch DOWN / UP | 225 each | 1.45 / 0.97 | 70.77 / 69.35 |

The preview had its own transparent surface. The trace showed two surfaces synchronizing through the same RenderThread. The canvas that paints the bubble now draws in the IME decor. Opening directly in keys also defers building the hidden voice panel; an empty frame keeps its place. No after trace was taken.

Since 21 Dec 2026 the bubble is a shape painted by the overlay itself (a round box, or the iPhone-like balloon), one look per layout template from the table `MirzaKeyPreviewStyles`; the theme's drawable is no longer used. It is removed in the same call that reports the release (no 70 ms wait, no fade), and a released bubble's object is kept for the next press, so a press allocates nothing new. Not measured on a phone yet.

## Release procedure

On `uln`, run from the candidate commit in the full keyboard Gradle project.

```sh
cd fullkeyboard
./gradlew :mirza:testDebugUnitTest :mirza:checkReleaseSpeed
```

Use the release's Gradle properties, including `-PupdateChannel=beta` or `-Pstore` when applicable. The gate assembles the release, checks that the shared emulator is free, starts it through `qalam-emu`, installs that APK and prints its SHA-256. It stops any emulator session it started. Publishing uses that same APK only after the command exits successfully. See [UPDATES.md](UPDATES.md#6-publishing-later-only-after-the-owners-منتشر-کن).

The emulator fixture is the unmodified Persian layout at the default height, number row on, portrait 1080×1920 on API 35. Keep it signed out with an unsent synthetic Messages draft to `7777`. The gate uses the existing 225-tap workload for comparable legacy metrics. It then injects «سلام » 40 times with 100 ms between scheduled starts and checks the complete draft text. It measures graphics deadlines separately for that burst and 15 repeated swipes through the shared Persian letter row. The first open follows an IME process stop. Five warm opens and five switches in each direction exercise the same field. The scripts use Python 3, Java 21 and the Android SDK platform 36 and the newest installed build tools on `uln`.

The gate finds the two mode buttons by their accessibility names and waits for the keyboard's window, so it does not depend on fixed positions or pauses. It taps the draft field again when Messages was not ready for the first tap. The emulator stopped three times on 26 November after three or four back-to-back runs in one session (once killed for memory at its 6 GB limit), so run the gate in a fresh session, one run a session. The full `:mirza:checkReleaseSpeed` path was run once on the final build (26 November, 16:53 UTC): it built the release, started the emulator, installed the APK, printed its SHA-256, measured, refused the run because the 10 taps a second could not be kept (p95 jitter 61 ms), stopped the emulator and failed the Gradle task. That run is not a valid measurement: another agent changed the same emulator session by mistake while it ran. The comparison with the baseline has not been reached in a release run yet, and cannot be while the typed text is wrong (the text is checked first). All numbers above come from `--measure` runs.

For the three original rows the timing tolerance is the larger of 30% or 10 ms, as in the original check, and they retain their published values. Each newer row has its own allowance in the file (above). Existing baselines are not raised to pass a candidate. Failures and raw diagnostic logs go to `fullkeyboard/mirza/build/reports/speed/`. An unavailable fixture, insufficient sample count, wrong typed sequence or out-of-band measurement exits nonzero. An existing owned emulator session can be measured with `fullkeyboard/scripts/speed_check.sh --measure`. Use the gated Gradle task for publication.

### The next-word model is not in the emulator gate (1.0.36)

The release APK carries the model's engine for arm64 phones only; the emulator is x86_64. So `checkReleaseSpeed` measures the keyboard with the word tables alone and prints «Next-word model: NOT measured» before its result (`speed_guard.model_note`). The model's time comes from phones, as two usage events (numbers and the ABI only; none from a private keyboard or without usage consent):

- `full_lm_speed_gate`: the loader's gate once per model file and install: `result`, `p50_ms`, `p95_ms`, `max_ms`, `slow_count`, `abi`. Up to 1.0.41 it timed 100 single model runs; from card 31JOTgnz it times 100 whole answers (below).
- `full_lm_speed`: the first 100 real answers of each keyboard start: `runs`, `p50_ms`, `p95_ms`, `max_ms`, `abi`.
- `full_lm_no_engine` (once per install, 32-bit phones) and `full_lm_tries_exhausted` (once per file).

Read them in Rybbit (the keyboard app's site, custom events) or in its ClickHouse `events` table by `event_name`. A phone's speed gate log line is also in `adb logcat -s MirzaNextWordLm`.

### The gate times the keyboard's own question (card 31JOTgnz, 10 Dec 2026)

Phones showed the gate at 3 to 10 ms p95 while `full_lm_speed` was about 27 ms p95 (46 events, 13 phones, all above 20 ms; a peer session's count, not checked again here). The gate times one model run; one answer is the whole word search (a read of the words before, then up to five beam steps). The gate now also types a fixed everyday text letter by letter (`MirzaNextWordLm.GATE_TEXT`, no person's text) and times `Engine.predict` after each letter and each space, with the words before read as the service reads them (`MirzaNextWordLm.replay`). That is the call `full_lm_speed` times.

**Decision (owner via coordinator, 10 Dec 2026):** the on/off decision keeps its single-run measure and its 20 ms p95 limit (`MirzaNextWordLm.on`), so no phone loses the model in this release. The whole-answer measure is telemetry only: once per measured gate, sent beside the real answers in `full_lm_speed` as `gate_lookup_p50_ms`, `gate_lookup_p95_ms`, `gate_lookup_max_ms`. Tests: `theOnOffGateKeepsItsPerRunMeasureAndItsLimit`, and slow (fast) whole answers neither switch the model off nor keep it on.

Where the time goes (JVM on `uln`, the gate's 200 questions, CPU time per answer; the host had load 50 to 70, so wall times were not usable):

| Stage | Share before |
|---|---:|
| Model runs (ONNX Runtime) | 56% |
| Word-end log-sum over 16,000 pieces (`logSumExp`) | 30% |
| Copies of the cache in and out of the model, masks, beams | 14% |

Inside the model runs the largest single operation is the 16,000-piece output layer (17% of kernel time); the rest is spread over about 100 small operations (cache concatenation 13%, reshaping 20%). An answer after a space (new words before) costs about 28 ms CPU on `uln`, one after a letter about 16 ms; the slowest 5% are the answers after a space.

Changes, all with unchanged answers (golden cases 298/300 before and after; the gate's 200 questions give identical words and log-probabilities):

- The log-sum skips pieces more than 30 below the best (each adds under e^-30).
- The model reads its cache from and writes its outputs into native buffers kept between runs (ONNX Runtime's pinned outputs); only the rows and each beam's own cache are copied out. Before, every run copied the caches (about 1.5 MB each, 4 times) onto the heap, which Android's collector has to clear.

Result on `uln` (JVM, CPU per answer, 3 runs of 200): 22.0 to 22.9 ms before, 17.7 to 21.0 ms after. On the emulator (debug APK, its x86_64 engine, 2 runs each, host load 55 to 66) the gate read p95 234 and 253 ms before, 147 and 420 ms after: the busy host dominates (the old one-run gate read 135 ms there, against 3 to 10 ms on phones). **Not shown: a p95 under 20 ms.** Phones' `full_lm_speed` after this build is the measure.

Tried and dropped: reading only a new word's pieces on the kept cache. The model quantizes each run's input as a whole, so this changes the numbers (golden 289/300, under the test's 97%). Two engine threads gave identical answers but no clear gain on the busy host.

## Physical phones and comparison (س۱–س۷, پ۱۱)

Run the same protocol on the owner's phone and a mid-range Android phone. On the owner's phone repeat it for Mirza, Samsung Keyboard and Gboard. Record phone model, OS build, keyboard version, screen refresh rate and temperature before each run. Use the same local notes editor, Persian keyboard, typing suggestions, orientation and refresh-rate setting. Disable battery saver. Switch the keyboard before each round and alternate the order across three rounds to reduce heat and cache effects. Use synthetic text.

1. **Key reaction and displayed letters.** Mount a second phone filming at 240 fps with the finger and screen in view. In an empty note, tap 200 Persian letters in a fixed sequence. Count video frames from the first frame showing contact to the first frame showing key feedback, then to the first frame showing the new letter in the note. Convert each frame difference to ms using `difference × 1000 / camera_fps`. Sort the results. Read the median and the ceiling of `0.95 × count`. Use the interval between frames to report the timing resolution.
2. **Fast typing integrity.** In a fresh note, use a 600 bpm metronome or an Android input runner that injects touch events at 100 ms intervals on the calibrated key centers. Type 40 repetitions of «سلام » and compare the whole note, including trailing spaces, with the expected 200 characters. If a human misses the cadence, keep that attempt separate and rerun at the specified rate.
3. **Suggestions.** In the same video, type Persian words one letter at a time with at least 300 ms between taps. Count from contact to the first frame showing the updated suggestion strip. Use prefixes that change visible suggestions. Record all 200 results and their maximum. Check that the new editor character appears even if the suggestion update arrives later.
4. **Open.** Set the keyboard to keys, reboot, unlock, launch the same note, then film the first tap on its field and first frame with usable keys. Repeat on three reboots per keyboard. For the warm measurement, dismiss the keyboard using Back and reopen it in the same field ten times without rebooting or force-stopping. Record each delay from field tap to first usable keys.
5. **Mode switch.** With the note open, film ten Mirza keys-to-voice and ten voice-to-keys switches. Use no speech. Count from contact to the first frame with the new panel. Record the first keys-to-voice switch of each process separately, since it creates the view.
6. **Slow frames.** With USB debugging connected, get the actual Mirza package using `adb shell ime list -s`. Reset its graphics statistics immediately before each workload, then collect them immediately after. Run the 200 taps and a 15-swipe run separately. Use `Janky frames / Total frames rendered` for Android deadline misses. Also collect `framestats` for the keyboard window to compute the 60 Hz slow-frame measure. Count valid frame rows with `FrameCompleted - IntendedVsync > 16,666,667 ns` and report the denominator. For another refresh rate record the frame interval and judge misses against the platform deadline.

```sh
# APP = the part before «/» of the Mirza line in `adb shell ime list -s`
adb shell dumpsys gfxinfo "$APP" reset
# Run one workload, then capture:
adb shell dumpsys gfxinfo "$APP"
adb shell dumpsys gfxinfo "$APP" framestats
```

For the side-by-side decision, compare the same visible screen endpoints from steps 1–4 across all three keyboards. Samsung comparison requires a phone that offers Samsung Keyboard. Keep the videos and sample table with the build SHA. The emulator's software graphics and IME marker timings cannot satisfy this phone comparison.

### 1.0.27-alpha39 release gate (27 Nov, 07:30 UTC, load 24)
Keyboard under test `app.getmirza.keyboard/app.getmirza.qalam.FlowKeyboardService`. First run stopped: the tap injector was killed on the emulator (exit 137), no number. Second run passed, all within the baseline allowances: key_reaction p50/p95 56/156 ms, char_written 36/151 ms, open_cold 43 ms, open_warm 18/29 ms, switch 9/21 ms, typing_slow 89.10%, swiping_slow 71.02%, 10 taps a second: all 200 characters in order.

### 1.0.28-alpha40 release gate (27 Nov, 11:55 UTC, load 9)
Passed on the first run, within the baseline allowances: key_reaction p50/p95 48/107 ms, char_written 13/100 ms, open_cold 29 ms, open_warm 14/36 ms, switch 11/27 ms, typing_slow 74.14%, swiping_slow 48.76%, 10 taps a second: all 200 characters in order.

### 1.0.29-alpha41 release gate (27 Nov, 14:20 UTC)
Passed: key_reaction p50/p95 47/159 ms, char_written 55/146 ms, open_cold 48 ms, open_warm 23/26 ms, switch 10/21 ms, typing_slow 88.13%, swiping_slow 87.50%, 10 taps a second: all 200 characters in order (tap pace mean 100.00 ms, p95 jitter 19 ms). Busy host; inside the baseline allowances.

### 1.0.30-alpha42 release gate (27 Nov, 19:50 UTC)
Passed: key_reaction p50/p95 63/111 ms, char_written 16/100 ms, suggestions 1/2 ms, open_cold 34 ms, open_warm 12/39 ms, switch 10/17 ms, typing_slow 64.24%, swiping_slow 51.24%, 10 taps a second: all 200 characters in order (tap pace mean 100.13 ms, p95 jitter 25 ms). Earlier tries failed on host load (tap jitter 29–73 ms; one switch p95 28 ms at load 19) and once on a debug build left on the emulator; inside the baseline allowances.

### 1.0.31-alpha43 (28 Nov)
Sent to the owner's phone before a gate pass (owner asked to test). Three tries on a loaded host failed: twice the tap injector was killed (exit 137); once open_cold 215 ms with p95 jitter 8 ms (one sample). Not repeated: 1.0.32 replaced it, and its gate below shows open_cold 43 ms.

### 1.0.32-alpha44 release gate (28 Nov, load under 4)
First run stopped: the tap injector was killed (exit 137). Second run passed, inside the baseline allowances: key_reaction p50/p95 24/105 ms, char_written 11/102 ms, suggestions 1/3 ms, open_cold 43 ms, open_warm 9/11 ms, switch 12/20 ms, typing_slow 64.51%, swiping_slow 47.69%, 10 taps a second: all 200 characters in order (tap pace mean 99.99 ms, p95 jitter 5 ms).

### 1.0.33-alpha45 release gate (29 Nov, load 3.61)
First run passed, inside the baseline allowances: key_reaction p50/p95 26/106 ms, char_written 15/103 ms, suggestions 1/3 ms, open_cold 32 ms, open_warm 10/12 ms, switch 8/16 ms, typing_slow 70.43%, swiping_slow 50.00%, 10 taps a second: all 200 characters in order (tap pace mean 100.10 ms, p95 jitter 20 ms).
