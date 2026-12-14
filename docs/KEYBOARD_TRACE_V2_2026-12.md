# Keyboard trace v2: exact, anonymous, opt-in (14 Dec 2026)

Status: implemented in code behind the existing build flag; not deployed, not enabled in production.
Owner request (14 Dec 2026): the keyboard log must be much more precise. Anonymise it, keep it exact: which keys were pressed, where the person had to press more keys, which phrase was typed wrongly or deleted. Say it in the privacy text with a checkbox; send only after the box is ticked. Put it on Rybbit so the funnel and the typing problems can be read.

This is a deliberate change of the earlier choice in `keyboard/QUALITY_TELEMETRY.md` ("never a key identity"). That choice stays true for everyone who has not ticked the new box.

Marks: **F** = fact checked in code or data, **A** = assumption, **D** = decision taken here (owner can reverse).

## 0. In one paragraph

A new, separate box in the keyboard's privacy page, default off. Ticked, the full keyboard records, in a field that is plain text only, totals per key (how often, where on the key the finger landed, how often it was followed by a backspace) and correction episodes (the short phrase typed, deleted and retyped, with the extra keystrokes it cost). Before anything is queued the text of an episode is scrubbed (digits masked, e-mail, link, phone, code-like words dropped). The order of all taps never leaves the phone. Items carry a random id that is not the account, device or install id, is replaced every 30 days, and is deleted when the box is unticked. The server drops nothing it needs and stores nothing itself; it forwards readable events to Rybbit. The install funnel needs no new code: it is already sent by the app (section d).

## a. What is recorded

### a1. Per tap (in device memory only, folded into per-key totals at once)

