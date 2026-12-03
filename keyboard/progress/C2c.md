# C2c progress (branch feature/full-keyboard-c2c)

Goal: close the open findings of C2 review 2 (keyboard/reviews/C2_REVIEW_2.md) after PR #80 merged.
Brief: /home/mahdi/wt/briefs/wave3-common.md.

## State of each finding at the start (967d7e9)

None was fixed by the merge of #80, #77 or #82, except the CI flake (MirzaTrustTest reads the store after its worker:
commit f5e3ccd7). Findings 1 to 7 and the "other" items were all still open in the code.

## Done (26 Nov)

1. Dictation (finding 1). `DictationController`: `protectedNow` is read once in `press()`, before the microphone
   starts; `attemptProtected` is never lowered; `protect()` raises it while recording and deletes the audio file.
   A protected attempt opens no spool file and never calls `onAudioKept` (no `DictationRecoveryWorker`). An attempt
   whose first link is on the phone (`RealtimeSession.onDevice`) keeps no spool, never calls `transcribeAsync`, and a
   retry that would open a server link is cancelled before it gets audio. `VoicePanel` passes `::keepsNothing` and
   calls `controller.protect()` in `privacyChanged()`.
2. Clipboard (finding 2). `MirzaClipboard` keeps a short log of its privacy state with times (`guardLog`); a clip's
   verdict comes from the state at the clip's own copy time plus 1 s (`guardAt`), not from the state at the callback.
   A heard clip older than the log is UNKNOWN_SOURCE (shown, not saved by itself). `AnySoftKeyboardIncognito`
   decides the field's private mode in `onStartInput` too; the service reads the field (`fieldDigits.start`) before
   `super.onStartInput`.
3. Fields (finding 3). `FieldContext`: a plain text field is a PASSWORD, EMAIL or ONE_TIME_CODE field when its label
   names one (`names()` on the `plain()` form). Password and code: only filler words may stand before the name.
   E-mail: only filler words on both sides. Numeric fields: «کد تخفیف», "ZIP code" and the like are NUMBER.
   The code chip shows in a one-time-code field that is private only by the field (`chipHidden`).
4. Word reports (findings 4, 6). `WordReporter`: batch and report id are taken under one lock; `requestDeletion(id,
   next)` clears the queue, changes the id and ends the generation in one step; `eventsWanted()` is asked by
   `WordUploader` after its call is registered; delete requests are saved under the lock; a delete request made
   during an events call goes when that call ends; `addDeletions` for ids read after the first unlock.
   `MirzaWordReports.start` reads choice, id and waiting requests in `DirectBoot.whenUnlocked`.
5. Learning (finding 5). Engine hook `mayLearnTypedWord()` in `AnySoftKeyboardSuggestions`; the service refuses
   inside the fence, in private mode or a sensitive field, and for a word the cursor took up again in a field where
   private mode was on (`privateInSession && wordTakenUp`). The fence ends after its separator is handled.
6. Usage (finding 7). Recent Dictations, timing and voice usage events also ask `controller.attemptProtected`;
   clipboard usage events are off in every sensitive field; `MirzaSpeed.sPaused` follows
   `MirzaUpdates.keyboardPrivate`; `MirzaPrivacy.usageOn` starts false and is read after the first unlock.
7. `keyboard/PRIVACY_WORDS_DRAFT.md` matches the code (names, 32 characters, opt-out and retry limits, deadline from
   server receipt, recovery and error reports, the limit of field recognition).

## Tests

New: MirzaTrustC2cTest (real service; real dictations with a file as the microphone and a closed local port as the
server), MirzaClipboardTimingTest, and new tests in DictationSpoolTest, WordReporterTest, FieldContextTest.
Checked by switching the fix off: the learning test, the session-start private mode test and the dictation message
test fail without their fix.

## Behaviour changes a reviewer must know

- Shared dictation module (also Qalam and the bubble): an attempt that starts on the phone's own engine no longer
  sends its audio to the server when the engine gives no text, and its audio is not kept for the later send.
- `MirzaPrivacy.usageOn` is false until `loadUsage` ran. A test that installs the usage gate must call `loadUsage`.

## Review of PR #87 (26 Nov)

1. An on-phone attempt let go before its engine is ready calls `finish()` (the engine gets `end()` and its own
   `finishGraceMs`), not the 2 s give-up. On-phone paths that end with no text fail with «دیکتهٔ داخل گوشی انجام نشد».
2. The fence ends only at a real separator (`!MirzaOwnWords.isWordChar(code)`): not at a half-space or a vowel mark.
3. Orchestrator decision (reversible): `DictationPorts.onPhoneByChoice()` (= `prefs.useOfflineModel`). Chosen on-phone
   or protected: no spool, no recovery. On the phone only because offline or signed out, and not protected: spool
   and recovery as before, and the server fallback inside the attempt as before (`staysOnPhone()` is false). Two
   tests of PR #78 describe that fallback; they now set `onPhoneChosen = false`.
4. Labels «پسورد», «رمزعبور», «کدتایید», «کلمه‌ی عبور».
5. `guardAt` is null unless a record is at or before the copy time.

## Left

See the PR description.
