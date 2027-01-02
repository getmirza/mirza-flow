# Word reports — server contract (spec ا۶, WP C2b)

Status (22 Dec 2026): the full keyboard has a configured word endpoint.
The word sample channel is separate from the content-free quality summaries.
The combined notice's disagreement button turns off both. Each privacy switch
can subsequently be controlled separately. Previously saved opt-outs take
precedence over the defaults. See QUALITY_TELEMETRY.md for the measurement rules.

Owner decisions: spec principle 5 and row ا۶ (3 Azar 1405: "words go to the server for analysis and evaluation");
decision 14 (closed 3 Azar: correction events only, never full text; only after «موافقم» on first run; replaced by the owner, 22 Dec 2026: on by default, «مخالفم» or the switch turns it off). Using the data
to train a model is a separate owner decision and is NOT allowed by this contract.

## What the app sends

Only `WordReporter` (`fullkeyboard/mirza/src/main/java/app/getmirza/keyboard/full/WordReporter.kt`) sends words.
Plan rule 12: no other code may. The misses of a test build (below) go through the same class.

`POST {WORD_REPORT_URL}/events`, `Content-Type: application/json; charset=utf-8`, no account token, no cookie:

```json
{"report_id": "3f0c…(random UUID)", "events": [
  {"kind": "auto_correct", "typed": "تهارن", "suggested": "تهران", "chosen": "تهران", "at": 1795659102806},
  {"kind": "restore",      "typed": "تهارن", "suggested": "تهران", "chosen": "تهارن", "at": 1795659104012}
]}
```

