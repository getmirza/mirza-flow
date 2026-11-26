# Voice panel and Mirza rewrites

In the full keyboard, open the Mirza row to tidy text, choose a tone, translate
to English, or make a bulleted list. Tone, English and bullets use the selection
when there is one and the whole field otherwise. The keyboard shows the result
and the original before applying the person's choice.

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

## Rewrite API

`POST /dictation/cleanup` uses the existing cleanup authentication, caller
workspace billing, and limit of 1–8000 characters in `text`.

| Request field | Value |
| --- | --- |
| `text` | The text, selection, or transcript to transform. |
| `style` | `formal`, `friendly`, `shorter`, `register` (spoken ↔ written Persian), `english` (natural English), or `bullets` (one idea per line starting with `• `). Omit it or send `null` for plain cleanup. |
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
