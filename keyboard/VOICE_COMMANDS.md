# Voice commands and shared vocabulary (spec ص۷, ص۸; plan WP V5)

Status: built on branch `feature/full-keyboard-v5`, 26 Nov 2026. Draft for the owner's review: the list and the rules
below are proposals, except the spec's own examples.

Change after review 2 (26 Nov, orchestrator decision; spec principle 3, "reliability first"): this release has only
commands that write a mark and can always be taken back. «بفرست» (send) and «پاک کن» / «جملهٔ آخر را پاک کن» (delete)
are removed from the code; said alone they are written as text. Their design waits for the owner in §4.

Change after review 3 (26 Nov, orchestrator decision: a simpler design, not more guards). Four rules replace the
earlier guards; each is one place in the code:
1. A dictation that could be a command shows its live words in the panel only, never in the field (rule 7).
2. A command needs a final transcript, nothing unresolved, and the person's own stop (rule 1).
3. Every write of a command, and of its undo, is one checked range edit in the input session where the recording
   began (rule 7).
4. The undo ends at the first editor change the command did not make (rule 6).
What was dropped instead of guarded: §5.

## 1. The commands (ص۷)

The spec names «جملهٔ آخر را پاک کن», «خط بعد», «رسمی‌ترش کن», «بفرست». This release keeps «خط بعد», adds the three
punctuation marks and one undo command: five in all (the plan allows at most ten). Delete and send: §4.

| Command | Say | What it does | How to take it back |
|---|---|---|---|
| Full stop | «نقطه»، «نقطه بذار» | writes «.» right after the last word, then a space | the button for 3 s, or «برگردون» |
| Comma | «ویرگول»، «کاما» | writes «،» («,» after an English word) | same |
| Question mark | «علامت سؤال» | writes «؟» («?» after an English word) | same |
| Exclamation mark | «علامت تعجب» | writes «!» | same |
| New line | also «اینتر بزن» / «اینتر» (owner, 13 Dec 2026) | as «خط بعد» | same |
| New line | «خط بعد»، «خط جدید»، «برو خط بعد» | starts a new line | same |
| Undo | «برگردون»، «برگردان» | takes back the last command, in the same input session, while nothing else changed the field since | — |

A mark command after a word that already ends with one «.» or «،» writes its mark in place of that one («میام.» +
«علامت سؤال» is «میام؟»): the recogniser ends a dictation with such a mark by itself. Not after «؟», «!», three dots or a
Latin letter («etc.»); the undo brings the old mark back (Trello «نقطه و ویرگول زائد دیکته», 21 Dec 2026).

Not in this WP: «رسمی‌ترش کن» needs the server's tone action (WP V4); it will join the list then.

### Rules
1. Matched on the phone, before any server step, and only on a dictation's explicit completed raw result: the live
   link's text after the recogniser's own end message (`finished`), or the one-file answer. Never on partial text (a
   server error, a slow link), never on the server cleanup's output (review 1, finding 2), and never when the link
   closed or the wait for the end ran out: that text may be the start of a longer sentence, so it is written as text
   only (review 2, finding 1). No server call for a command; a command skips the server cleanup.
   Since review 3 (finding 4) three more things must hold, or the dictation is text: every word is final (`final`
   messages only; a `partial` followed by `finished` is text, and so is a final with a partial after it); the person
   stopped the recording (the record button); and the microphone did not fail during it (a recording cut short by a
   call may hold half a sentence).
