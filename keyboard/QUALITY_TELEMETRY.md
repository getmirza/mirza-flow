# Keyboard quality telemetry (typing, swipe, dictation)

Scope: the two Mirza keyboards only (`keyboard/` voice keyboard, `fullkeyboard/` full keyboard). The Qalam app (`app/`) is out of scope and must not change behaviour.
## Product goal and defaults

Owner direction, 22 Dec 2026. Minimize the user's effort to express their intent.
Review confirmed restores first (3 points), every delete action (1 or 2 points),
and every voice-to-keys transition. A return alone does not establish a failure.
Keep the explicit screen transition separate from inferred manual compensation.
An entire word removed by one backspace counts as one action. Reports do not
prove that the host accepted every edit. The content-free quality stream is
on by default for signed-in eligible fields. An explicit refusal overrides the
default. The combined notice also controls the separate word sample stream
described in WORD_REPORTING.md. Do not copy words into general telemetry.

## Aggregate schema 3 (1.2.8)

This section supersedes the older contracts below for Android builds from this branch.
QualityHub installs content-free summaries with ordered edit and input-mode actions. Legacy detail consent, key labels, offsets, key sequences,
host package names and saved v1/v2 batches cannot enter the new sender. Sign-in and the build switch are required.
The privacy setting mirza_quality_stats_v3_actions defaults on when no prior preference
exists (owner, 22 Dec 2026). Explicit choices override older settings. An upgrade reads
mirza_quality_stats_v3 then mirza_quality_stats before applying the default.
Swipe ranking must never send candidate strings to diagnostic logs or breadcrumbs. The privacy page also
offers a separate, five-minute, local-only counter view. It starts empty, never enters the queue, and
expires against monotonic time. The old detailed sender is disabled.

A fresh random session_id ties typing summaries and voice turns within one input view. language is
the starting layout (unknown on the voice keyboard), device is a screen-size class, os_major is
the integer OS release. Sensitive, unknown and non-text fields and known challenge hints are
excluded. Context structured means code mode, ASCII or suppressed suggestions in an otherwise
allowed text input. A challenge indistinguishable from normal prose may remain unclassified.

- Each action carries an allowlisted kind, source, target and relative time rounded
  to 100 ms since field entry. Item UUID and position distinguish equal timestamps.
  At 126 actions, a partial flush preserves pending corrections and the field clock.
  There is no ordinary character history. A delete counts one press or held step,
  including an undo-triggering press. delete_word indicates a whole-word operation.
  Most host apps cannot confirm actual text removal. Undo is separate evidence
  of an engine reversal and ends the pending delete run. Only the first delete
  inherits a committed source within 10 seconds. Failed attempts can change input
  mode but cannot establish inserted text. Switches follow observed input methods.
- work_ms sums gaps of at most 2 s between interactions across input methods,
  excluding idle gaps. It does not measure focus or total voice recording duration.
  model comes only from Build.MODEL. network_type is sampled asynchronously at
  eligible field entry with the shared wifi/cellular/other taxonomy or unknown.
  Never send carrier, IP, SSID, advertising ID, device name or device identifier.
- suggest_shown / suggest_missing count nonempty / empty eligible strip updates, including model refreshes.
  They measure offers, not unique words or verified visual impressions.
- auto_applied counts keyboard-originated commits that differ from the typed word. auto_reversed requires
  a checked engine revert of a correction in the same window and counts at most once per correction.
- swipe_ms / swipe_timed measures successful attempt-to-insertion elapsed time up to five seconds,
  including gesture time. swipe_retry and swipe_manual are five-second proxies after an unresolved
  attempt or a deleted swipe. voice_retry and voice_manual use a failed/cancelled turn or immediate
  delete after voice. The voice funnel also records failed. These proxies do not establish intent.
- delete_bursts counts runs reaching three deletes with gaps up to 650 ms. send_failures counts retryable
  batch failures and dropped counts capacity evictions since the previous typing report, in process.
  No recovery means no client-side delivery evidence.

From fullkeyboard run `./gradlew :mirza:compileDebugKotlin :dictation:testDebugUnitTest --tests '*Quality*' --tests '*KeyTrace*'`.
Set QUALITY_FIXTURE_DIR to an existing directory to export synthetic v3 batches from QualityIntelligenceTest.
Deploy the compatible receiver before any client rollout. Disable the build flag to stop and purge collection.

