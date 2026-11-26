# Voice commands and shared vocabulary (spec ص۷, ص۸; plan WP V5)

Status: built on branch `feature/full-keyboard-v5`, 26 Nov 2026. Draft for the owner's review: the list and the rules
below are proposals, except the spec's own examples.

## 1. The commands (ص۷)

The spec names «جملهٔ آخر را پاک کن», «خط بعد», «رسمی‌ترش کن», «بفرست». The list adds the three punctuation marks and one
undo command, seven in all (the plan allows at most ten).

| Command | Say | What it does | How to take it back |
|---|---|---|---|
| Full stop | «نقطه»، «نقطه بذار» | writes «.» right after the last word, then a space | the button for 3 s, or «برگردون» |
| Comma | «ویرگول»، «کاما» | writes «،» («,» after an English word) | same |
| Question mark | «علامت سؤال» | writes «؟» («?» after an English word) | same |
| New line | «خط بعد»، «خط جدید»، «برو خط بعد» | starts a new line | same |
| Delete last sentence | «جملهٔ آخر را پاک کن»، «پاک کن»، «پاکش کن» | deletes the sentence before the cursor, back to the previous «. ! ? ؟» or line break | same: the sentence is written back |
| Send | «بفرست»، «بفرستش»، «ارسال کن» | presses the field's own «send» after 3 s; in a field with no send action it says so and does nothing | the button within the 3 s stops it (a sent message cannot come back, so it waits first) |
| Undo | «برگردون»، «برگردان» | takes back the last command, while the text it wrote is still before the cursor | — |

Not in this WP: «رسمی‌ترش کن» needs the server's tone action (WP V4); it will join the list then.

### Rules
1. Matched on the phone, on the recogniser's text, before any server step. No server call for a command; a dictation that
   is a command also skips the server cleanup.
2. A dictation is a command only when the whole dictation is one command phrase (after spelling is made uniform: Arabic
   «ي ك» as Persian, no vowel marks, half-space and punctuation as spaces). «نقطهٔ ضعف»، «عکس رو بفرست» and «خط بعدی شعر»
   are text.
3. Known limit: a dictation that is only a command word is always the command. To write the word «بفرست» alone, type it.
4. Known limit: a command at the end of a longer dictation («سلام خوبی، خط بعد») is written as text. The keyboard gets one
   text per dictation; finding a command said alone after a pause needs the recogniser's pause marks (next step, below).
5. Only the full keyboard runs commands. The voice keyboard (Qalam) and the bubble write every dictation as before.
6. Every command can be taken back (plan V5): for 3 s the panel's main button is «برگرداندن فرمان»; «برگردون» works
   later too, while the command's text is still right before the cursor. Undo never changes text written after it.
7. Nothing runs on the key-press path: commands run only when a dictation finishes.

### Measured (VoiceCommandsTest, eval set `dictation/src/test/resources/voice_commands_eval.tsv`)
Synthetic sentences written for the test; no real user's speech or text.

| Set | Size | Result |
|---|---|---|
| Normal sentences that use command words («نقطهٔ ضعف»، «تخته را پاک کن و…»، «بفرستش برای مامان») | 109 | 0 false triggers (target: under 1 in 100) |
| Real command uses (each command, its other phrasings, recogniser punctuation, half-space and Arabic letters) | 36 | 0 misses |

Not measured: how often the recogniser itself mishears a command (needs recorded speech; owner's phone test).

## 2. Shared vocabulary (ص۸)

The words the person typed go to the speech recogniser as hints, so a name typed once is written right when spoken.

- Source: the keyboard's personal dictionary (Persian, then English, most used first). The engine adds a typed word
  there only after it was typed as it is four times or picked from the bar, and never in private mode or in a field that
  asks for no learning (tests D2, X3 in MirzaBackspaceTest). So private-mode text never becomes a hint.
- Not sent: in private mode, and in a password or other private field (`RecentDictations.isPrivateField`).
- Read off the main thread when the voice panel opens, at most every 10 minutes; a failure sends no hints and never
  stops a dictation.

### Server contract (no server change in this WP)
The live recognition request (`WS /transcribes/realtime`, first message) already accepts `context`, which the server
passes to the recogniser. The app sends:

```json
{ "...": "...", "context": { "terms": ["سارا", "Mirza"] } }
```

The server adds the person's saved vocabulary (`/dictation/vocabulary`) with `merge_context_terms`. That function
**refuses the whole dictation** when the sum is over 200 terms or one term is over 64 characters (the session ends with
"Realtime session failed"). So the app:
1. sends at most 40 hints, each at most 32 characters;
2. reads the size of the saved vocabulary first (GET `/dictation/vocabulary`) and sends no more than the room left;
3. sends no hints when that size is unknown.

Requested server change (for the server's owning session, not done here): cap the merged list at 200 and drop the
extra client terms instead of refusing the session. Then step 2 can go.

The one-file path (`createTranscribe`, used when the live link fails) sends no hints; it would need its own field.

## 3. Next steps
1. «رسمی‌ترش کن» with WP V4.
2. A command said alone after a pause inside a longer dictation: use the recogniser's final segments, keep rule 2 per segment.
3. The owner's phone test: say each command three times; count misses and false triggers on real speech.
