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
