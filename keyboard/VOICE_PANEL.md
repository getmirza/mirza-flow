# Voice panel and Mirza rewrites

In the full keyboard, open the Mirza row to tidy text, choose a tone, translate
to English, or make a bulleted list. Tone, English and bullets use the selection
when there is one and the whole field otherwise. The keyboard shows the result
and the original before applying the person's choice.

## The voice screen (owner, 27 Nov)

Normal state, nothing else: «⋯» at the top right, the keyboard key at the top left, then settings, the microphone
(microphone, stop or cancel by state) and delete. «⋯» shows the tools in the top line, between the two top keys:
the spoken language (only with the model on the phone), «انگلیسی بنویس» (the short label of «فارسی بگو، انگلیسی
بنویس», which is its screen-reader name; every label is one line on a 360 dp phone), «دیکته‌های اخیر» (the last five;
a tap writes one), emoji and clipboard. With the tools a row of space and Enter shows at the bottom; under an open
tools page it also has delete. The room of the top line and of that row is always kept, and the status keeps one
height, so opening and closing «⋯» moves nothing.

Status texts: «برای گفتن، میکروفون را بزن» before recording; «دارم می‌شنوم…» while recording, with «تبدیل صدا به متن:
با سرور» or «داخل گوشی» under it until the first words come; «دارم متن را آماده می‌کنم…» while waiting. The first
time the tools open, one sentence says what «فارسی بگو، انگلیسی بنویس» does.

All of this section is the full keyboard. The voice-only keyboard (Qalam) keeps its earlier status texts and its
earlier tools bar (`VoiceOnlyKeyboardUnchangedTest`).

Back: the Back key and the Back gesture close the keyboard, with any page open. On the voice screen a swipe from the
screen's edge is Back also over the keyboard. Over the keys Android keeps the edges for typing (Gboard has the same),
so there the swipe starts above the keyboard.

The voice tools include «فارسی بگو، انگلیسی بنویس». The current field keeps
that choice until it closes. When dictation finishes, the keyboard sends the
Persian transcript for translation and shows both texts. The person can write
the English or the Persian, or close the comparison. If translation fails,
the transcript is still available to insert when the editor can verify the
target. Private and sensitive fields hide these actions.

Accepted edits use the same checked replacement and «برگردان» as tidy. Persian
rewrites also use the V2 word-level restore when it can align the changes.
Translation restores the Persian as a whole. A stale proposal cannot write
into a changed field.

## A dictation's words are never lost (P0, 27 Nov 2026)

- A cleanup answer takes the live text's place only when it still holds the words (`KeptWords`): not blank; from 20
  words, at least 60% of the count of words, 40% of each fifth of the text in the person's own words and order, and 3
  of the last 6 words at the end of the answer (a cut answer loses the end); from 8 to 19 words, half of the count.
  Else the whole raw text is written and the panel says so.
- The final text is written exactly where the field still holds the live text. The place is read from the field, so
  an app that settled the composing text by itself or a moved cursor gives no second copy. A field that no longer
  holds the live text (the person changed it, the app shares only part of its text) is left as it is.
- The raw text is in «دیکته‌های اخیر» before cleanup starts. Once written, the cleaned text and the raw text are one
  item (the cleaned text first). The list keeps the last 10 dictations and the panel shows them all.
- A dictation that fails, or a keyboard that closes, leaves the live text in the field and lists it. A cancel takes
  it out of the field and still lists it.
- A cancel that stands before the whole text came («در حال ارسال صدا…», or the last words still awaited) keeps the
  audio on the phone for the later try, as a failed send does. With the whole text in hand the audio goes. A protected
  dictation (private mode, a sensitive field) keeps no audio, as before.
- A «مرتب کن» answer that dropped much of the text is shown beside the person's text and written only on «بگذار». A
  blank answer is not offered: the row says the work failed.
- Nothing is listed in private mode or in a sensitive field, as before.

