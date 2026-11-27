# P0 — a long dictation was almost all lost (owner, 27 Nov 2026, on 1.0.27)

Branch `fix/full-keyboard-lost-dictation` (from `feature/full-keyboard` at aa970ebf), checkout `/home/mahdi/wt/fk-p0`.

Owner: "I dictated a long voice message. I looked away for a moment. I think it went into cleanup, came back, and
almost nothing of it was left."

## Causes (found by reading the code, each reproduced by a test that failed before the fix)
1. The cleaned text replaced the live text whatever it held. `DictationController` wrote the cleanup answer with no
   check, and `VoicePanel.insertDictation` put it in place of the live text (`setComposingText`). A cut, summarised or
   empty answer took the place of the whole dictation.
2. The server cuts long cleanups (read only, not changed): `/dictation/cleanup` accepts 8,000 characters, but the
   prompt `cleanup.yaml` has `max_tokens: 1000` (`cleanup_accuracy.yaml`: 1500), cleanup is not split into parts, and
   nothing looks at the model's stop reason. An answer that ran out of tokens is returned as a success. The first
   model of the chain is a reasoning model; `direct_providers.py` notes that such a model spends answer tokens on
   thinking. Not proven from the owner's own request: no log was read.
3. «دیکته‌های اخیر» kept only the text that was written, so the raw text was nowhere once the short answer was in.
4. Live text was taken out of the field when a dictation ended without its final text: a failure
   (`DictationState.Failed`) and a closed keyboard (`onFinishInputView` → `cancel`) both ran `setComposingText("")`.
5. A cancel that stood (one tap on the button while «در حال پاک‌نویس…» shows, then 3 s) dropped the words and the
   audio, with no copy anywhere.
6. «مرتب کن» in the «میرزا» row wrote any answer by itself. «برگردان» could give the text back, but only until the next
   change in the field.

Checked and found safe (no change): «برگردان» and the word restore (they write only into a field that reads exactly as
the keyboard left it, checked again inside the write), a stale rewrite proposal, the English review (the Persian is in
«دیکته‌های اخیر» before the review), the voice command rule (a command never has text of its own in the field).

## Fix
- `KeptWords.enough(original, answer)`: false for a blank answer, and for an answer with under 60% of the words of a
  text of 20 words or more. A half-space separates like a space, so «می خوام» → «می‌خوام» loses no word.
- `DictationController`: a cleanup answer that fails the check is dropped; the whole raw text is written and the panel
  says «پاک‌نویس بخشی از متن را انداخته بود؛ متن خام درج شد». Both paths (live link, whole audio). Report
  `dictation_cleanup_short` with the two word counts, never the text.
- New port `DictationPorts.heard(raw)`: called before cleanup starts and when a cancel stands. The panel lists the
  raw text in «دیکته‌های اخیر» (same privacy gate as before: nothing in private mode or a sensitive field).
- `VoicePanel`: a failure or a closed keyboard keeps the live text in the field (`keepLive`) and lists it. Only the
  person's own cancel takes it out of the field.
- «مرتب کن»: an answer that fails the check is shown beside the person's text (the rewrite review, `MirzaRewrite.TIDY`)
  and written only on «بگذار»; «برگردان» then gives the text back.
- One seam for tests: `VoicePanel.openLink` (the link to the recogniser).

## Tests
- `LostDictationTest` (dictation, 11) and `MirzaLostDictationTest` (the real keyboard, 16). Before the fix: 7 and 12
  failed. See `keyboard/SPEC_TESTS.md` rows ص۲, ص۳, ص۴.

## Not done
- The dictation path does not offer the short answer for review: it writes the raw text. The person can tap «مرتب کن»,
  where a short answer is offered.
- A word typed with the keys while the cleanup runs is replaced by the final text (the keys reuse the live text's
  composing region). The dictation itself is whole. Not changed here.
- The server: raise `max_tokens` for cleanup or split long text, and treat a stop for length as a failure. Not changed.