- `kind`: `auto_correct` (space wrote the keyboard's correction), `pick` (the person tapped a word in the bar),
  `restore` (the person took the typed word back).
- `typed`, `suggested`, `chosen`: one word each, letters, combining marks, half-space, `'` or `-` only, at most 32
  characters. The app refuses anything else, so no digit, space, `@` or sign ever arrives. The server must refuse it too.
- `at`: the phone's time in milliseconds.
- `report_id`: a random id made on the phone for word reports only. It is not the account id, not the usage events'
  id and not the device id. A delete request makes a new one.
- At most 20 events per request; the app sends in the background, when 20 wait or when the field closes. Offline,
  at most 200 events wait on the phone (in memory); the oldest go first.

The app never sends (each has a test in `WordReporterTest` or `MirzaTrustTest`): text of a password, one-time-code,
card, IBAN («شبا»), phone, number, address or e-mail field; anything in private mode (the person's switch, a password
or one-time-code field, an incognito tab); a pasted word or a word the cursor was put on; anything after «مخالفم» or
with the switch off; whole sentences or the field's text.

`POST {WORD_REPORT_URL}/delete`, body `{"report_id": "…"}`: delete every event stored under that id. The app sends it
from «درخواست پاک شدن داده‌هایم» (settings → حریم خصوصی), before any new events, also with word reports off. Every
requested id is saved on the phone until the server answers 2xx (two requests keep both ids); offline it is retried
at every app start and every 15 minutes while the app runs, so the server must treat a repeated delete as success.

Answers: `2xx` = taken; anything else or no answer = the app keeps the events (up to the cap) and tries later.
The server must accept the same batch twice without harm (an answer lost on the way makes the app send it again):
dedupe on (`report_id`, `at`, `typed`, `chosen`).

## Misses (owner, 1 Jan 2027): a test build only

The places the keyboard did not serve the person. They carry more than one word (a changed dictation is a stretch of
text), so the first notice does not cover them. They are OFF until the person accepts their own notice
(`MirzaWordReports.MISS_BODY`, shown after the first notice is answered; the text waits for the owner's approval), and
they exist only in the misses test build: `./gradlew :mirza:assembleDebug -PmissTest=true` (package
`app.getmirza.keyboard.misstest`, version name `…-alpha-misses`, installs beside the real keyboard, never updates
itself). `-PmissCapture=true` with `-PversionSuffix=-alpha…` gives the keyboard itself the same capture (the test package cannot
sign in); that APK goes to the owner only, never to a channel or a store. Every other build has no address for them (`WORD_MISS_URL` is empty, and `MirzaWordReports.missAddress` also
refuses a version name without `-alpha`), so no hook does any work and nothing is recorded.

`POST {WORD_MISS_URL}/misses` = `https://staging.getmirza.ir/api/ai/v1/dictation/words/misses` (the trial database; the
corrections above keep going to the live address). No account token. The same `report_id` as the corrections.

```json
{"report_id": "3f0c…", "app_version": "1.2.16-alpha-misses", "events": [
  {"id": "…uuid", "at": 1798761600000, "lang": "fa", "kind": "no_offer", "word": "کیانی", "letters": 5, "offered_at": null,
   "strips": [{"letters": 1, "words": ["ک", "که", "کار"]}, {"letters": 3, "words": ["کیا", "کیان"]}]},
  {"id": "…", "at": 1798761601000, "lang": "fa", "kind": "swipe_fix", "written": "سال", "guesses": ["سال", "سلام"],
   "chosen": "سلام", "via": "pick", "path": [[212, 480, 0], [640, 455, 180]], "keys": [["س", 250, 500], ["ل", 750, 500]]},
  {"id": "…", "at": 1798761602000, "lang": "fa", "kind": "voice_fix", "before": "ساعت ## بیا", "after": "ساعت ## بیایید", "ms": 8400}
]}
```

Common fields: `id` a random UUID made when the miss is recorded (the same on a retry, so the server dedupes on
`report_id` + `id`); `at` the phone's time in milliseconds; `lang` the language of the keys then (`fa`, `en`, `ar`,
`other`); `app_version` the build's version name (letters, digits, `.` and `-`, at most 32).

### `no_offer`: a word the bar did not offer, or offered late (`MirzaNoOffer`)

Only a word typed from the keys, letter by letter, from its first letter (not a swipe, not a paste, not a word the
cursor was put on, not an auto-corrected word: that is an `auto_correct` event).

- `word`: the word that ended in the field: the typed word (space or a sign ended it), or the bar's word the person tapped.
- `letters`: how many letters the keys had typed when the word ended (UTF-16 units of the typed word, 2..32). For a word
  typed to its end this is its length; for a word picked from the bar it is the count typed before the tap.
- `offered_at`: the smallest count of typed letters at which the bar showed `word`, or `null` if it never did. The
  bar's copy of the whole typed word does not count: for a word typed to its end only the counts below `letters` are looked at.
- `strips`: what the bar showed at each count of typed letters (`letters` 1..), in order, at most the first 12 counts
  and 10 words each; only entries that are one word (same rule as the corrections), and never the person's saved
  texts. A count is missing when the bar did not change at that letter (fast typing). Letters erased take their strips with them.
- Sent when `offered_at` is `null`, or when `letters >= 5` and `offered_at > 5`. Not sent: a word offered in time, a
  one-letter word, and a word for which the bar showed nothing before it was whole (it had no chance).
- Cannot capture: the bar shown before the first letter (next-word offers; the server takes counts from 1), the first
  word typed right after a swiped word when no space or sign key came between, and a Persian word with a half-space as a whole (the
  engine ends a word at the half-space key, so each part counts by itself).

### `swipe_fix`: a swipe read wrong (`MirzaSwipePath`, `MirzaRedoProbe`)

- `written`: the word the swipe wrote. `guesses`: the bar's words right after the swipe (at most 10, one word each).
- `chosen`: the word the person ended with instead. `via`: `pick` (a word tapped on the bar: another guess, or after
  erasing), `swipe` (erased, then swiped again), `typed` (erased, then typed with the keys).
- `path`: the finger's way as `[x, y, t_ms]`, at most 64 points (a longer swipe keeps every 2nd, 4th, … point; the
  first and the last point are always there). `keys`: the letter keys as `[label, x, y]` (the key's middle; at most 60).
  `x` and `y` of both go from 0 to 1000 across the keyboard's width and height; `t_ms` is milliseconds from the swipe's start.
- Sent when the person taps another word of the bar for the swiped word, or erases the swiped word and writes another
  within 60 seconds. Not sent: the same word written again, a replacement that is not one word, a cursor moved elsewhere.
- Cannot capture: a swipe the person left wrong, a swiped word edited letter by letter into another word after other
  words were written, and a swipe that wrote nothing.

### `voice_fix`: a dictation changed with the keys (`MirzaVoiceFix`)

- `before`: the last dictation as the voice screen wrote it (at most 1000 characters). Empty: the dictation failed
  (not a cancel, a missing sign-in or no credit). `after`: that stretch as the keys left it. With an empty `before`:
  what the keys wrote at that place, at most 200 characters, or empty.
- `ms`: milliseconds from the moment the dictation was written (or failed) to the last reading of the field that saw
  the change; at most 3 600 000.
- How: when the person goes from the voice screen to the keys, the last dictation is marked if the field holds it right
  before the cursor. The field is read again 0.7 s after the person pauses (never on a key), and the miss is sent when
  they go back to voice or the keyboard closes. Only the dictation's own stretch is compared: text written after it is
  cut off at the dictation's last 12 characters where they still stand (else at 64 characters more than the dictation);
  a field that no longer holds half of the dictation (sent, cleared) ends the watch with the last reading.
- Every digit goes as `#`; a text with `@`, `://`, `www.` or a domain name is not sent at all. Not sent: a dictation
  left as written, one that only got text after it, one where only digits changed.
- Cannot capture: a change in an earlier dictation of the same visit to the voice screen (only the last is marked), a
  dictation rewritten completely (it looks like a sent message), a fix made with the voice screen's own keys, a change
  after a paste, an emoji or «مرتب کن» (the watch ends: that text is not the keys'), a field longer than 20 000
  characters or one that does not share its text, and a change made before the first reading when the message is sent
  within 0.7 s. A paste made with the app's own menu is not seen by the keyboard: if it lands inside the stretch it is part of `after`.

### Gates and answers

The misses go through a second `WordReporter` (path `misses`), so every gate of the corrections holds (tests:
`MirzaMissesTest`, `MirzaMissCaptureTest`): private mode, a field that is not ordinary text, a sensitive field, the
privacy fence, the word switch off (it turns the misses off too), the consent generation (nothing kept before a «نه»
is sent), at most 200 waiting and 20 per request. «درخواست پاک شدن داده‌هایم» drops the misses that wait, asks BOTH
servers to delete the old id (`{WORD_MISS_URL}/delete` too, saved until it answers 2xx), and leaves the misses off until a new yes.
Nothing of a miss goes to logs, usage events or error reports: the app's log has one line per request of the misses,
`D/misses: batch no_offer=2 swipe_fix=1 voice_fix=0 status=204` or `delete status=204` (the time, the count of each
kind and the status only).

Answers of `/misses`: `204` taken; `413` or `422` the batch is dropped (it would be refused again) and counted in the
usage event `keyboard_miss_refused` (the status only); anything else (`429`, `503`, no answer): kept and tried later.
Server limits: 128 KB a body, 20 events, 60 batches an hour per `report_id`; kept 90 days. Other signals: the usage
event `keyboard_misses_choice` (`on`) for the notice's answer; the counts by kind are the server's (back office).

## What the server must do

1. Store word events in their own database or schema, apart from accounts, payments and usage events. No name, phone,
   e-mail, account id or IP address is stored with them; the access log of the endpoint drops the client IP or
   truncates it, and keeps no body.
2. Keep events for at most 12 months (owner to confirm the number), then delete them automatically. Proposed default
   in the policy draft: 12 months.
3. Delete by `report_id` within 30 days of a delete request, and log that it was done (time and id only).
4. Limit reading to named members of the Mirza team. Every read (who, when, what query) goes to an access log that is
   kept and can be reviewed.
5. Use the data for analysis and evaluation of the keyboard's suggestions and corrections only (owner, 3 Azar). Not
   for training a model, not for advertising, not shared with others, until the owner decides otherwise and the policy
   says so.
6. Rate-limit by `report_id` and refuse bodies over 64 KB.
7. Monitoring: count of accepted and refused batches, of delete requests and their completion; an alert when deletes
   wait longer than 30 days.

## Open for the owner

- The retention period (proposed 12 months) and the team members who may read.
- Whether Google Play's user data policy needs more (the review of its current text is still open, spec decision 14).