## Historical v1 and v2 contract

Status: in production from 1.2.5 (19 Dec 2026): counts and timings only, on by default for signed-in people, with an off switch in «حریم خصوصی». The detailed trace (key identity, typed phrases) stays off until its own consent.

## Gates (all must hold, checked before every count and before every send)
1. Build flag `BuildConfig.QUALITY_TELEMETRY` in each keyboard (default `false`; `-PqualityTelemetry=true` turns it on). It is passed to `QualityHub.install` in each keyboard app.
2. User consent, a separate pref `mirza_quality_stats` (default ON from 1.2.5, owner 19 Dec 2026, because the stats are counts and timings only and sign-in is required; own switch, own text, independent of the existing usage-reports switch; a stored «off» is kept). The detailed trace has its own pref and stays default off.
3. Field is not sensitive: password / number-password / web-password / visible-password, `IME_FLAG_NO_PERSONALIZED_LEARNING`, full-keyboard private mode, or field kind unknown. Existing helpers: `RecentDictations.isPrivateField`, `MirzaService.keepsNothing()`, `FieldContext.sensitive`.
   If the field turns sensitive mid-session the accumulator is discarded, not flushed.
4. Signed in (Bearer token). No new Android permission. iOS Full Access is not used (no iOS code in this repo).
Consent switched off, or the flag off => in-memory accumulator dropped, persisted queue deleted, sender stopped.

## Never in telemetry
(Exception, 14 Dec 2026, owner decision: the detailed trace `kind = keytrace` below carries key identity, touch offsets and the text of correction episodes, only after a separate box is ticked, default off. Everything else in this section holds for it too: no account id, device id, IP, host app, clipboard, ordered tap list, nor any text outside an episode.)

Raw text, hashes of words, audio, clipboard, key codes or swipe paths, host app name/package, user/account id, device id, IP. Only counters, durations, bucketed numbers, platform, app version, schema version, random dedupe id.

## Schema v1 (`schema = 1`), one JSON object per summary
Common: `schema:int`, `id:str` (random UUID, dedupe), `kind:"typing"|"voice"`, `platform:"android"`, `keyboard:"full"|"voice"`, `app_version:str`, `window_ms:int` (monotonic length of the summarised period).