2. A dictation is a command only when the whole dictation is one command phrase. Allowed around the phrase: spaces and
   one full stop at the end. Quotes, «؟ ? ! ، ,» or any other mark make the dictation text: the person said them, or
   the recogniser heard a sentence (review 1, decision 3). Inside the phrase, spelling is made uniform: Arabic «ي ك» as
   Persian, no vowel marks. A half-space inside a word keeps the word whole: «خط‌بعد» and «علامت‌سوال» are text.
   «نقطهٔ ضعف»، «عکس رو بفرست» and «خط بعدی شعر» are text.
   - Evidence for the full stop: the recogniser (Soniox) adds punctuation by itself and real output ends a stretch of
     speech with «.» (ai-toolkit `apps/transcribe/speakers.py`, `add_punctuation`: "Real Soniox output sometimes has a
     lone '.' after a pause"). No such evidence was found for «؟ ! ،» or quotes after a short command, so they are text.
     The owner's phone test (next steps) checks this on real speech.
3. Known limit: a dictation that is only a command word is always the command. To write the word «نقطه» alone, type it.
4. Known limit: a command at the end of a longer dictation («سلام خوبی، خط بعد») is written as text. The keyboard gets one
   text per dictation; finding a command said alone after a pause needs the recogniser's pause marks (next step, below).
5. Only the full keyboard runs commands. The voice keyboard (Qalam) and the bubble write every dictation as before.
6. Every command can be taken back (plan V5): for 3 s the panel's main button is «برگرداندن فرمان»; «برگردون» works
   later too. The undo is valid only until the next editor change the command did not make (review 3, finding 3): the
   editor's first selection report with the cursor where the command left it is the command's own edit; every other
   report (`onUpdateSelection`) ends the undo, also when the app wrote the draft again with the same text and cursor.
   An edit that leaves the cursor where it was (a new line in place of one space) gets no report from the editor, so
   none is waited for and every report ends the undo (review 4, G).
   A text change that moves no cursor is seen at undo time: the input session, the cursor and 32 characters of text on
   each side must be as the command left them (review 1, finding 3). Every input start or finish (`onStartInput`,
   `onFinishInput`, `onStartInputView` even when restarting) ends the undo: a chat app may reuse one text box for
   another chat (review 2, finding 2). Undo never changes text written after it.
7. A command never touches selected text, and never writes into another draft (review 3, findings 1 and 2):
   - Live words that are a command or the start of one («خط»، «خط بعد»، «برو») show in the panel only, never in the
     field. So a dictation that ends as a command has nothing of its own in the field, and nothing is cleared out of
     the field for it. Once the words can no longer be a command they go into the field as before, and that dictation
     is text whatever its last words are.
   - The write is one checked range edit (`VoiceCommandRunner.change`). Inside one batch edit the keyboard reads the
     field again. It writes only when the input session is the one where the recording began (the number is taken when
     the record button is pressed), the selection is a plain cursor, and the text before the cursor is known. With a
     selection, no answer about the selection (a slow editor answers null), or another session: nothing is written.
   - The edit replaces a range that ends at the cursor (the last character before the cursor and the spaces after
     it), never "the selection": on Android 14+ with the editor's range replacement (`InputConnection.replaceText`), on
     older Android by making that range the composing region and writing over it; the region is always closed
     again, also when the write is refused (review 4, C). The undo is the same edit backwards.
8. Nothing runs on the key-press path: commands run only when a dictation finishes.

9. Known limit: with no text before the cursor (an empty field, or only spaces) a command does nothing. A mark has no
   word to follow there, and the range edit of rule 7 needs a character to hold on to. A mark right after a line
   break does nothing either: a mark never starts a line (review 4, E). «خط بعد» after a line break makes an empty line.
10. A word still being typed on the keys (no space after it yet) is finished before the voice panel opens, as before a
   paste: the dictated text is written after it, not over it (review 4, B).

### Measured (VoiceCommandsTest, eval set `dictation/src/test/resources/voice_commands_eval.tsv`)
Synthetic sentences written for the test; no real user's speech or text.

| Set | Size | Result |
|---|---|---|
| Normal sentences that use command words («نقطهٔ ضعف»، «تخته را پاک کن و…»، «بفرستش برای مامان»، «بفرست؟»، and since review 2 «بفرست»، «پاک کن» said alone) | 131 | 0 false triggers (target: under 1 in 100) |
| Real command uses (each of the five commands, its other phrasings, a final full stop, vowel marks and Arabic letters) | 33 | 0 misses |

Not measured: how often the recogniser itself mishears a command (needs recorded speech; owner's phone test).

## 2. Shared vocabulary (ص۸)

The words the person typed go to the speech recogniser as hints, so a name typed once is written right when spoken.

- Source: the keyboard's personal dictionary (Persian, then English, most used first). The engine adds a typed word
  there only after it was typed as it is four times or picked from the bar, and never in private mode or in a field that
  asks for no learning (tests D2, X3 in MirzaBackspaceTest). So private-mode text never becomes a hint.
- Not sent, and the saved vocabulary not read, in private mode or a private field (review 1, finding 5). One rule
  decides it, the full keyboard's private mode as it applies to the field: the person's switch, a password field,
  IME_FLAG_NO_PERSONALIZED_LEARNING, or a one-time-code field (`FieldContext`, also a plain-text field with a hint such
  as "Verification code"). The same rule stops word learning and recent dictations there.
- Not sent either in a sensitive field, as `FieldContext.sensitive` classifies it (review 3, finding 5): password,
  one-time code, card, IBAN («شبا», «شبای مقصد», "IBAN", or only a placeholder such as "IR000…"), phone, e-mail. Word
  learning and recent dictations stay as they were there.
- A privacy transition (private mode on, or a private or sensitive field starts) cancels hint work: a queued read of
  the dictionary or of the saved vocabulary reads nothing, and a link that is still opening sends no hints, because
  the hints are read at the moment the link's first message is written, not when the link was asked for.
- The typed words are read off the main thread when the voice panel opens and when the words page changed them. A word
  the keyboard learns is a hint for the very next dictation, at once (review 1, finding 7). A read that started before
  a word was learned or forgotten does not publish its older list over that change: one lock and a generation counter
  order the publications, and the changes made during the read are applied again over it (review 2, finding 5). Every
  read is queued for the dictionary version of that moment (the words page raises it), and only the newest queued read
  publishes: a slow old read cannot bring back a word the person removed, also when the newer read failed (review 3,
  finding 6; review 4, D). The saved vocabulary is read
  at most every 10 minutes; a failure leaves it unknown, and then no hints are sent. A dictation never waits for this.

### Server contract (no server change in this WP)
The live recognition request (`WS /transcribes/realtime`, first message) already accepts `context`, which the server
passes to the recogniser. The app sends:

```json
{ "...": "...", "context": { "terms": ["سارا", "Mirza"] } }
```

The server adds the person's saved vocabulary (`/dictation/vocabulary`) with `merge_context_terms`. That function
**refuses the whole session** when the merged list is over 200 distinct terms (after `" ".join(term.split())`) or one
term is over 64 characters; the client then gets only `{"type": "error", "detail": "Realtime session failed"}`. So the app:
1. sends at most 40 hints, each at most 32 characters;
2. reads the saved vocabulary itself (GET `/dictation/vocabulary`), counts it as the server does, and sends no more than
   the room left; a hint already saved takes no room and is not sent again;
3. sends no hints when the saved vocabulary is unknown: a failed read, or an answer with no list of words in `terms`;
4. still can be refused (the list changed on another device since the read): when a session that carried hints is
   refused before any text, the dictation is tried once more without hints, over a new link with the audio so far, or
   after letting go as one file (that path sends no hints). Test: `DictationControllerTest.a session refused while hints
   were sent is tried once again without hints`.

**Requested server change, for the owner of ai-toolkit (not done here; review 1, decision 7):**
1. In `apps/transcribe/realtime.py` `_apply_vocabulary`, cap the merged list at merge time: keep the saved vocabulary
   first, then the client's `context.terms`, and drop the client terms past 200 (and any term over 64 characters)
   instead of raising.
2. Give the other recogniser (Speechmatics) the same merged list, not only the saved vocabulary (review 1 finding 7,
   review 2 finding 5). Today a hint the app sends reaches only Soniox; on Speechmatics a newly learnt word is missed.
3. Private dictation (review 1 finding 5, review 2 finding 4): the server adds the saved vocabulary to every session
   (`realtime.py` around line 869), also to one the app opens in private mode or a private field. The app sends no
   hints and reads nothing there, but cannot stop the server's merge. Add a config flag (for example
   `"private": true` in the first message) that makes the server use no saved vocabulary and keep no transcript or
   vocabulary record for that session; the app will send it once the server accepts it.
4. Optional: send a distinct error detail (for example "context terms over limit") when a session is refused for terms.
After 1, the app's step 2 and 4 can go.

The one-file path (`createTranscribe`, used when the live link fails) sends no hints; it would need its own field.

## 3. Next steps
1. «رسمی‌ترش کن» with WP V4. Delete and send: §4, owner decision first.
2. A command said alone after a pause inside a longer dictation: use the recogniser's final segments, keep rule 2 per segment.
3. The owner's phone test: say each command three times; count misses and false triggers on real speech.

## 4. Deferred, needs the owner's decision: «بفرست» and «پاک کن»

Removed from this release (review 2, orchestrator decision, 26 Nov): two review rounds still found holes in commands
whose effect cannot be taken back safely. Spec ص۷ names both, so they stay on the list for the owner to decide.

Design as built and reviewed (code removed; see PR #77 history up to `7a5bfad`):
- Send: «بفرست»، «بفرستش»، «ارسال کن» showed a «فرستادن» chip; only the person's tap pressed the field's own «send», in
  the same editor with the same draft.
- Delete: «جملهٔ آخر را پاک کن»، «پاک کن»، «پاکش کن» deleted the sentence before the cursor back to the previous
  «. ! ? ؟» or line break; undo wrote it back.

The bar each must pass before it comes back (every review finding, with a test):
1. Runs only on the recogniser's explicit end, never on a closed link or a timeout (review 2, finding 1; now true for
   all commands).
2. Send: the confirmed draft is the whole field (not a window of 1,000 characters) plus the selection; the chip expires
   (a few seconds) and goes on every input restart, also composer reuse; it never says "sent" from
   `performEditorAction`'s return value alone, only when the field is seen empty or changed afterwards (review 1
   finding 1; review 2 findings 2 and 6).
