# Keyboard trace v2: exact, anonymous, opt-in (14 Dec 2026)

Status: implemented in code behind the existing build flag; not deployed, not enabled in production. Updated 14 Dec 2026 (second owner request): environment context, host app category, struggle signals, session story, alert design (sections h to k).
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

`lang` (`fa`, `en`, `ar`, `other`: the letters page), `field` (`text`, `message`, `web`: from the field's declared type), `keyboard`, `app_version`, `platform`, `window_ms`, schema 2, and the optional blocks `host`, `env`, `ui` (sections h and i). Schema stays 2: the blocks are optional, an older device sends none.

### a5. Voice and dictation

Not part of this trace beyond `voice_inserts` and the existing `voice` items (stages, `result_ms`, `change_pct_bucket`). What happens after a dictation (delete, continue, idle) is already derived from the existing behaviour trace `V` events (F: `voice_after`). With the new trace: a delete burst after `voice_inserts` is visible in the same item.

### a6. What is not recorded, ever (F, tested)

The ordered list of taps. Any text outside an episode. The package of an app that is not on the allow-list (section h). Account id, device id, advertising id, IP address. Clipboard. Text of a field that is not plain text. Section a4's earlier rule «never the host app» is replaced by section h: the owner decided (14 Dec) that behaviour differs by host app and the box text now says so.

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

## h. Environment and host app (added 14 Dec 2026)

Why: the keyboard behaves differently by host app (Telegram, Bale, Eitaa, messages, browsers) and by phone. A typing or struggle number without them cannot be acted on. Same gates as everything above: build flag, box ticked, signed in, an allowed field. Nothing here exists when the box is off (F: tests `envAndHostAreSentOnlyAfterConsent`, and the env is not even read).

Each item is one typing period in one field of one app, so the per-app breakdown is the item itself: key stats, problems and corrections of an item all belong to its `host`. The server groups by `host`; no separate per-app item exists. D.

### h1. `host`

| Property | Meaning |
|---|---|
| `host.cat` | `telegram, bale, eitaa, whatsapp, sms, browser, notes, email, social, mirza, other` |
| `host.pkg` | The package id, only for a package on the allow-list (`HostApps.kt`, mirrored in `quality.py`); absent for `other` |

An unknown package is `other` with no package. The allow-list is code, so adding an app is a reviewed change on both sides. A package in the wrong category, or any package with `other`, makes the item invalid on the device (fail closed) and on the server (422). The package of the app comes from `EditorInfo.packageName` (F: Android sets it).

### h2. `env` (once per item)

| Property | Meaning | Form |
|---|---|---|
| `maker`, `model` | hardware maker (lower case) and model | `[a-z0-9 _.-]{1,24}`, `[A-Za-z0-9 _.+-]{1,40}` |
| `sdk`, `os` | Android API level and release | 1..99, `[A-Za-z0-9.]{1,12}` |
| `w`, `h`, `dpi` | screen width and height in dp, density | numbers |
| `locale` | phone language and country, e.g. `fa-IR` | `[a-z]{2,3}(-XX)?` |
| `build` | this keyboard's version code | number |
| `set` | the keyboard's settings snapshot | allow-list below |
| `imes` | package ids of the other enabled keyboards (never this one), at most 8 | package id form |

Settings snapshot (`TraceEnvRules.SETTINGS`, mirrored in `quality.py`; no other key can be sent): `layout` (persian_full, persian_split), `theme` (phone, light, dark), `dark` (bool), `digits` (persian, latin, auto), `key_font` and `height` (50..200 percent), `number_row`, `borders`, `sound`, `offline_model`, `suggestions`, `swipe` (bool), `vibrate_ms` (0..500), `langs` (enabled languages, `ar-en-fa` form). Values are words from a fixed list, numbers or booleans: no field can carry text. A value outside its form is dropped on the device by `TraceEnvRules.clean`; a value that still got through fails the whole item.

Not sent, ever: Android ID, serial, IMEI, advertising id, IP, account id, the phone's name, installed apps other than keyboards, a list of all apps. A: maker + model + OS version + screen size + locale is not unique in aggregate, but a rare model is a weak fingerprint; the server keeps no database and Prometheus caps the model label at 64 values. The 90-day Rybbit retention is the limit.

The env is built at most every 5 minutes (`TraceEnvCache`), only when an item is made and the box is ticked. Size: the whole item may be 12288 bytes (it was 8192 before the new blocks); the largest possible item is under that (F: test `theBiggestPossibleItemStillFitsTheByteCap`).

## i. Struggle signals (added 14 Dec 2026)

Goal: find where a person struggles before they complain. The phone turns UI actions into signals (`StruggleDetector`) and sends names, whole seconds and counters. No text, no key, no coordinates. UI actions are recorded only where the trace may record (same field gate), so a password field never shows an emoji panel opened.

### i1. UI actions (stable names; add, never rename)

`emoji_open, emoji_tab, emoji_scroll, emoji_pick, emoji_close, lang_switch, lang_sheet_open, settings_open, settings_change, settings_leave, voice_start, voice_result, voice_insert, voice_cancel, rewrite_apply, rewrite_undo, clip_open, clip_paste, clip_close, hide_tap`.

Wired in the full keyboard now (F, `MirzaFullKeyboardService`, `MirzaEmojiPanel`, `VoiceTurn`): all except `settings_change`, `settings_leave`, `rewrite_apply`, `rewrite_undo`. Those four are defined and tested in the detector but have no call site yet: settings change in another screen, and the rewrite undo, need hooks in code I did not touch. Until then `settings_bounce` and `rewrite_undo` stay at 0 in production data. `hide_tap` is wired to the back key that hides the keyboard (F: `closeByBack`); the keyboard has no separate hide button in the code I found (A).

### i2. Signals (counters per item; the definition is the threshold)

| Signal | Definition | Answers |
|---|---|---|
| `emoji_not_found` | emoji panel closed with no pick, after 3 or more tab taps or 6 or more scrolls | Cannot find the emoji they want: search missing, categories unclear |
| `emoji_closed_no_pick` | panel closed with no pick, little browsing | Opened by accident, or the panel is in the way |
| `emoji_tab_hopping` | 3 or more tab taps, then a pick | Finds it, but with effort |
| `emoji_long_scroll` | 6 or more scroll gestures, then a pick | Long lists: a recent or search row would help |
| `lang_toggle_repeat` | 3 language switches within 10 s | Typing in the wrong language; the switch key is hard to use |
| `settings_bounce` | settings opened, left with no change | Did not find what they looked for |
| `settings_reopen` | settings opened again within 5 min | Same |
| `voice_cancel` | dictation started, then cancelled | Distrust, noise, or an accidental start |
| `voice_redo` | dictation started again within 30 s with no insert between | The result was wrong or never came |
| `voice_edit_immediate` | text deleted within 5 s of a dictation insert | The result needs fixing at once |
| `rewrite_undo` | rewrite undone within 60 s | The rewrite is not what they wanted |
| `clip_open_no_paste` | clipboard panel closed with no paste | The item they wanted is not there |
| `hide_repeat` | 3 hide taps within 10 s | Cannot close the keyboard |
| `abandon_emoji`, `abandon_clip`, `abandon_voice` | the period ended while the feature was open or unfinished | Gave up, or the keyboard went away |

Typing signals come from the counters of section a3: `bs_bursts`, `missed_suspects`, `suggest_rejected` (retry after an error, many deletes, auto-correction turned down).

Time to first result (`ttf`, ms): `emoji` open to first pick, `clip` open to first paste, `voice` start to insert. A long time with no signal is also a finding.

### i3. Friction score (per item, 0 to 100)

`friction = min(100, sum(weight(signal) * count) + 2 * bs_bursts + missed_suspects + suggest_rejected)`. Weights: `emoji_not_found` 3, `voice_redo` 3, `lang_toggle_repeat` 2, `settings_bounce` 2, `settings_reopen` 2, `voice_cancel` 2, `voice_edit_immediate` 2, `rewrite_undo` 2, `hide_repeat` 2, `abandon_emoji` 2, `abandon_voice` 2, the others 1. D: the weights are a first guess (A); look at the distribution after the first week and change them with a version note. The score is for ranking sessions and for alerts, not a measure of a person.

### i4. `ui` block in the item

`ui.tl` (at most 40 entries `name@second`, seconds since the first UI action of the period, consecutive scrolls folded into one), `ui.sig` (signal to count), `ui.ttf`, `ui.fr`. The server accepts only the names above.

## j. Observability

### j1. Rybbit events (names are the contract)

Added to the existing `kb_*` events (section d). Every `kb_*` event of an item also carries `host`, `host_pkg` (when known), `device_model` and `sdk`, so any of them can be grouped by app or phone. One Rybbit property is at most 2048 characters (existing rule), so the large parts have their own events.

| Event | One per | Properties |
|---|---|---|
| `kb_env` | item with env | `device_maker, os, screen_w, screen_h, dpi, locale, build, imes, set_<setting>` |
| `kb_session_story` | item with UI actions | `story` (the `name@second` list), `actions`, `friction` |
| `kb_struggle` | signal in the item | `signal, count, friction` |
| `kb_feature_open` | feature opened in the item | `feature` (`emoji, clip, voice, settings`) |
| `kb_feature_done` | feature reached its result | `feature` |
| `kb_feature_time` | feature with a time to result | `feature, ms_to_result` |

Per-feature funnels (Rybbit, the trace site): for each feature, step 1 `kb_feature_open` with `feature=<f>`, step 2 `kb_feature_done` with `feature=<f>`. Conversion below baseline is the feature's problem (for example emoji: open then pick). These are per item (one typing period), not per install: the trace has no install id (section d, D).

### j2. Session story view

Rybbit "Sessions"/events filtered by one `anonymous_id` (the random trace id), ordered by time: `kb_session_story` rows read as a timeline, `kb_correction`, `kb_problem_*` and `kb_struggle` rows in the same minutes show what went wrong. Only for the opted-in random id, no text outside correction episodes, never a person. To find an id from a report: the person cannot give it (it is not shown); use the version, phone model and time. D: do not add a screen that shows the id to the person; it would make the pseudonym a handle.

### j3. Sentry

While the box is ticked, the Sentry scope of the keyboard app carries the tag `kb_trace_session` with the random trace id (F: `QualityHub.tagSentry`); unticked, the tag is set empty. A crash or non-fatal error in Sentry can then be searched with the same id in Rybbit. Sentry also gets the app's usual tags and no text (existing scrubber). Not done: Sentry is not fed any UI action (A: breadcrumbs of UI actions would be useful for crashes but need a review of what the existing breadcrumb scrubber keeps; that is the next step, not a gate for this change).

### j4. Alerts (designed, not enabled)

Prometheus counters on the server (labels: platform, app_version, keyboard, plus the one named): `mirza_toolkit_keyboard_struggle_total{signal}`, `..._struggle_host_total{signal,host}`, `..._struggle_device_total{signal,device}`, `mirza_toolkit_keyboard_keytrace_total`, `..._keytrace_host_total{host}`, `..._keytrace_device_total{device}`, `..._friction_total`. The `device` label is the phone model, capped at 64 values (the rest is `other`). The rules in `docs/keyboard-trace-alert-rules.yml` of the toolkit repo fire when the 6-hour rate of a signal per item, for a version, host app or phone model, is more than twice its 7-day rate and at least 20 items were seen. They go through the existing Alertmanager, whose relay sends the text to the owner through the Mirza bot (same path as `monitoring/host-alerts`). Not enabled: the file is not in the loaded rules directory. To turn on: copy it to `monitoring/host-alerts/rules/`, run its test with `promtool test rules`, reload Prometheus. Needs a decision on the thresholds after one week of real data (A: the first thresholds are guesses).

## k. How to read it: questions each signal answers

1. Missed-key rate per host app: `kb_key_stats` sum of `miss` over sum of `n`, grouped by `host`. A high rate in `whatsapp` and not in `bale` points to that app's field (layout, suggestion bar), not to the keys.
2. Missed-key rate per phone model: the same, grouped by `device_model`, filtered to models with at least 20 items. A model with a high `out` share and a high `screen_w` ratio points to key size on that screen.
3. Where do people give up on emoji: funnel `kb_feature_open feature=emoji` then `kb_feature_done feature=emoji`, then `kb_struggle signal=emoji_not_found` grouped by `host`. A: if it is high everywhere, add emoji search; if only in one app, look at that app's field.
4. Are language switches a problem: `kb_struggle signal=lang_toggle_repeat` per `host` and per `set_langs`. People with three languages on and repeated toggles need a better switch, not fewer languages.
5. Is dictation trusted: `voice_cancel`, `voice_redo`, `voice_edit_immediate` per `app_version` and per `set_offline_model`. Offline model on with high `voice_redo` means the offline result is worse than the server's.
6. Does a version make things worse: `kb_trace_summary` sum of `extra_keys` over `taps` and the friction mean by `app_version`; compare the week before and after.
7. Does another keyboard on the phone matter: `kb_env` `imes` contains a known keyboard package versus not, compared on friction. A: a small effect, look only if the counts are large.

Support page ("how to read", extends section f2): to read one session, filter Rybbit to the random id, open `kb_session_story` (the action list), then the `kb_struggle` and `kb_correction` rows of the same minutes; `friction` above 20 is a bad session, above 50 is a very bad one (A: first guess). Never try to learn who it is. If the data of one session looks personal (an episode text), report it to the owner so the scrubber is tightened.

## l. Added decisions and what is not done (14 Dec 2026)

- Production flag, Rybbit site and the alert file stay off. Not tested on a real phone here: the UI hooks run on a device only. The unit tests drive the same detector with scripted actions (F: `TraceContextTest`); the service wiring is checked by build only.
- The privacy policy page and the store data-safety forms must list the new items (phone model and OS, keyboard settings, other keyboards, host app, UI actions) before a store build with the flag on. The in-app box text already lists them (`TraceConsentText`).
- Open: the four unwired actions (i1), Sentry breadcrumbs of UI actions (j3), the weights and thresholds (i3, j4).
