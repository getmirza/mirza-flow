# F2b — speed rows س۱–س۸, پ۱۱

Branch `feature/full-keyboard-f2b`, from c2aab171. Checkout `/home/mahdi/wt/fk-f2b`. Started by a Codex agent, finished by a Claude agent (26 Nov). Numbers and procedure: `keyboard/SPEED.md`.

## Built
- Press feedback is drawn in the keyboard's own window (`MirzaKeyPreviewOverlay`), not in a second window. Guard: `MirzaPreviewSpeedTest`.
- The voice panel is built on its first show; an empty frame keeps its place (`MirzaFullKeyboardService`, 4 hook lines and one function). Guard: `MirzaFeatureGuardTest.opening in keys defers building the voice controls until the mic is tapped`.
- Release gate: `:mirza:checkReleaseSpeed` → `scripts/speed_check.sh` → `scripts/speed/speed_guard.py` (+ `SpeedInput.java`, 10 taps a second and swipes). Its own tests (`scripts/speed/test_speed_guard.py`, 6) run in CI without an emulator.
- `speed_baseline.txt`: the three old rows are unchanged; five rows added from the parent release's measurements.

## Changed while finishing
- The first version left the voice view null in keys mode; `MirzaUpdateChipTest` (unchanged test) failed on it. Now an empty frame is always there.
- The gate tapped the «صفحه‌کلید» button at a fixed place that was wrong (1168 instead of 1288); it now finds both mode buttons by name. It also waits for the keyboard's window instead of a 4 s pause.

## After review 1 (PR #100, 26 Nov)
- Decision: the gate keeps blocking while letters move at 10 taps a second; the fix is on `fix/full-keyboard-fast-typing-order` (SPEED.md, UPDATES.md).
- Baseline rows: taken from three runs of the parent with the per-sample log (plus two earlier runs for the frame rows); value = median, allowance = range, at least 10 ms. The old three rows are unchanged. The two frame rows cannot fail on this emulator (limits above 100%).
- `ensureVoiceView` asks for the window insets after it adds the panel. Emulator, gesture navigation, release build: on the first switch to voice the microphone is whole ([450,1309][628,1487] on a 1920 px screen), the same place as on the second switch. A process that starts in voice mode has it 6 px higher; cause not looked at.
- Gate: taps the draft field again when Messages was not ready.
- SPEC_TESTS: س۸ is `partly`; the س۵ "same frame" claim is removed.
- `:mirza:checkReleaseSpeed` ran once end to end and refused the run; another agent had changed that emulator session by mistake, so it is not a measurement.
- My mistake: I stopped another agent's emulator session at 16:52 UTC (I read the status but did not act on it). I told that agent; it reported no harm. The start is now guarded in the same command as the status check.

## Checks (final tree)
- `:mirza:testDebugUnitTest`: 827 tests, 0 failed, 10 skipped. `spec_tests_check.sh`: 104 rows, 0 problems. Gate tests: 7 pass.
- Emulator, release builds: see SPEED.md. Key reaction and letter handoff are faster; opens and switches unchanged.

## Open
- The gate fails today on both builds: at 10 taps a second 1 to 7 letters land out of place (SPEED.md, «Open defect»). Engine file, not changed here.
- No release run has reached the comparison with the baseline.
- After the merge, take the five new baseline rows again from this branch's release (tighter).
- Phone measurements and the Gboard/Samsung comparison (س۷): owner's phone.
- Host notes: `/tmp` on uln was full; Gradle needs `JAVA_TOOL_OPTIONS=-Djava.io.tmpdir=<dir>` for Robolectric. The emulator stops after three or four back-to-back gate runs.