3. Delete: the undo record is bound to the input session and ends on every input restart; it never writes into another
   field; a delete with a selection, or an unknown selection, does nothing (review 1 findings 3 and 4; review 2
   findings 2 and 3).
4. A real-speech test on the owner's phone: zero accidental sends or deletes in at least 100 normal dictations that use
   «بفرست» or «پاک» inside a sentence.

## 5. Deferred after review 3: dropped rather than guarded

Review 3 decision: a piece whose guard cannot be made reliable is dropped, not kept behind a risky path.
1. A command after the dictation's live words were already written in the field. If the recogniser first writes
   «خط بعدی را» (in the field as live text) and then ends with only «خط بعد», the dictation is written as text. To run
   it as a command the keyboard would have to clear its live text out of the field, and that clearing is what erased a
   newly selected word (review 3, finding 1). Needs: a live-text preview that never lives in the field (a floating
   preview), for every dictation.
2. A command from a `partial` + `finished` pair with no `final` (review 3, finding 4). If the recogniser really ends
   short commands this way on some links, commands will be missed there; the owner's phone test (§3, step 3) shows it.
   Needs: evidence from real sessions, then a server-side "all final" mark.
3. A command after a microphone failure, or when the recording ended without the person's stop: always text.
4. A new line, or a mark, with no text before the cursor (rule 9).
5. A pending text result (not a command) that arrives after the composer restarted for another chat is still written
   where the cursor is, as before this WP: review 3 finding 2 is fixed for commands only. Needs: its own decision for
   every dictation, in the voice keyboard too (out of this WP's scope).
6. The older-Android range edit (composing region) is tested on a fake field at Android 13 only, not on real apps.