### kind = "typing"  (one per input context: keyboard closed, field changed, 60 s idle)
All integers >= 0.
- `typed_chars`: grapheme clusters inserted by manual typing (`java.text.BreakIterator` character instance; Persian letters + ZWNJ and emoji ZWJ sequences count as one cluster each).
- `deleted_chars`: grapheme clusters removed by backspace / whole-word delete (count what the keyboard deletes: 1 per backspace press; whole-word delete counts the known word length of the word the keyboard tracks, else 1).
- `active_ms`: time spent actively typing: sum of gaps between consecutive manual key events where gap <= `PAUSE_MS` (2000). A gap > `PAUSE_MS` is a long pause: not added to `active_ms`, `long_pauses += 1`.
- `long_pauses`.
- `swipe_chars`, `paste_chars`, `voice_chars`: inserted clusters from swipe, paste, dictation; never mixed into `typed_chars`/`active_ms`.
- `rewrites`: "delete then retype in the same segment": a delete run (>=1 backspace) followed by manual typing within `REWRITE_MS` (3000) of the last delete, before any caret jump or long pause. A run counts once. Count-based only: never reads text around the cursor in a host app.
- `rewrites_same_word` and `rewrites_same_word_known`: exact "same word rewritten" is decided only when the field is a Mirza-controlled editor (the keyboard's own editor surfaces), in device memory, comparing the word before delete and after retype. In a host app both stay 0 and `rewrites_same_word_known = false`. Never present a guess as certain.
- Swipe (full keyboard only; the voice keyboard has no swipe: all 0, `swipe_supported:false`):
  `swipe_attempts` (a gesture that became a swipe: the finger left the first key; a tap is not counted), `swipe_inserted` (a word was written), `swipe_accepted` (inserted and kept: not corrected within the window and not deleted within the window), `swipe_corrected` (user picked another suggestion within `IMMEDIATE_FIX_MS`), `swipe_deleted` (first backspace within window removed the swiped word), `swipe_unknown` (outcome not observable: field changed / keyboard closed / window not elapsed at flush). Delete causes (added 19 Dec 2026, optional counts, written only when above zero; an older app leaves them out and the backend reads 0): `del_after_letter|space|swipe|suggest|voice|paste|other` count delete runs (not characters) by what the person did last, within 10 s and without a caret move in between (`other` when nothing counts, or the last insert was several characters at once); `quick_fixes` counts a letter, one backspace within 1.5 s, then a letter within 1.5 s (a slip of the finger, not a change of mind); `suggest_picked` counts words taken from the suggestion strip. Counts only: no letter, no word. A newer swipe inserted while an older one is still open settles the older one as `swipe_accepted` (it can no longer be corrected in its window), and the newer one stays open.
- Redo counts (added 27 Dec 2026, optional, written only when above zero): `redo_<origin>_<outcome>`. Origin is how the erased word got in: `swipe`, `auto` (auto-correction), `typed` (typed or picked). Outcome is what the next word at that place was: `same` (the word the keyboard had written), `own` (the person's typed word an auto-correction had replaced), `first` / `second` / `later` (place among the other words the strip offered), `affix` (the erased word longer or shorter), `none`. Counted once per erased word, only when the text before the cursor still ends with that word; never in private or sensitive fields. The words are compared on the phone and never leave it.
  Window constants (documented, unit-tested): `IMMEDIATE_FIX_MS = 5000` AND at most 3 key events after the insert (matches `MirzaTypingDaily` "3 keys"), whichever ends first.
  `swipe_accept_rate = swipe_accepted / (swipe_accepted + swipe_corrected + swipe_deleted)` is computed by the consumer, never sent. `swipe_coverage = (accepted+corrected+deleted) / swipe_inserted` is also computed by the consumer and shown with the rate.
- `speed_cpm` is computed by the consumer: `typed_chars / (active_ms/60000)` only when `active_ms >= 5000` and `typed_chars >= 10`.

### kind = "voice"  (one per dictation turn; `turn` = random id)
- `turn:str` random UUID per turn (used by the backend as the temporary anonymous id for the funnel; never reused, not stable).
- `stages: [str]` ordered, subset of: `start`, `result`, `edit_enter`, `back_to_typing`, `insert`, `insert_edited`, `cancel`, `end_unknown`.
  A stage is never repeated within a turn: the first occurrence is kept (a second edit round after back_to_typing adds nothing). Swipe: a newer swipe inside the window settles the older one as accepted (it can no longer be corrected).
  * `start`: mic started. `result`: final text received.
  * `edit_enter` / `back_to_typing`: only where Mirza has its own editing surface (full keyboard "AI edit"/review). Elsewhere never emitted.
  * `insert`: text inserted into the host field. In a host app it is "insert", never "send". `insert_edited` = inserted after an edit.
  * `cancel`: explicit user cancel only. A turn that ends with no insert and no explicit cancel (keyboard closed, field change, process end) is `end_unknown`, never `cancel`.
- `change_pct_bucket`: only when `insert_edited` in a Mirza editor: local edit distance between the dictated text and the inserted text, as a percent of dictated length, bucketed to `"0"`, `"1-10"`, `"11-30"`, `"31-60"`, `"61-100"`. Computed in device memory, text discarded. Absent otherwise.
- `result_ms`: ms between `start` and `result` (monotonic), optional.

Allowed top-level fields are exactly the ones above (plus `events` for `trace`). Anything else is rejected by the backend (HTTP 422) and the client unit test fails if the serialiser emits a key outside the allow-list.

### kind = "trace"  (added 13 Dec 2026, owner decision: behaviour timeline by key class and timing, no key identity)
Purpose: see what the person does around a dictation or a correction (delete after dictation, retype, pause), so the keyboard and its UX can be improved. Same gates as everything above (flag, separate consent switch, signed in, non-sensitive field). Test environment only.
- `events: [str]`, 1..200, in order. Each event is a class letter, a gap digit, and for sized classes a size digit.
  * Class letters: `L` one letter or other character typed (identity never sent), `S` space or line break typed, `B` one backspace, `C` caret moved by the person, `K` any other key (Enter, arrows). Sized classes (a size digit follows the gap digit): `T` several characters typed at once, `W` swipe word inserted, `X` paste, `V` dictation inserted, `D` delete of several characters at once (whole-word delete), `P` a word picked from the suggestion strip (size digit as for `W`; the word is never sent; added 19 Dec 2026).
  * Gap digit = time since the previous event: `0` under 150 ms, `1` under 400 ms, `2` under 1 s, `3` under 2 s, `4` under 5 s, `5` 5 s or more (the first event of a trace is `0`).
  * Size digit (grapheme clusters): `1` up to 3, `2` up to 10, `3` up to 40, `4` more.
  * Examples: `L0` , `V24` (dictation of over 40 characters, 1 s after the previous event), `B1`.
- A trace is closed with the same triggers as a typing summary (keyboard closed, field changed, 60 s idle) or when it reaches 200 events (a new trace starts). Fields: the common ones plus `kind:"trace"` and `events`. `window_ms` as for typing.
- What a trace still reveals (accepted by the owner, 13 Dec 2026): the length pattern of words (letters between spaces), the rhythm of typing at coarse gaps, and that a dictation was followed by deletes. It never carries which letter, any text, key codes, positions, or app names. Because order plus coarse timing can still be a personal pattern, the consent text must say it.
- Consumer-side metrics (backend, never sent by the device): after each `V` event the next event decides `voice_after = deleted` (next is `B` or `D` with gap digit <= 4), `continued` (any other event with gap digit <= 4) or `idle` (nothing within 5 s, or end of trace).
- Never: identity of a key, the order of letters, text, hashes of words, positions. A trace in a sensitive field is not recorded; if the field turns sensitive mid-trace it is discarded.

### kind = "keytrace"  (schema 2, 14 Dec 2026, opt-in, full keyboard only)
Full design, privacy rules, event names and how to read it: `docs/KEYBOARD_TRACE_V2_2026-12.md`. Gates: build flag, its own box `mirza_quality_detail` (default off, revocable), signed in (auth and rate limit only), a plain text field per `TraceFieldGate`, not private mode.
Fields: the common ones with `schema:2`, plus `anon` (random UUID, not an account or device id, replaced after 30 days, deleted when the box is unticked), `lang` (`fa|en|ar|other`), `field` (`text|message|web`), the counters `taps, backspaces, bs_bursts, bs_burst_max, missed_suspects, slow_keys, slow_max_ms, suggest_accepted, suggest_rejected, voice_inserts, episodes_total, episodes_dropped, extra_keys`, `keys` (at most 40: `k, n, dx, dy, edge, out, bs, miss, gap`) and `episodes` (at most 10: `w, f, del, cost, ov, ms, et, td`). Text only in `w` and `f`, scrubbed by `TraceScrubber` (digits become `#`; e-mail, link, phone, code-like words drop the text, `td:true`). An item over 8192 bytes is not sent.
Server: model `KeyTraceSummary` (`extra="forbid"`, re-checks the scrubbing), Rybbit events `kb_trace_summary`, `kb_key_stats`, `kb_correction`, `kb_problem_backspace_burst`, `kb_problem_missed_key`, `kb_problem_slow_key`, `anonymous_id` = `anon`.

## Device side
- `QualityClock` interface (`nowMs()` monotonic, `System.nanoTime()/1e6`); tests inject a fake.
- `QualityAccumulator`: pure Kotlin, no Android types, fed by Mirza's own operations (no global listener, no per-keystroke log: counters only; the swipe window keeps only the last insert's timestamp and key count).
- `QualityOutbox`: bounded (max 50 summaries, drop oldest), persisted in app-private storage, batch of up to 20 per POST `{"items":[...]}`, background thread, exponential backoff retry (30 s .. 1 h cap), never blocks the UI thread, never throws into the typing path; offline or failed send = keep in outbox. Dedupe `id` is stable across retries.
- Flush triggers: keyboard input view closed, input field changed, 60 s idle (typing), dictation turn ended.

## Backend (ai-toolkit, `apps/dictation`)
- `POST /api/ai/v1/dictation/quality`, auth required (USSO Bearer; 401 otherwise), body `{"items": [<=20 summaries]}`, pydantic models with `extra="forbid"` and range/enum validation. Body never logged, never in error reports (validation errors must not echo the input).
- User identity is used only for auth and rate limiting; never stored on, nor sent with, the telemetry.
- Dedupe by `id` (TTL cache >= 24 h).
- Config in settings: `RYBBIT_URL`, `RYBBIT_API_KEY` (server only), `RYBBIT_QUALITY_SITE_ID`, `QUALITY_TELEMETRY_ENABLED` (default false => endpoint answers 204 and drops).
- Rybbit forwarding with the official API (`POST {RYBBIT_URL}/api/track`, `Authorization: Bearer <key>`): `type="custom_event"`, `event_name` = `voice_<stage>` for voice stages, `typing_summary` for typing; `anonymous_id` = voice `turn` (typing: the summary `id`); fixed `hostname="keyboard.mirza"`, `pathname`, fixed `user_agent="mirza-keyboard"`; no `user_id`, no `ip_address`; `properties` JSON string with platform, app_version, keyboard, schema (+ numeric fields for typing, `change_pct_bucket`).
- Prometheus metrics (labels: `platform`, `app_version`, `keyboard`) for the numeric charts: typed_chars, active_ms, deleted_chars, swipe_* counters, voice stage counters, change bucket counter.
- Rybbit failure never fails the request after validation; use a bounded background task.

## Platform limits (to report)
Android only (no iOS code in the repo). Voice keyboard has no swipe and no own editor: its voice funnel is `start -> result -> insert|cancel|end_unknown`. Typing hooks in the voice keyboard cover only what it itself commits (space, emoji, text lists, delete). Host-app fields are never read.

### kind = "kb_diag"  (14 Dec 2026, owner order; cards 120 and 105: wrong-key typing, stuck popup, failed hide)
Not telemetry: an on-device ring of the last 2000 key events (`com.anysoftkeyboard.mirza.MirzaDiag`, app side `MirzaDiagLog`), sent only when the person taps «ارسال گزارش مشکل» (the «بیشتر» row of the keyboard, or Settings) and agrees to the consent text. Nothing is sent automatically and no counter is turned on.
- Recording gate: the existing «ثبت گزارش عیب‌یابی» switch (`AppLog.fileEnabled`, on in debug builds, off in a release until the person turns it on; the report screen offers to turn it on). Switch off: the ring and its file (`files/diag/keys.bin`) are deleted at the next write. Nothing is recorded while `keepsNothing()` (private mode, password, code, card, IBAN, phone, e-mail field).
- Never in it: typed text, which letter, digit or sign a key typed (character keys keep only their class), suggestions, swipe paths (a swipe adds no key event), the host app, account or device id. Function keys keep their code (space 32, enter 10, delete -5, shift -1, ...).
- Sending: no server endpoint takes it without the account (`/dictation/telemetry` logs the account id with the body; `/dictation/quality` refuses other kinds), so the report is written to `logs/mirza-keyboard-report.json` and shared with the person's chosen app through the existing `<app id>.logs` FileProvider (as «فرستادن فایل گزارش»), addressed to support@getmirza.ir. The person's address in that app comes with it; the consent text says so.
- Top level: `schema:1`, `kind:"kb_diag"`, `id` (random UUID per report), `app_version`, `android` (SDK int), `device` (maker and model), `recording`, `capacity`, `total` (events ever written, overwritten ones included), `layouts` (keyboard names; `lay` indexes it), `events`.
- Every event: `t` (ms before the report, <= 0; an earlier run's events are moved before this run), `e` (type). Per type:
  * `key`: `tc`/`ec` class of the touched / entered key (`letter|digit|sign|function|none`), `diff` (touched != entered), `pop` (a popup was open), `tk`/`ek` (code, function keys only), `dx`,`dy` (px of the down point from the touched key's centre; the entered key's when none was touched), `fx`,`fy` (the same as a fraction of the key's width / height), `p` pressure, `s` touch size, `hold` ms, `lay`.
  * `popup_open`/`popup_close`: `open` (popups counted open after it), `showing` (its window's state). `preview_show`/`preview_hide`: `shown`.
  * `back_on`/`back_off`: `which` (`close_callback|dismiss_animation`), `dialog`, `popup`. `hide`: `src` (`key|gesture`), `result` (`not_shown|closed_other|hide_requested`), `popups`. `window`: `shown`, `popups`, `previews`.
  * `layer`: `layer` (`letters|symbols|shift_on|shift_off|shift_lock`), `lay`. `lang`: `lay`. `voice`, `power`: `on`.
- Reading it: `fullkeyboard/scripts/kb_diag_summary.py REPORT.json [--json]` prints the off-centre share, touched != entered pairs, and the events before each stuck popup or failed hide.