## Emulator (27 Nov, `qalam-emu`, debug build of this branch, Messages)
A stand-in server on the host played the recogniser and the cleanup (the debug build allows plain HTTP to 10.0.2.2);
the debug microphone file was silence. The link "heard" 80 sentences (2,790 characters). All of them showed in the
field as live text. The cleanup answered with a third of the text. Result: the field held all 2,790 characters and 80
sentences in the raw spelling, the panel said «پاک‌نویس بخشی از متن را انداخته بود؛ متن خام درج شد», and «دیکته‌های اخیر»
held the 2,790 characters. Not checked on the emulator: the closed keyboard, the cancel, «مرتب کن» (unit tests only).
The emulator's settings were put back and it was stopped.

## Review 1 (27 Nov) — every finding fixed, each with a test that failed first
1. `KeptWords` let a cut at 61% or more and a dropped middle part through (it only counted words). Now, from 20 words,
   the person's own words are matched in their order (longest common run of normalised words, matched as early as
   possible): each fifth of the text keeps 40% of its words, and 3 of the last 6 words (fillers aside) sit in the
   last 15% of the answer. From 8 to 19 words: half of the count. Under 8 words nothing more than "not blank": the
   existing test of a six-word self-correction («ساعت سه نه ببخشید ساعت چهار» → «ساعت چهار.») stays as it is.
   Tests: `KeptWordsTest` (cut at 65% and 90%, a missing middle paragraph, a missing middle quarter, a made-up end, a
   normal cleanup that removes «اِ، خب، یعنی، چیز» and fixes punctuation still passes).
2. «دیکته‌های اخیر»: a dictation is one item with its written text and its raw words (`RecentDictations.Item`); the
   list keeps 10 dictations and the panel shows all of them (it showed 5 texts). Items saved before stay readable.
3. A cancel that stands with no whole text in hand keeps the audio and asks for the later try
   (`DictationController.keepCancelled`).
4. The final text is written where the field holds the live text (`VoicePanel.replaceLive`); P0-6 and P0-7 now assert
   the exact field text, P0-17 to P0-19 are new.
5. A blank «مرتب کن» or rewrite answer is a failure message (`ServerActionState.emptyAnswer`), never an offer.

Limits known:
- A dropped stretch of up to about a fifth of the text that lies half in one fifth and half in the next can still
  pass (each fifth keeps over 40%). The raw text is in «دیکته‌های اخیر».
- The last-words check needs 3 of 6, not all 6, so a cleanup that rewrites the last words is not refused; a cut that
  loses only the last one to three words passes.
- An app that shares only part of a long text: the final text is not written (the place cannot be checked); the raw
  live text stays in the field and the cleaned text is in «دیکته‌های اخیر».
- An app that refuses `setComposingRegion`: the same.
- Not checked on the emulator after review 1 (unit tests only).

## Review 2 follow-ups (27 Nov) — branch `fix/full-keyboard-p0b`
1. A final text that could not take the live text's place is no longer silent. The full keyboard's voice panel says
   «متن مرتب‌شده نوشته نشد؛ در «دیکته‌های اخیر» هست» while idle, until the next recording starts
   (`VoicePanel.notWrittenNote`, set in `insertDictation`). Three cases: the person changed the live text, the app
   shares only part of a long text, the app refuses `setComposingRegion`. In private mode or a sensitive field the
   text is not kept, so the line is only «متن مرتب‌شده نوشته نشد». The voice-only keyboard says nothing, as before.
   Tests P0-22 to P0-26 and one in `VoiceOnlyKeyboardUnchangedTest`; P0-22 to P0-26 failed before the change.
2. Tests only (the behaviour was there): a cancel that stands in private mode or a sensitive field keeps no audio and
   lists nothing. `LostDictationTest` (3 tests, the controller) and P0-27, P0-28 (the real keyboard). They passed at
   once; each fails when `mayKeepAudio` or the gate in `keepInRecent` is taken out (tried, then put back).
3. `VoicePanel.onDestroy` keeps the live text like `onFinishInputView` (`keepLive`): P0-29, failed before.

Not done: no emulator run (unit tests only). The on-phone choice (`onPhoneByChoice`) has no cancel test of its own.
