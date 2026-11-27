# Mirza full keyboard 1.0 — implementation plan (24 Nov 2026)

Spec: `keyboard/FULL_KEYBOARD_SPEC.md` (draft 0.9). Every work package (WP) names the spec IDs it delivers.
Reader: an implementing agent (Opus). One agent session does one WP. Write in the order given by "Depends on".
Board: https://trello.com/b/mYHYO0Pg — one card per WP; comments start with «پاسخ Claude:».

## 0. Status (26 Nov 2026)

Merged into `feature/full-keyboard` (test build 1.0.18-alpha19, owner's phone test pending):
- Wave 1: F1, F3, C1, V1, V3. Wave 2a: A1+A2, B3, D1. G1. Wave 2b: A3, B1+B2, U1.

Owner feedback of 26 Nov (spec section «ن», ن۱–ن۹, card https://trello.com/c/ypyUe7aK) is owned by the thread «کیبرد ۲»:
- K (`feature/full-keyboard-k`, PR #75): ن۱–ن۴, ن۷ (keys, icons, layouts, hold space for language).
- T (`feature/full-keyboard-t`, PR #74): ن۵, ن۶, ن۹ (clipboard cards, back key, top-bar toggle).
- Q (`feature/full-keyboard-q`): ن۸ (suggestion and swipe quality, measured with monkeytype word lists).
- Until K, T and Q merge, no other WP changes their hot files: layouts XML, `Keyboard.java`, `KeyboardSwitcher.java`, `AnyKeyboardViewBase.java`, `MirzaTopBar.kt`, `MirzaClipboardPanel.kt`, `MirzaClipHistory.kt`, the suggestion and swipe engine. WPs that need them (A5, A6, A7, B4, C3, I2) wait.

Wave 3 (started 26 Nov, independent of K, T, Q): C2+C2b, U2+U3, A4 (rules only; the key design waits for the owner's A/B decision), V2, V5, and the second review of D1.
Then: A5, A6, A7, B4, B5, C3 after K, T, Q merge; F2 on the owner's phone numbers; V4 and V6 with their server endpoints and owner decisions; I1–I4 after the designer decision; M2, M3 after the benchmark gate.
D1b (branch `feature/full-keyboard-d1b`, in review): D1-R2 (verified-word source so Space never changes a real word that is missing from the lexicon, e.g. «مسته», «رافق»; ambiguous half-space forms like «میدانی» stay in the bar) and the rest of D1-R3 (per-word delete in the native next-word store). D1-R5 still needs a low-end phone timing.
Follow-ups recorded 26 Nov: V2 diff gives up at 500 edits (about 250 replaced words), so a 250–500 word text with more than half its words rewritten keeps no word records (fall back to the old table when n*m is small); D1b: about 5,000 kept real-word table entries are not hand-reviewed and the two review lists need a person's spot-check; digit conversion has no Chrome fallback and reports "written" when nothing changed; long-press characters are not exposed to the screen reader (ا۵ partly); voice «بفرست» / «پاک کن» deferred (VOICE_COMMANDS.md §4, owner decision).
Open before any release: the review of D1b; the 97 broken engine tests (card https://trello.com/c/Lb7axHO1).

## 1. Rules for every WP

Owner, 25 Nov: "write a test first for everything, so that later tasks do not break earlier features." Rules 4, 4a and 4b are the answer and are not optional.

1. Read `AGENTS.md`, `docs/working-agreement.md`, the spec rows named in the WP, and section 3 of this file.
2. Work on `uln` only. Never build or test on the workstation.
3. Work in your own git worktree on a branch `feature/full-keyboard-<wp>` cut from `feature/full-keyboard`. Merge back with a reviewed pull request. Never commit on `feature/native-sign-in`.
4. Write the failing test first, see it fail, then write the smallest change that makes it pass. Every owner-flagged issue keeps a regression test in `MirzaFullKeyboardRegressionTest.kt` or a new test file next to it.
4a. Feature guard. `keyboard/SPEC_TESTS.md` maps every spec row to the tests that prove it. Before you write code for a spec row, add its acceptance tests and its line in that file. A test must drive the real behaviour (the real service with key presses on a fake field, the real view laid out, the real store on disk) and must not mirror the implementation. A WP is not done while a row it delivers has no test in that file.
4b. Never weaken, skip or delete an existing test to make a change pass. If an old test is wrong because the owner changed a decision, change it in its own commit and name the decision (date and words) in the commit message. Before you start and before you finish, run the whole suite (`:mirza:testDebugUnitTest`, `:ime:remote`, `:ime:fileprovider`, root `:dictation` and `:keyboard`); every test that passed before must pass after.
5. Keep changes inside the files the WP names. If you must touch another WP's hot file (section 4), say so in the card first.
6. Prefer Mirza code in `fullkeyboard/mirza/` over edits inside AnySoftKeyboard (`fullkeyboard/ime/`). When an engine edit is needed, add a small static hook (pattern: `sMirzaSuggestionRewriter`) and keep the logic in `mirza/`.
7. Put pure logic in plain Kotlin classes with no Android imports, so JVM unit tests cover it.
8. Nothing on the touch path may do disk, network or dictionary work. Run `fullkeyboard/scripts/speed_check.sh` before you finish; a worse result fails the WP.
9. Use the emulator only through `qalam-emu`: run `qalam-emu status` first, use at most 60 minutes, stop it when done.
10. Bump `versionCode` and `versionName` in `fullkeyboard/mirza/build.gradle` and add a `keyboard/CHANGELOG.md` line.
11. Never publish, deploy or send a build to users. Only the owner's «منتشر کن» / «مستقر کن» allows that.
12. Never log, store or send the user's text, except through the one channel defined in spec ا۶ (WP C2b) with its exclusions. Usage events carry counts and timings only.
13. Benchmarks (Gboard, Samsung, SwiftKey) are for behaviour only: no code, icons or designs.
14. Finish with a report: what changed, test names and results, emulator evidence (screenshot or log line), what is not verified, what needs the owner's phone.

Commands (from `fullkeyboard/`):
- Unit tests and debug build: `./gradlew :mirza:testDebugUnitTest :mirza:assembleDebug` → `mirza/build/outputs/apk/debug/mirza-debug.apk`
- Release build: `./gradlew :mirza:assembleRelease`
- Speed guard: `scripts/speed_check.sh` (emulator running, Mirza keys open)

## 2. Code map

`ASK` = `fullkeyboard/ime/app/src/main/java/com/anysoftkeyboard/`, `MZ` = `fullkeyboard/mirza/src/main/java/app/getmirza/keyboard/full/`, `DQ` = `dictation/src/main/java/app/getmirza/qalam/`.

| Area | Where |
|---|---|
| Backspace | `ASK/AnySoftKeyboard.java` `handleDeleteLastCharacter`, `handleBackWord`; gesture flag `mJustPerformedGesture` in `ASK/ime/AnySoftKeyboardWithGestureTyping.java` |
| Auto-correct, revert | `ASK/ime/AnySoftKeyboardSuggestions.java` `handleSeparator`, `revertLastWord`, `pickSuggestionManually` |
| Suggestions, c‍ursor on a word | same file: `performUpdateSuggestions`, `onUpdateSelection`, `performRestartWordSuggestion`, `canRestartWordSuggestion`; trim to 3 in `MZ/MirzaFullKeyboardConfig.kt` |
| Touch to key | `ASK/keyboards/views/ProximityKeyDetector.java` `getKeyIndexAndNearbyCodes` |
| Swipe typing | `ASK/gesturetyping/GestureTypingDetector.java` `getCandidates` |
| Dictionary data | `fullkeyboard/addons/languages/persian/pack/dictionary/` (`PersianPrebuild.xml`, `tools/halfspace.py`, `tools/nextwords.py`); assets `fullkeyboard/mirza/src/main/assets/persian_*.tsv`; `MZ/MirzaNextWords.kt`, `MZ/MirzaHalfSpace.kt` |
| Field type → keyboard | `AnySoftKeyboardSuggestions.java` (input type switch), `ASK/keyboards/KeyboardSwitcher.java` `setKeyboardMode`; number row in `persian_qwerty.xml` |
| Clipboard | `ASK/ime/AnySoftKeyboardClipboard.java`, `ASK/devicespecific/ClipboardV11.java` (memory only, 16 items) |
| Image insert | `ASK/ime/AnySoftKeyboardMediaInsertion.java`, modules `ime/remote`, `ime/fileprovider` |
| Top bar | `MZ/MirzaTopBar.kt`, `MZ/MirzaFullKeyboardConfig.kt` (`DEFAULT_ACTIONS`: emoji, clipboard, AI, more, mic) |
| Voice panel, server | `MZ/KeyboardModeController.kt`, `MZ/MirzaFullKeyboardService.kt`, `DQ/FlowKeyboardService.kt` (`VoicePanel`), `DQ/MirzaApi.kt` (`cleanup`), `DQ/Auth.kt` |
| Speed meter | `ASK/mirza/MirzaSpeed.java`, event `keyboard_speed` in `MZ/MirzaFullKeyboardApp.kt` |
| App update | Full keyboard (U1): `MZ/MirzaUpdatePolicy.kt`, `MZ/MirzaUpdates.kt`, `MZ/MirzaUpdateBar.kt`, `MZ/MirzaUpdateActivity.kt`, `keyboard/UPDATES.md`; voice keyboard and Qalam: `DQ/AppUpdater.kt`, `UpdateCheck.kt`, `UpdateDownloads.kt`, `AppIdentity.kt` |
| Emoji panel | `MZ/MirzaEmojiPanel.kt` |
| Settings | `MZ/MirzaKeysSettings.kt`, `MZ/MirzaUserWordsActivity.kt` |
| Usage events | `DQ/Monitoring.kt`, `DQ/AppStart.kt` `initUsageEvents` |

## 3. Known traps (found by code reading on 24 Nov; verify before relying on them)

- Fixed in F1: the FileProvider authority clash (media under the app id, logs under `MirzaLogsFileProvider` `.logs`), and the engine's image picker crash on Android 14+ (`RemoteInsertionImpl` now names the app's package).
- No Mirza button sends the engine's image key (`KeyCodes.IMAGE_MEDIA_POPUP`): it lived in the engine's quick-text frame, which Mirza's emoji page replaced. The path works (F1 emulator test with a temporary button), but people cannot reach it yet.
- `MirzaFullKeyboardService.hideAskStripActions` hides every engine strip action, including the clipboard hint.
- Fixed in F1: `MIRZA_FORK.md` build command; the engine's `VERSION_NAME`/`VERSION_CODE` now come from `mirza/build.gradle`.
- Fixed in A1/A2: a picked suggestion sets `mWordRevertLength = 0`, so the engine cannot undo it; Mirza's service now deletes a picked or swiped word as a whole on the first backspace (`MZ/MirzaLastWord.kt`).
- The numeric and phone keyboards are Latin-only.
- Usage events have no user-facing off switch.
- Fixed in U1: `startMirzaKeyboard` takes the update address (the full keyboard passes its own), and the full keyboard's settings use its own check (`KeyboardUpdates.manualCheck`), never the voice keyboard's `AppUpdater`.

## 4. Lanes and hot files

Lanes run in parallel. Inside a lane, WPs run in order because they edit the same files.

| Lane | Hot files | WPs |
|---|---|---|
| G — guard | tests, `keyboard/SPEC_TESTS.md` | G1 |
| F — foundation | build files, manifest | F1, F2, F3 |
| A — typing core | `AnySoftKeyboardSuggestions.java`, `AnySoftKeyboard.java`, `ProximityKeyDetector.java` | A1 → A7 |
| B — fields, digits, clipboard | `KeyboardSwitcher.java`, clipboard classes, `MirzaTopBar.kt` | B1 → B5 |
| C — look and trust | layouts, themes, settings | C1 → C3 |
| U — updates | `DQ/App*`, `DQ/Update*`, new pack loader | U1 → U3 |
| V — voice and server | `MirzaFullKeyboardService.kt` (AI row), `DQ/MirzaApi.kt`, server repo | V1 → V6 |
| I — Iranian flavour | `MirzaEmojiPanel.kt`, themes | I1 → I4 |
| M — on-device model | new native module | M1 → M3 |

`MirzaTopBar.kt` and `MirzaFullKeyboardService.kt` are shared by B, V and I: each WP adds its own small class and one registration line there.

## 5. Work packages

Format: **Goal** (spec IDs) · **Do** · **Test** (must fail first) · **Done when** · **Size** (agent sessions).

### Lane G — guard

**G1. Feature guard (owner, 25 Nov).** Depends on: nothing. Tests and documents only.
- Do: (1) Write `keyboard/SPEC_TESTS.md`: one line per spec row (پ, ع, ک, س, ص, ب, ظ, ر, ه, ا, م) with its status (built / partly / not built) and the exact test names that guard it today. (2) For every row that is built or partly built and has no real-behaviour test, add one (the owner's fixed requirements in `FULL_KEYBOARD_1.0.md` first: Samsung-like Persian layout, 3 suggestions, 5 top-bar buttons, last mode remembered, voice panel, half-space, no Arabic «ي ك», symbols pages, emoji page, AI row, settings). (3) Add `fullkeyboard/scripts/spec_tests_check.sh`: fails when a test named in `SPEC_TESTS.md` does not exist or a built row has no test; run it in the CI job. (4) Add a short user-journey test that types a sentence, swipes a word, corrects, restores, pastes from the clipboard and switches to voice and back on one service instance, to catch features that break each other.
- Done when: the check script passes in CI; every built row has at least one test; the suite is green.
- Size: 2.

### Lane F — foundation (first)

**F1. Repair the base.** Depends on: nothing.
- Goal: remove the traps that block later WPs.
- Do: (1) Fix the FileProvider authority so `LocalProxy` and the logs provider both work. (2) Make engine classes read the real app version. (3) Correct the build command in `MIRZA_FORK.md`. (4) Write `keyboard/EMULATOR_TESTING.md`: how to install, select the keyboard, open a field, type, swipe and read `MirzaSpeed` on `qalam-emu`.
- Test: a Robolectric test resolves a `LocalProxy` URI under the app's authority.
- Done when: an image from the engine's media key reaches a test app that accepts images on the emulator.
- Size: 1.

**F2. Speed to budget (س۱–س۸, پ۱۱).** Depends on: F1.
- Goal: meet the speed budget on a real mid-range phone and on the owner's phone.
- Do: (1) Take a system trace of 200 taps on a release build; list the top costs between touch and drawn letter. (2) Move every heavy step off the touch path (dictionary lookup, learning, usage reporting, settings reads, voice-panel setup). (3) Warm layouts and dictionaries before the first touch; build the voice panel lazily. (4) Add a baseline profile and full code shrinking. (5) Only if a measured bottleneck remains in word lookup, swipe decoding or touch weighting: move that part to native code. (6) Add `open` and `switch` to `speed_check.sh` and the baseline.
- Test: `speed_check.sh` with the new rows; a unit test that the suggestion job never runs on the main thread.
- Done when: `keyboard_speed` events from the owner's phone show key reaction p50 < 30 ms and p95 < 50 ms, letter written p50 < 50 ms, suggestions < 100 ms, open < 300 ms, switch < 150 ms; and no dropped letter in a 10-taps-per-second emulator run.
- Human gate: the side-by-side check against Samsung and Gboard (س۷) needs the owner's phone.
- Size: 2–3. Rewriting the key view (spec method step 6) is not in this WP; propose it with numbers if the budget is still missed.

**F3. Typing-quality bench (پ۵, پ۶, base for ب۳ and پ۴ج).** Depends on: nothing.
- Goal: one repeatable number for suggestion and swipe quality.
- Do: (1) Build a fixed Persian test set (conversational and formal sentences from a public corpus, not user data), kept out of the dictionary's source. (2) Write a JVM harness that replays each sentence through the real suggestion code and reports "correct word in top 3" and "keystrokes saved". (3) Write a swipe replay harness: synthetic paths with jitter over the real key layout → `GestureTypingDetector`, word accuracy. (4) Record the baseline in `keyboard/TYPING_BENCH.md`.
- Done when: two runs give the same numbers; baseline committed.
- Size: 1–2.

### Lane A — typing core

**A1. Reversible auto-correct (پ۴).** Depends on: F3.
- Do: (1) One backspace right after an auto-correction restores the typed word (exists as `revertLastWord`; add tests). (2) Make a picked suggestion revertible too. (3) Keep a small on-device list of words the user restored twice; never auto-correct them again.
- Test: type «سلم» + space → corrected; backspace → «سلم»; repeat → third time no correction. Latin and Arabic cases.
- Size: 1.

**A2. Whole-word backspace (پ۴ب).** Depends on: A1.
- Do: track how the last word was written (letters / swipe / picked suggestion / voice). After swipe or pick, the first backspace deletes the whole word and its automatic space; later backspaces delete letters. A word typed letter by letter deletes letter by letter.
- Test: each of the four origins; c‍ursor moved in between cancels the whole-word delete.
- Size: 1.

**A3. My own word on the c‍ursor (پ۴الف).** Depends on: A1.
- Do: keep, per text field and in memory only, the last N pairs (typed word → written word). When suggestions restart on a word that has a pair, put the typed word among the 3 suggestions. Picking it restores it and adds it to the personal dictionary. Clear the pairs when the field closes; keep nothing in password fields or private mode.
- Test: c‍ursor placed on a corrected word shows the original; pick restores only that word.
- Size: 1.

**A4. Half-space completion and offline rules (پ۳, ب۲).** Depends on: F3.
- Do: (1) Complete half-space words before the word ends («کتابه…» → «کتاب‌ها»): fix the lookup that breaks on a mid-word half-space. (2) Port the Persian-writing skill's deterministic rules (`~/.claude/skills/persian-writing/`) to one Kotlin class `PersianTidy` with the skill's eval cases as tests. (3) Apply `PersianTidy` to offline voice text.
- Test: the skill's eval set; no correct word changed (zero regressions on the bench set).
- Size: 2.

**A5. Persian and English mixed (پ۷).** Depends on: A1.
- Do: detect the script of the word being typed; never "correct" a Latin word inside Persian text; show suggestions from both languages without a language switch.
- Size: 1.

**A6. Probability-sized touch areas (پ۴ج).** Depends on: F2, F3.
- Do: (1) Build a next-letter probability table per language from the dictionary at build time (asset, small). (2) In `ProximityKeyDetector`, scale each key's distance by the probability of that letter after the typed prefix. (3) Guards: a touch near a key's centre always selects that key; a maximum shrink per key; off in password, URL and email fields; visible key shapes never change. (4) Add a touch-replay test: recorded or synthetic noisy taps for sentences, error rate with and without the feature.
- Done when: letter error rate on the replay set is lower than with the feature off, and `speed_check.sh` is not worse.
- Size: 2.

**A7. Swipe and edit gestures verified (پ۶, پ۸, PERSIAN_WEAKNESSES ۴, ۷, ۹).** Depends on: F3.
- Do: improve swipe ranking until the bench reaches 9 of 10 common words; verify c‍ursor movement by sliding on space in Persian, English and mixed text; fix the stray «ۀ» suggestion.
- Human gate: real-finger swipe on the owner's phone.
- Size: 1–2.

### Lane B — fields, digits, clipboard

**B1. Know the field; digits while typing (پ۹, ع۱, ع۲).** Depends on: F1.
- Do: (1) Pure class `FieldContext` from `EditorInfo` (password, phone, one-time code, card number, amount, URL, email, plain text) plus the script around the c‍ursor. (2) Number row and numeric keyboards give Latin digits in Latin fields and Persian digits in Persian text; long-press gives the other shape. (3) Remember the user's last choice per app (on device). (4) Password field: opens with keys, learns nothing, microphone only on request.
- Test: table of input types → expected digit shape; per-app memory.
- Size: 2.

**B2. Digit conversion on paste and on selection (ع۳–ع۵).** Depends on: B1, B3.
- Do: pure `Digits` converter (Persian, Arabic-Indic, Latin; decimal and thousands marks). On paste, the top bar offers both shapes, the field's shape first. One action converts the digits of selected text. No conversion in password fields; never silent.
- Size: 1.

**B3. Clipboard store and panel (ک۱–ک۴, ک۸, پ۱۰, م۵).** Depends on: F1.
- Do: (1) Persistent on-device store: newest first, no duplicates, pin, delete one, delete all, automatic expiry of unpinned items, search. (2) Pure classifier: one-time code, phone, card, IBAN, URL, email, address, image. (3) A panel inside the keyboard frame (not a dialog). (4) A "ready" chip in the top bar for the newest copied item. (5) Smart paste variants: card with/without spaces, phone with/without +98, plain text. (6) Nothing leaves the device; nothing saved from password fields or in private mode.
- Test: store and classifier unit tests; emulator: copy in one app, chip appears, one tap pastes.
- Size: 3.

**B4. Screenshots, image send, crop (ک۵–ک۷).** Depends on: B3, F1.
- Do: (1) Ask for image access at first use, with a clear explanation; without it the rest of the clipboard works. (2) Show the newest screenshot in the clipboard and as a chip. (3) Send by image commit where the app accepts it; otherwise open the share sheet. (4) Simple crop before sending. (5) Test matrix on Telegram, WhatsApp, Bale, Eitaa and a browser; record the result per app in `keyboard/IMAGE_SEND_MATRIX.md`.
- Human gate: the messenger matrix on a real phone.
- Size: 3. Drawing and blurring are a later WP.

**B5. Symbols and saved texts (م۱, م۲, م۴, پ۱۲, پ۱۳).** Depends on: B1.
- Do: most-used symbols in the top bar while the symbols page is open; second-letter hints on keys; saved texts (address, IBAN) and «امروز» → Jalali date; low priority: "wrong language" suggestion.
- Size: 2.

### Lane C — look and trust

**C1. Look audit (ظ۱–ظ۱۲).** Depends on: nothing.
- Do: check every ظ row on the emulator with screenshots next to the voice keyboard's current panel; fix what fails; add a regression test per row. For ظ۸ (half-space key) prepare two designs as screenshots for the owner.
- Size: 1–2.

**C2. Trust (ا۱–ا۳, ب۷).** Depends on: nothing.
- Do: private mode that stops learning, clipboard saving and server calls; a short "what goes where" page; a user switch for usage reporting; a clear "on device" / "with server" mark.
- Size: 1–2.

**C3. Accessibility and size (ا۵, م۸).** Depends on: C1.
- Do: screen-reader names for every key and button; keyboard height, key font size and high-contrast options; contrast tests.
- Size: 1.

**C2b. Words for analysis and evaluation (ا۶).** Depends on: C2, B1 (`FieldContext`), and owner decision 14 (closed 24 Nov: correction events only — typed word, keyboard suggestion, user choice — never full text; only after «موافقم» on first run).
- Do: (1) One class `WordReporter` is the only code that may send words. (2) It refuses password, one-time-code, card and IBAN fields, private mode and clipboard content; these exclusions are unit-tested. (3) First-run disclosure screen and a settings switch; "delete my data" request. (4) Batched background upload, off the touch path; drop when offline beyond a small cap. (5) Server side: separate store without name or phone, retention limit, access log. (6) Privacy policy text in plain Persian for the owner's review.
- Test: every excluded field type sends nothing; switch off sends nothing; upload never blocks typing.
- Human gate: the owner approves the policy text and the disclosure screen before any build that sends words reaches a user.
- Size: 2 app + server work.

### Lane U — updates

**U1. App updates from inside the app (ر۳–ر۷).** Depends on: F1.
- Do: (1) Give the full keyboard its own update addresses and switch `IN_APP_UPDATE` on for direct installs. (2) Download in the background, verify size and SHA-256, resume partial downloads. (3) Install without a prompt where Android allows it (Android 12+, `UPDATE_PACKAGES_WITHOUT_USER_ACTION`, session flagged "user action not required"); fall back to the one-tap prompt. (4) Install only when the keyboard is not showing. (5) Forced update only for security or server incompatibility; typing never locks. (6) Usage events for found, downloaded, installed, failed. (7) Top bar (ر۷): when a newer version exists, show an «به‌روزرسانی» chip in the top bar while the user is not typing; one tap installs (store builds: open the store page); after a silent install show «میرزا به‌روز شد» once with a "what is new" link; the user can dismiss it until the next version.
- Test: `UpdateCheck` tests for the new app id; emulator: version N updates itself to N+1 from a test address.
- Not verified: silent install on Samsung and Xiaomi phones and with Play Protect.
- Size: 2.

**U2. Content packs (ر۱).** Depends on: U1.
- Do: (1) Pack format: one signed manifest with name, version, size, SHA-256, minimum app version. (2) Packs: dictionaries, half-space table, next-word table, letter-probability table, emoji and sticker data, themes, voice-command list. (3) Loader: download on Wi-Fi in the background, verify, switch atomically at the next keyboard open, keep the previous pack, roll back if the keyboard fails to start with the new one. (4) The app always ships a built-in copy. (5) Server side is a static file tree; publishing it needs «مستقر کن».
- Test: corrupt pack → rejected; crash marker → rollback; older app → pack skipped.
- Size: 3.

**U3. Remote settings and store builds (ر۲, ر۴).** Depends on: U2.
- Do: feature switches and tuning numbers from the server with a last-good cache; `bazaar` and `myket` flavours that point to the store page instead of self-install.
- Size: 1–2.

### Lane V — voice and server (needs sign-in; coordinate server changes with the server's owning session)

**V1. Measure today's cleanup (ص۳).** Depends on: nothing. Build 30+ sample pairs from synthetic and volunteer speech; run the current cleanup; a human judge marks "same person, same tone". Human gate: the judge (open decision). Size: 1.

**V2. Word-level restore of cleaned text (ص۴, principle 3).** Depends on: A3. Diff raw and cleaned text by word; each changed word is restorable alone; one button restores all. Size: 1–2.

**V3. Server states (ب۶).** Depends on: nothing. Signed out → a clear «ورود» button; offline → «این کار اینترنت می‌خواهد»; bounded timeout; the user's text is never lost. Size: 1.

**V4. Mirza panel: tone, English, bullets (ص۵, ص۶, م۶, م۱۰).** Depends on: V3 and server endpoints. The new text appears next to the original and the user chooses. Works on typed text too. Size: 2 app + server work.

**V5. Voice commands and shared vocabulary (ص۷, ص۸).** Depends on: V3. A small fixed command list matched on device first; target under 1 false trigger in 100 sentences. Words the user typed are sent as hints to speech recognition. Size: 2.

**V6. Tone learner (ص۹).** Built as K3 (27 Nov, owner: off by default): `MZ/MirzaTone.kt`, `MirzaToneStore.kt`, `MirzaTonePage.kt`; contract in `keyboard/VOICE_PANEL.md` ("Tone profile"); notes in `keyboard/progress/K3.md`.

### Lane I — Iranian flavour (needs the designer decision)

**I1. Stickers (ه۱).** Depends on: B4. A sticker tab in the emoji panel; send as image; per-messenger matrix. Size: 2.
**I2. Themes (ه۲).** Light and dark Iranian themes that pass the contrast tests. Size: 1.
**I3. Occasions, verses, ready phrases (ه۳, ه۵).** Depends on: U2 (delivered as a pack). Size: 1.
**I4. Calligraphy image (ه۴) and Persian spell-check underline (م۷), "my stats" (م۹).** Size: 2. Check the Nastaliq font's licence first.

### Lane M — on-device next-word model (research; owned by the benchmark thread until its gate passes)

**M1. Train and measure (ب۳).** In the benchmark thread: a 30–40 MB Persian model that beats the F3 baseline on keystrokes saved.
**M2. Integrate (ب۳, ب۴).** Depends on: M1, F2, U2. Native runtime, under 20 ms per key, shipped as a content pack; re-rank suggestions and swipe candidates.
**M3. Finglish (ب۵).** Depends on: M2 or a small separate table.

## 6. Order

1. Wave 1 (parallel): F1, F3, C1, V1, V3.
2. Wave 2: F2; A1 → A2 → A3; B1; B3; U1; C2.
3. Wave 3: A4, A5, A6, A7; B2, B4, B5; U2, U3; V2, V4, V5; C3.
4. Wave 4: I1–I4; V6; M2, M3 when M1 passes.

After each wave: one test build for the owner with a short Persian test guide, and a review of the wave's diff by an independent reviewer before the merge.

## 7. What only the owner can do

- Phone tests after each wave: speed next to Samsung and Gboard, real-finger swipe, the messenger image matrix, silent update.
- Decisions listed in spec section 8 (pricing, tone learner default, designer, human judge, main distribution path).
- «مستقر کن» for the pack server and new server endpoints; «منتشر کن» for any release.
