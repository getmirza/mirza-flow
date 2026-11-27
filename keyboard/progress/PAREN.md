# WP PAREN: parentheses in Persian and English (owner, 27 Nov 2026)

Branch `feature/full-keyboard-paren`, from `feature/full-keyboard` at 39081bf. Spec row پ۱۴. Rule and cases:
`keyboard/PARENTHESES.md`.

## Found (each with a test, none assumed)

- The engine already writes the other parenthesis on right-to-left letters (`AnySoftKeyboardSuggestions.handleSeparator`,
  "Issue 146"), so the key shapes were right in Persian text. No layout file needed a change.
- The same swap ran in password, address and e-mail fields on Persian letters: «(hello)» was written «)hello(». Fixed.
- «(hello) سلام» in a field that follows its first letter turned left to right. Fixed with one U+200F before the
  parenthesis, written when the first Latin letter follows.
- With paired brackets (Android 7+), the other listed cases were already right.

## Done

- `MirzaParentheses.kt` (plain Kotlin), hooks in `MirzaFullKeyboardService.kt`: `handleSeparator`, `markOpenedLine`
  (from `onKey` and `onGestureTypingInputDone`), `deleteMarkedParenthesis` (backspace), the mark flag at `onStartInputView`.
- Tests: `ParenthesesTest` (7), `MirzaParenthesesTest` (20), helper `BidiReading`.
- Docs: `PARENTHESES.md`, spec row پ۱۴, `SPEC_TESTS.md` row.

## Left

- A field the app fixed left to right; digits alone in parentheses; brackets «[ ] { } < >»: see "Limits" in
  `PARENTHESES.md`.
- Gboard and Samsung were not checked on a phone; the source for "what others do" is Android's open-source keyboard.
- No emulator screen check; the harness cannot swipe on the English keys, so the swipe test proves the mark only.
- No version bump and no changelog line (the brief forbids the bump).
- Speed gate `:mirza:checkReleaseSpeed` (27 Nov): not measured. The release APK was built, the gate started the
  emulator and stopped at install: `INSTALL_FAILED_UPDATE_INCOMPATIBLE` (the emulator holds a keyboard build with
  another signature). The fix is `adb uninstall app.getmirza.keyboard.full` first (EMULATOR_TESTING.md §2); not done
  here because the emulator is shared and another agent's build is the one installed. Run the gate again when the
  emulator is free of that build. The change adds one flag check per key.

## Review 1 (27 Nov 2026, `briefs/PAREN_REVIEW_1.md`): done

- Finding 1: the keyboard remembers the place and the input session of each mark it wrote
  (`MirzaParentheses.OwnMarks`); only those go with their parenthesis. Nothing is read when a field opens. The test
  that asserted the old behaviour was changed in its own commit.
- Finding 2: a swipe gets the mark in `filterGestureCandidates`, only when it gives a word. The harness can swipe on
  the English keys after `kb.settle()` (the decoder of the new keys was not loaded yet); the swipe test is a real one.
- Finding 3: `markExpectingSelectionUpdate()` before both edits; tests with late reports; seen on the emulator.
- Minor: no mark without suggestions; the wait ends on a cursor move, a paste, dictated text, a field change; a line
  starts after every paragraph end (class B). U+2028 is not one: the layout algorithm keeps the paragraph there
  (test), so a mark after it would be stray. This differs from the review's list on purpose.
- Limits added to `PARENTHESES.md`: reopened field (two presses, every Android version), text edited before a mark,
  pasted or dictated Latin text, a pair around a selection, the space the swipe engine puts after «(».
- A test "at sdk 29" could not be run: the harness cannot start the keyboard on Robolectric's Android 10 (window
  token, then no keys). The pre-Android-12 read path is tested with a field that has no surrounding-text read.

Counts: `ParenthesesTest` 9, `MirzaParenthesesTest` 32, all pass. `:mirza:testDebugUnitTest`: 982 tests, 0 failures,
0 errors, 10 skipped (none in these two classes). `spec_tests_check.sh`: 0 problems.

Emulator: see "Checked" in `PARENTHESES.md`. To install, the keyboard build that was on the emulator (another
signature, installed 26 Nov) was uninstalled, as `EMULATOR_TESTING.md` §2 says; the emulator now holds the release
build of this branch.

Speed gate `:mirza:checkReleaseSpeed`, one run in a fresh emulator session (27 Nov): built, started the emulator,
installed (APK SHA-256 61c498d7693b3556fb9c7d4585b77e0053b7dcccc2beee20446ae04681ac3b44), then stopped with
`FAIL: the keyboard did not open in the benchmark draft within 30 s`. No numbers. Not looked into further (one run
was asked). A guess, not checked: the "System UI isn't responding" dialog that this emulator showed right after boot
in the session before (host load about 14) covered the draft field.