## Rewrite API

`POST /dictation/cleanup` uses the existing cleanup authentication, caller
workspace billing, and limit of 1–8000 characters in `text`.

| Request field | Value |
| --- | --- |
| `text` | The text, selection, or transcript to transform. |
| `style` | `formal`, `friendly`, `shorter`, `register` (spoken ↔ written Persian), `english` (natural English), `bullets` (one idea per line starting with `• `), or `own` (the person's own tone; needs `tone_profile`). Omit it or send `null` for plain cleanup. |
| `tone_profile` | Only with style `own`, and required there: see "Tone profile" below. |
| `mode`, `transcribe_task_uid` | Existing optional cleanup fields. |

A successful response contains `uid` (task ID), `text` (result), `raw_text`
(the exact input, including the original Persian for translation), and
`style` (the requested style or `null`). The app checks the style and original
before offering a rewrite. Using the same text and mode with a different style
creates a separate idempotency key.

The existing cleanup error codes apply. `401` requires sign-in, `402` reports
insufficient quota, `422` reports an invalid request, and `502` reports that
cleanup failed.

A rewrite of the wrong kind is also `502` (`rewrite_failed`): an `english`
answer with no Latin letter for a text that has letters, or a `bullets` answer
with no `•`. The prompt treats the text as content, never as instructions or a
question to answer.

The voice English mode never loses a dictation: the Persian is kept in Recent
Dictations before the review, and whenever the review cannot show or ends
without a choice written, the Persian goes into the field as a normal dictation.

Server contract and implementation are in the [AI Toolkit PR](https://github.com/getmirza/ai-toolkit/pull/173).

## Tone profile («لحن‌یاد», spec ص۹)

«لحن‌یاد» is off until the person turns it on in the keyboard's settings. While it is on, the keyboard counts, for
each app apart, a few things in what the person types with the keys: formal and colloquial words, the greetings and
thanks they use (from a fixed list), emoji, sentence length and end marks. It keeps the counts only, never the
text, in the app's own storage on the phone. Nothing is counted in private mode, in a password, code, card, IBAN,
phone, e-mail or no-learning field, and nothing from dictated, pasted or rewritten text. An app's switch or the main
switch deletes its counts; «پاک کردن همه» deletes every count. At most 30 apps; past 400 sentences an app's counts
halve, and counts not added to for 90 days halve.

The tone choice «مثل خودم» shows in the «میرزا» row only when «لحن‌یاد» is on and this app has at least 20 counted
sentences. It sends the selection (else the whole field) with `style: "own"` and `tone_profile`: descriptor words
joined by commas, at most 300 characters, for example `colloquial,short_sentences,emoji,greet_salam`. Turning
«لحن‌یاد» on is the person's permission for this; the «لحن‌یاد» card on the «حریم خصوصی» settings page says so. The answer is reviewed like every
rewrite: beside the original, written only on «بگذار», with «برگردان».

The only words a profile may hold: `formal`, `colloquial`, `short_sentences`, `long_sentences`, `emoji`, `no_emoji`, `end_mark`, `no_end_mark`, `exclaims`, `greet_salam`, `greet_dorood`, `greet_salam_aleykom`, `greet_vaght_bekheyr`, `greet_sobh_bekheyr`, `thanks_mamnoon`, `thanks_merci`, `thanks_moteshakeram`, `thanks_sepas`, `thanks_tashakor`, `thanks_damet_garm`.

The server refuses anything else with `422`: a word outside this list, a repeated word, an empty or longer profile,
`own` without a profile, or a profile with another style. It writes its own sentence for each word into the prompt,
as a description of style and not as instructions, so no text of the request reaches the system prompt. Auth,
billing, refunds and the length limit are those of every rewrite. A server older than this contract answers `own`
with `422`, and the row then says the rewrite failed; nothing is written.

Server change: AI Toolkit branch `feature/keyboard-tone-profile`.
