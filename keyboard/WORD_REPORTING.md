# Word reports — server contract (spec ا۶, WP C2b)

Status (26 Nov 2026): the app side is built; **the server does not exist**. The app's address is unset
(`WORD_REPORT_URL = ""` in `fullkeyboard/mirza/build.gradle`), so no build keeps or sends a word. Setting the address
needs (1) this server, built and reviewed in the server repo by its owning session, and (2) the owner's approval of the
policy text (`keyboard/PRIVACY_WORDS_DRAFT.md`) and of the first-run screen (plan C2b human gate).

Owner decisions: spec principle 5 and row ا۶ (3 Azar 1405: "words go to the server for analysis and evaluation");
decision 14 (closed 3 Azar: correction events only, never full text; only after «موافقم» on first run; replaced by the owner, 22 Dec 2026: on by default, «مخالفم» or the switch turns it off). Using the data
to train a model is a separate owner decision and is NOT allowed by this contract.

## What the app sends

Only `WordReporter` (`fullkeyboard/mirza/src/main/java/app/getmirza/keyboard/full/WordReporter.kt`) sends words.
Plan rule 12: no other code may.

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