| Field | Meaning | Source (F) |
|---|---|---|
| key | the character of the key (letters lower-cased; every digit key is stored as `#`), or one of `space, backspace, enter, tab, shift, mic, other` | `onKey` primaryCode |
| dx, dy | where the finger landed, percent of the key's width and height from its centre; -150..150. Over 50 on either axis means the touch was outside the key's drawn area. | `MirzaTouchAreas.sLastTouch*` and `sLastKey*` (set by `ProximityKeyDetector`) |
| gap | time since the previous tap, kept as the average per key; gaps over 5 s ignored | clock |
| tap or swipe | swipe attempts and swipe words are in the existing typing summary (`swipe_*`); a swiped word is not a tap | existing |
| latency | ms from the key press reaching `onKey` to its character in the field (the keyboard's own time); 50 ms or more is a "slow key" | wrapper around `onKey` |

An offset is recorded only when the touch is on the screen and the key under the finger is the key that was written. When the touch-area bias moved the touch to a neighbour (`MirzaTouchBias`), the offset would be measured against another key, so it is left out (A: the share of such taps is small; it can be counted later if the owner wants it).

Per key, per period, the device sends: `n` (taps), `dx`, `dy` (means), `edge` (touches 35 to 50 percent from the centre), `out` (outside the key), `bs` (taps of this key that were the key just before a backspace within 1.5 s), `miss` (missed-key suspects, e), `gap` (mean ms). At most 40 keys per item.

### a2. Correction episodes

An episode opens at a backspace after typing and holds what was typed, deleted and typed again:

- `w` wrong text (what the backspaces removed, in order) and `f` fixed text (what was typed after, until a space, or until 3 more characters than were removed when the removed text had a space, or 3 s of pause). At most 40 characters each; scrubbed (b). If the text is not known (the delete went further back than the keyboard saw typed, or after paste, dictation, a swipe word, a picked suggestion, an auto-correction, Enter, or a caret move) `w` and `f` are absent and `et = unknown`.
- `del` number of characters removed. `cost` extra keystrokes against the final text: `del` backspaces plus the typed characters that were removed again (so `2 * del` when the text is known). `ov` leading characters that were deleted and then typed again unchanged (the person deleted further back than the slip).
- `ms` first backspace to last retyped character.
- `et` kind of slip: `substitution` (one wrong character), `transposition` (two swapped), `omission` (a character left out), `extra` (a character too many), `same` (retyped unchanged), `removed` (deleted, nothing retyped), `other`, `unknown`.
- `td = true` when the text was dropped by the scrubber; counts stay.

At most 10 episodes per item; more only add to `episodes_dropped`. Totals `episodes_total` and `extra_keys` count all of them.

### a3. Other counters (per item)

`taps`, `backspaces`, `bs_bursts` (4 or more backspaces with gaps of 400 ms or less) and `bs_burst_max`, `missed_suspects`, `slow_keys` and `slow_max_ms`, `suggest_accepted` (picked from the strip, or applied by auto-correction) and `suggest_rejected` (picked the own typed word from the strip, or undid an auto-correction with backspace), `voice_inserts` (dictation text put in the field).

### a4. Context per item

`lang` (`fa`, `en`, `ar`, `other`: the letters page), `field` (`text`, `message`, `web`: from the field's declared type, never the host app), `keyboard`, `app_version`, `platform`, `window_ms`, schema 2.

### a5. Voice and dictation

Not part of this trace beyond `voice_inserts` and the existing `voice` items (stages, `result_ms`, `change_pct_bucket`). What happens after a dictation (delete, continue, idle) is already derived from the existing behaviour trace `V` events (F: `voice_after`). With the new trace: a delete burst after `voice_inserts` is visible in the same item.

### a6. What is not recorded, ever (F, tested)

The ordered list of taps. Any text outside an episode. Host app name or package. Account id, device id, IP address. Clipboard. Text of a field that is not plain text.

## b. Anonymisation and gates

All gates must hold before one tap is kept (tests: `KeyTraceTest`, `TraceFieldGate`):

1. Build flag `QUALITY_TELEMETRY` on (default off in releases; not changed here).
2. The box `mirza_quality_detail`, default off, its own text, revocable. Nothing is recorded or queued while it is off. This box is separate from the existing counters switch.
3. Signed in. A: this is only so the server can authenticate and rate-limit; the account is not in the data and the server never stores it (F in the existing contract).
4. The field is allowed by `TraceFieldGate`: input class text only; variation normal, short message, long message or web edit text. Refused: password (all kinds), e-mail address and subject, URL, person name, postal address, filter, number, phone, date, any field that asks for no suggestions, any field with "no personalised learning", and the actions Search and Go. Private mode (by the person or by the field) and the keyboard's own "sensitive" flag refuse too. If the field becomes sensitive in the middle, everything recorded in that period is discarded.

Identity:

- The random id (`anon`) is a UUID made on the first item after the box is ticked, stored in the app's private preferences, replaced after 30 days, and deleted the moment the box is unticked (a later tick makes a new, unrelated one). It is not derived from the account, the device, the install id or the Android ID (F: `TraceIdKeeper`).
- The payload has no user id, account id, device id or IP. The server sends Rybbit no `user_id` and no `ip_address`, a fixed `hostname` and a fixed `user_agent` (F in the existing forwarder).
- A: a random id that lives 30 days and carries typing habits is pseudonymous, not anonymous in the legal sense. The text says so plainly ("not tied to your account or phone"), and the 30-day life and opt-out deletion are the limit.

Scrubbing (`TraceScrubber`, applied twice: when the episode closes, and again when the item is serialised; the server checks a third time):

- Digits in any script become `#`.
- The whole text is dropped (episode keeps counts, `td = true`) if any word looks like an e-mail address or a handle (`@`), a link or domain (`http`, `www`, `://`, a name ending in `.com`, `.ir`, ...), a phone, card or account number (4 or more digits in a row, separators `- . / , ٫ ٬` ignored), a code (12 or more characters mixing letters and digits), or any word of 24 or more characters.
- A text over 40 grapheme clusters is dropped, never cut.
- A: scrubbing is rule-based; it cannot know that a short ordinary word is a secret (a name, a diagnosis). That is why typed text leaves the phone only inside episodes, only in plain text fields, only after the box, and the box text says "with the text of that phrase".

Fail closed: an item with any value outside the schema, a text that the scrubber would change, or over 8192 bytes is not sent (F: `QualityJson.serialise`).

## c. Retention and access

- On the phone: in memory until the period ends (keyboard closed, field changed, 60 s idle, 300 taps, 10 episodes); then in the app-private outbox (at most 50 items, oldest dropped), deleted when sent, when the box is unticked, when the person signs out, or when the build flag is off.
- Server (ai-toolkit): no database. Validates, counts Prometheus metrics (labels platform, version, keyboard; no text), forwards events to Rybbit, drops. Duplicate ids ignored for 24 h. Request bodies are never logged.
- Rybbit: A: retention is set per site in Rybbit. D: create a separate site "keyboard-trace" (not the install-funnel site 6) with data retention 90 days, readable by the owner and support only (named accounts, no public share link). Episode text lives only in Rybbit event properties `wrong` and `fixed`; deleting the site deletes it.
- A person who unticks the box stops all new data at once and deletes unsent data. Data already in Rybbit cannot be linked to them (no account in it); it ages out at 90 days. The privacy policy page must get a line saying this (not changed here: the policy text is the owner's).

## d. Funnel: install to first success (stable names)

The funnel is already sent by the app, with no new code (F: `FirstRun`, `Monitoring.event`, `AppStart`). The events go to the app's Rybbit site (`site 6`, host `keyboard.getmirza.ir`, per-install `user_id`); `monitoring/keyboard-funnel/weekly.sh` already reads some of them. Only people who allow usage reports send them (existing switch). Event names are the contract; do not rename without versioning.

| Step | Rybbit event | Filter (property) | Notes |
|---|---|---|---|
| 1 Install and open | `app_open` | | first open of the app |
| 2 Enable the keyboard | `first_run_step` | `step=enable_keyboard`, `result=done` | |
| 3 Select the keyboard | `first_run_step` | `step=pick_keyboard`, `result=done` | |
| 4 Sign in (online mode) | `first_run_step` | `step=sign_in`, `result=done` | skipped in offline mode: `result=skipped` |
| 5 First key (first typed word) | `first_run_step` | `step=first_typed_word`, `result=done` | a word ended by a space, in a non-private field |
| 6 First dictation started | `dictation_start` | | |
| 7 First success | `first_run_step` | `step=first_dictation_text`, `result=done` (also `first_dictation`) | text reached a field |

Drop-off reasons: `first_run_dead_end` with `where` = `keyboard_no_internet`, `keyboard_sign_in`, `session_ended`, `settings_status_failed`. Each event carries `ms_since_install`.

Typing-quality events, sent by the server to the trace site (names are the contract):

| Event | One per | Properties |
|---|---|---|
| `kb_trace_summary` | item | `lang, field, app_version, keyboard, window_ms`, every counter of a3 |
| `kb_key_stats` | key in the item | `key, n, dx, dy, edge, out, bs, miss, gap, lang, field` |
| `kb_correction` | episode | `wrong, fixed, deleted, cost, overdelete, ms, edit_type, text_dropped, lang, field` |
| `kb_problem_backspace_burst` | item with bursts | `count, max` |
| `kb_problem_missed_key` | item with suspects | `count` |
| `kb_problem_slow_key` | item with slow keys | `count, max_ms` |

`anonymous_id` on all of them is the random trace id.

D (the one open decision): the funnel events use the install id; the trace uses its own random id. They cannot be joined per person. The cost: you cannot ask "did the people who dropped at step 5 have typing problems?" for the same person; you can only compare by `app_version`, `lang`, day. The gain: an install id and typed text never sit under one id. If the owner wants the join, set `anonymous_id` to the install id for opted-in people and say so in the box text.

## e. Typing problems as events (what each one means)

| Problem | Event or field | Rule | Reads as |
|---|---|---|---|
| Error and repair | `kb_correction` | episode, with `edit_type` and `cost` | what slips are common, and how many extra keystrokes they cost |
| Repeated backspace burst | `kb_problem_backspace_burst` | 4 or more backspaces, each within 400 ms | long deletes: people delete whole words by hand (a missing whole-word delete, or an auto-correction that went wrong) |
| Missed-key suspect | `kb_problem_missed_key`; `miss` and `out` in `kb_key_stats` | touch outside the key's area, then a backspace, then another letter within 3 s | the key is too small or too close to a neighbour for this thumb; check `dx`, `dy` (the drift direction) |
| Slow key | `kb_problem_slow_key` | key press to character 50 ms or more | the keyboard is slow; compare with `app_version` |
| Suggestion turned down | `suggest_rejected` | picked own word, or undid an auto-correction | auto-correction is wrong too often for this language |
| Blamed key | `bs` in `kb_key_stats` | the key before a backspace within 1.5 s | keys people hit wrongly most often |

## f. Reading the data

### f1. Rybbit set-up (done by a person with an admin login for the Rybbit organisation)

1. Create site `keyboard-trace`, domain `keyboard.mirza`. Set data retention 90 days. Do not enable public sharing.
2. Put its id in `RYBBIT_QUALITY_SITE_ID` of the dictation service; `RYBBIT_URL` and the API key as before; only then `QUALITY_TELEMETRY_ENABLED=true`. (Not done here: production configuration is not touched.)
3. Funnel "Install to first success" on the app site (site 6): steps 1 to 7 of section d, in order, conversion window 7 days.
4. Funnel "First run dead ends": `first_run_step` (`step=enable_keyboard`, `result=done`) then `first_run_dead_end`, to see where people stop.
5. Saved views on the trace site: events grouped by property.
   - Key problems: event `kb_key_stats`, group by `key`, sort by sum of `bs` and `miss`.
   - Slip kinds: event `kb_correction`, group by `edit_type`, sum `cost`.
   - Costly corrections: event `kb_correction`, filter `cost >= 8`, show `wrong`, `fixed`.
   - Problems by version: events `kb_problem_*`, group by `app_version`.
   - Edge hits: `kb_key_stats`, sum `edge` and `out` over `n`, group by `key`.

Numbers to watch (computed from the events): extra keystrokes per 100 taps `sum(extra_keys) / sum(taps) * 100`; share of taps outside a key `sum(out) / sum(n)`; auto-correction undo rate `suggest_rejected / (suggest_accepted + suggest_rejected)`.

### f2. How to read the trace (one page for support)

1. A person writes in and says "the keyboard types wrong letters". Ask them to tick the box in Settings, Privacy ("ردیابی دقیق تایپ"), type for a day, and tell you roughly when.
2. You cannot find a person by account (there is no account in the data). Look at the time window and `app_version` and `lang`. Treat the data as a sample of everyone who ticked.
3. Open `kb_key_stats`. A key with a high `bs` or `miss` share is the key people press wrongly. `dx` positive means the finger lands to the right of the centre (screen coordinates), `dy` positive means below the centre. A mean near 0 with a large `out` means a wide spread, not a drift.
4. Open `kb_correction` for the same window. `edit_type = substitution` with `wrong` and `fixed` letters that sit next to each other on the layout confirms a missed key; `transposition` and `omission` point to speed, not to key size.
5. `cost` is the number of extra keystrokes. A few corrections with a high cost (8 or more) mean people retype whole words; look at `kb_problem_backspace_burst`.
6. `text_dropped = true` means the text held a number, address, link or similar and was removed on the phone. You will never see it; the count is still real.
7. Never try to identify a person from `wrong` and `fixed`. If a text looks personal, tell the owner: the scrubbing rules must be tightened, and the item deleted from the site.
8. If a person asks to stop: tell them to untick the box. That deletes unsent data and the random id. Data already received cannot be tied to them and is deleted after 90 days.

## g. What is not done

- The consent box is in the full keyboard's privacy page only. The voice keyboard has no key-level typing to record.
- The privacy policy page text (`getmirza.ir`), the store listings and the data-safety forms (Google Play) must be updated before the flag is turned on in a store build. That is the owner's text and a publication gate.
- The Rybbit site, the funnels and the saved views (f1) are not created: they need an admin login; the server and the keyboard only produce the events.
- No production setting changed; flags off; nothing deployed.
- Not measured: the share of taps without an offset (touch bias moved the key), the load of the `onKey` timing wrapper on slow phones (A: two clock reads per key), the real scrubbing miss rate on real text (A: needs a review of a sample from the test group before any wider use).
