# نقشهٔ آزمون‌های مشخصات کیبرد کامل (نگهبان ویژگی‌ها)

این فایل برای هر بند مشخصات کیبرد کامل (`FULL_KEYBOARD_SPEC.md`) می‌گوید امروز در کد ساخته شده یا نه و کدام آزمون خودکار از آن نگهبانی می‌کند. هر کار تازه پیش از نوشتن کد، آزمون و خط خودش را این‌جا اضافه می‌کند و آزمون‌های این‌جا نباید بشکنند؛ اسکریپت `fullkeyboard/scripts/spec_tests_check.sh` در هر درخواست ادغام این فایل را می‌سنجد.

Plan rules 4a and 4b. Status is from reading the code on 25 Nov 2026 (work package G1), not from the spec's own column:
`built` = the row's acceptance criterion holds in the code; `partly` = part of it is built (the note says what is missing);
`not built` = nothing of it yet (the note names the work package). Every `built` or `partly` row names at least one test as
`` `Class.method` ``. Tests that drive the real behaviour (the real service on a fake field, a real view laid out, a real
store on disk) are listed first. Keep the four columns and one row per spec id: the check script reads them.

| ID | Status | Tests | Note |
|---|---|---|---|
| پ۱ | built | `MirzaFeatureGuardTest.the persian keys the keyboard shows are samsung's rows, long-press letters and number row`<br>`MirzaFeatureGuardTest.no persian key, long press or shift types arabic yeh or kaf`<br>`MirzaFeatureGuardTest.the language key brings english, then arabic named in arabic, then persian again`<br>`MirzaFullKeyboardRegressionTest.persian layout matches samsung 10-key specification and covers all 32 persian letters`<br>`MirzaFullKeyboardRegressionTest.persian layout never types arabic yeh or kaf` | FULL_KEYBOARD_1.0.md: Samsung-like rows; English, Arabic |
| پ۲ | built | `MirzaFeatureGuardTest.the strip shows exactly three suggestions, the mic stays, and an empty field shows the buttons again`<br>`MirzaFeatureGuardTest.the top bar shows five buttons and «بیشتر» holds the rest, the microphone always in its corner`<br>`MirzaFullKeyboardRegressionTest.suggestions strip is strictly capped at 3 items`<br>`MirzaFullKeyboardRegressionTest.default top toolbar has strictly 5 buttons with mic pinned` | «میرزا» took settings' place; settings in «بیشتر» (spec decision 11) |
| پ۳ | partly | `MirzaFeatureGuardTest.the shipped half-space table writes the half-space on space`<br>`MirzaFeatureGuardTest.unfinished letters bring the half-space word into the strip and a pick writes it`<br>`MirzaTypoFixTest.unfinishedLettersOfferTheHalfSpaceWordAndSpaceKeepsThem`<br>`MirzaBackspaceTest.X2 the real typo fixer undoes on backspace and stops after two restores`<br>`MirzaUserJourneyTest.one session types, swipes, corrects, restores, picks, pastes, switches mode, language and symbols`<br>`MirzaFullKeyboardRegressionTest.persian word list and half-space pairs are clean` | 1748 forms in the table, written on space; completion before the word ends works when the letters are not a word themselves («میخو» → «می‌خوام»); the spec's example «کتابه» is itself a listed word and is not completed (A4) |
| پ۴ | built | `MirzaBackspaceTest.backspace after an auto-correction restores the typed word`<br>`MirzaBackspaceTest.a word restored twice is not auto-corrected again`<br>`MirzaBackspaceTest.the restored-twice list is kept on the phone and read when the keyboard starts again`<br>`MirzaBackspaceTest.X2 the real typo fixer undoes on backspace and stops after two restores`<br>`MirzaUserJourneyTest.one session types, swipes, corrects, restores, picks, pastes, switches mode, language and symbols` | A1 |
| پ۴الف | not built |  | A3: the typed word among the 3 suggestions when the cursor is on a changed word |
| پ۴ب | built | `MirzaBackspaceTest.a swiped word goes with one backspace`<br>`MirzaBackspaceTest.a picked suggestion goes with its automatic space in one backspace`<br>`MirzaBackspaceTest.a typed word deletes letter by letter`<br>`MirzaUserJourneyTest.one session types, swipes, corrects, restores, picks, pastes, switches mode, language and symbols` | A2 |
| پ۴ج | not built |  | A6: probability-sized touch areas |
| پ۵ | partly | `MirzaFeatureGuardTest.after a word and space the strip offers the shipped next words`<br>`MirzaFullKeyboardRegressionTest.persian next-word table is clean`<br>`PersianDictionaryRegressionTest.everydayWordsAndTyposAndCorrectWords`<br>`TypingQualityBenchTest.persianTypingQuality` | dictionary and next-word table built; target not set (F3 bench is the baseline); the bench tests skip without g++ |
| پ۶ | partly | `MirzaBackspaceTest.a swiped word goes with one backspace`<br>`MirzaBackspaceTest.picking another swipe candidate deletes it with the swipe's space`<br>`MirzaUserJourneyTest.one session types, swipes, corrects, restores, picks, pastes, switches mode, language and symbols`<br>`TypingQualityBenchTest.persianTypingQuality` | swipe works; 9 of 10 on a real phone not measured (A7) |
| پ۷ | not built |  | A5 |
| پ۸ | partly | `MirzaFeatureGuardTest.a slide on backspace deletes the last word` | a slide on backspace deletes a word; the slide on space is broken (see «Broken today»); cursor direction in Persian and mixed text: owner's phone (A7) |
| پ۹ | partly | `MirzaBackspaceTest.X3 a password field stays private when the switch is turned off`<br>`MirzaBackspaceTest.X3 a no-learning field stays private when the switch is turned off` | only: a password or no-learning field learns nothing. Latin keys for email/URL and the number pad for phone/code: B1 |
| پ۱۰ | partly | `MirzaClipboardPageTest.items survive closing the keyboard, newest first, and a tap pastes`<br>`MirzaClipboardPageTest.the chip shows in the top bar, one tap pastes, typing hides it`<br>`MirzaBackspaceTest.C5 the real clipboard button in the top bar opens the page with what was copied` | see ک |
| پ۱۱ | not built |  | speed budget not met (LOOK_AUDIT.md: key reaction p50 196 ms on the emulator); F2 |
| پ۱۲ | not built |  | B5 |
| پ۱۳ | not built |  | low priority (owner) |
| ظ۱ | partly | `MirzaLookAuditTest.only the microphone is coloured`<br>`MirzaFeatureGuardTest.only the microphone in the real top bar is coloured` | side by side with Gboard and Samsung only on the owner's phone (LOOK_AUDIT.md) |
| ظ۲ | built | `MirzaFeatureGuardTest.the first open is voice, one tap switches each way, and a new start opens in the last mode`<br>`MirzaFeatureGuardTest.the top bar shows five buttons and «بیشتر» holds the rest, the microphone always in its corner` |  |
| ظ۳ | built | `MirzaFeatureGuardTest.in the real keyboard the voice screen fills the keys frame and switching keeps the height`<br>`VoicePanelLayoutTest.in the keys frame the voice panel fills it and the microphone sits in the middle`<br>`VoicePanelLayoutTest.measured freely, as the voice keyboard does, it keeps its own height` | likeness to the voice keyboard: owner's eye |
| ظ۴ | built | `MirzaFeatureGuardTest.only the microphone in the real top bar is coloured`<br>`MirzaLookAuditTest.only the microphone is coloured` |  |
| ظ۵ | built | `MirzaFeatureGuardTest.the real top bar draws mirza's design-system icons`<br>`MirzaLookAuditTest.bar and key icons come from mirza's design system`<br>`MirzaFeatureGuardTest.only the microphone in the real top bar is coloured` | the real bar shows the Solar icons and the thin microphone; that they are Solar is checked in the resource files |
| ظ۶ | built | `MirzaFeatureGuardTest.the persian keys the keyboard shows are samsung's rows, long-press letters and number row`<br>`MirzaLookAuditTest.every row of the mirza layouts has the same height`<br>`MirzaLookAuditTest.rial key label fits its key`<br>`MirzaFullKeyboardRegressionTest.persian number row is as tall as the letter rows` | space label centring: owner's phone |
| ظ۷ | built | `MirzaFeatureGuardTest.the top bar shows five buttons and «بیشتر» holds the rest, the microphone always in its corner`<br>`MirzaLookAuditTest.top bar buttons are centred away from the top edge` |  |
| ظ۸ | not built |  | owner's choice between two designs (LOOK_AUDIT.md) |
| ظ۹ | built | `MirzaFeatureGuardTest.the language key brings english, then arabic named in arabic, then persian again`<br>`MirzaFeatureGuardTest.the arabic keys are drawn in their own typeface and persian keys in mirza's`<br>`MirzaLookAuditTest.arabic is named in arabic and has its own font` |  |
| ظ۱۰ | built | `MirzaFeatureGuardTest.the app and its keyboard are app getmirza keyboard full named mirza persian keyboard`<br>`MirzaLookAuditTest.app name and id are its own beside the voice keyboard` | the merged manifest and resources as Android reads them; the APK by aapt2 (LOOK_AUDIT.md); installing both apps side by side: phone |
| ظ۱۱ | partly | `AuthClientIdTest.a sign-in in the keyboard app is made and saved as mirza-keyboard` | Google sign-in on the owner's phone not confirmed |
| ظ۱۲ | built | `KeyboardThemeTest.keys stand out from the panel and their text is readable`<br>`LiveOfflineSessionTest.text shows while speaking, before any pause`<br>`OfflineModelChoiceTest.Persian and English offer three models each, light to accurate`<br>`AuthTest.parses tokens from oauth standard response`<br>`DictationSubscriptionTest.the free week is read from the shop's trial flag` | the voice keyboard's own test suites (dictation, keyboard) |
| ر۱ | not built |  | U2; offline speech models are already downloaded apart (voice keyboard) |
| ر۲ | not built |  | U3; no remote switches in the full keyboard |
| ر۳ | built | `MirzaUpdatesTest.version N finds N+1 on the test address, downloads it in the background and checks size and fingerprint`<br>`MirzaUpdatesTest.a cut download resumes from where it stopped`<br>`MirzaUpdatesTest.the install session asks for no user action and names this app`<br>`MirzaUpdatesTest.a silent install that android turns into a prompt waits for a tap from then on`<br>`MirzaUpdatePolicyTest.silent install needs android 12, the install permission, a recent target and no other update owner`<br>`MirzaUpdatePolicyTest.without a tap only a silent install is committed, and only while the keyboard is hidden`<br>`MirzaUpdatePolicyTest.a check runs at most every four hours and never before the first unlock`<br>`MirzaUpdatePolicyTest.a background download waits for wi-fi unless the person asked or the update is forced`<br>`MirzaUpdatePolicyTest.the full keyboard reads only its own lists, never the voice keyboard's or qalam's`<br>`MirzaUpdatesTest.the settings page checks the full keyboard's own lists and says plainly when no server answered`<br>`MirzaUpdatePolicyTest.a manual check that reached no server never says you have the latest`<br>`MirzaOwnPackageChangeTest.the update download's component switch never reaches the engine's add-on reload, the keys keep typing`<br>`MirzaUpdatePolicyTest.a component switched inside this app is not an add-on change, the whole app is` | U1; keyboard/UPDATES.md. Silent install on Samsung, Xiaomi and with Play Protect: owner's phone |
| ر۴ | partly | `MirzaUpdatePolicyTest.a store build opens its store page and never installs`<br>`MirzaUpdatesTest.a store build finds the version but never downloads or installs it`<br>`MirzaUpdateChipTest.a tap on the chip goes to the install, or to the store page in a store build` | U1: the -Pstore=bazaar or -Pstore=myket flag; the store builds themselves (manifest without the install permission): U3 |
| ر۵ | built | `MirzaUpdatePolicyTest.a forced update cannot be dismissed and still never takes the place of typing`<br>`MirzaUpdateChipTest.a dismissed update stays away on the next open, a forced one has no close button and the keys still type` | U1: forced only when the list says so (forced, or min_version_code above the running version) |
| ر۶ | partly | `MirzaUpdatePolicyTest.only getmirza ir apk addresses are trusted, a test address only in a debug build`<br>`MirzaUpdatePolicyTest.a version without its size and fingerprint is never offered`<br>`MirzaUpdatesTest.a damaged file is refused and reported with a short reason`<br>`MirzaUpdatePolicyTest.update events carry codes and counts, never the notes`<br>`MirzaUpdatesTest.what was found and downloaded survives a new process, and the next start reports the install` | U1: getmirza.ir only, size and SHA-256, Android checks the signing key; events found, downloaded, install started, installed, failed. Roll-back events: U2 (packs) |
| ر۷ | built | `MirzaUpdateChipTest.the update chip shows in the real top bar when the keyboard opens and goes when typing starts`<br>`MirzaUpdateChipTest.a fresh copy's chip comes before the update chip, which comes back after the paste`<br>`MirzaUpdateChipTest.a dismissed update stays away on the next open, a forced one has no close button and the keys still type`<br>`MirzaUpdateChipTest.after a silent install the real top bar says «میرزا به‌روز شد» once and opens what is new`<br>`MirzaUpdateChipTest.a tap on the chip goes to the install, or to the store page in a store build`<br>`MirzaUpdatePolicyTest.the chip shows at open, goes when typing starts, and a dismissed version stays away for a day`<br>`MirzaUpdatePolicyTest.after a silent install the notice shows once`<br>`MirzaUpdateChipTest.the notice seen once does not come back, also when typing started at once`<br>`MirzaUpdatePolicyTest.version names keep their order inside persian text` | U1: order in the bar: suggestions while typing, then the clipboard chip, then the update chip, then the buttons. Keys mode only (the voice screen has no top bar) |
| ع۱ | not built |  | B1; today: Persian digits on the Persian keys, Latin above English and Arabic |
| ع۲ | not built |  | B1 |
| ع۳ | not built |  | B2 |
| ع۴ | not built |  | B2 |
| ع۵ | not built |  | B2 |
| ک۱ | partly | `MirzaClipboardPageTest.items survive closing the keyboard, newest first, and a tap pastes`<br>`MirzaClipboardPageTest.pin, delete one, and delete all asks first and keeps pinned`<br>`MirzaClipHistoryTest.newest first and no duplicates`<br>`MirzaClipHistoryTest.unpinned items expire after an hour`<br>`MirzaClipboardPrivacyTest.C4 an item that expires leaves the disk without another copy` | no search yet |
| ک۲ | partly | `MirzaClipClassifierTest.each text gets its kind`<br>`MirzaClipboardPageTest.a code and a card show their kind, filter and smart paste`<br>`MirzaClipHistoryTest.filter by kind` | no address kind; images: B4 |
| ک۳ | partly | `MirzaClipboardPageTest.the chip shows in the top bar, one tap pastes, typing hides it`<br>`MirzaClipChipTest.a new copy shows the chip, one paste hides it`<br>`MirzaClipChipTest.the label is one short line, and a code message shows the code`<br>`MirzaUserJourneyTest.one session types, swipes, corrects, restores, picks, pastes, switches mode, language and symbols` | text and codes; images: B4 |
| ک۴ | partly | `MirzaClipClassifierTest.smart paste offers the other shapes`<br>`MirzaClipboardPageTest.a code and a card show their kind, filter and smart paste` | card and phone shapes; digit shapes: B2 |
| ک۵ | not built |  | B4 |
| ک۶ | not built |  | B4; the engine's image insert path works (MirzaMediaFileProviderTest) but no button reaches it |
| ک۷ | not built |  | B4 |
| ک۸ | built | `MirzaClipboardPrivacyTest.C1 a clip copied while a password field is open is not shown or pinnable in a normal field`<br>`MirzaClipboardPrivacyTest.C1 a clip copied in private mode is not shown or saved after private mode ends`<br>`MirzaClipboardPageTest.a password is never saved and its chip shows dots`<br>`MirzaClipboardPageTest.private mode saves nothing and shows no chip`<br>`MirzaClipboardPrivacyTest.C2 no clipboard usage event in private mode or in a password field` | nothing from the clipboard goes to a server (no code path) |
| س۱ | not built |  | budget not met; F2 (LOOK_AUDIT.md: p50 196 ms on the emulator) |
| س۲ | not built |  | F2 |
| س۳ | not built |  | F2 |
| س۴ | not built |  | F2 |
| س۵ | not built |  | F2 |
| س۶ | not built |  | F2 |
| س۷ | not built |  | F2 |
| س۸ | partly | `MirzaFullKeyboardRegressionTest.speed meter reports median and worst five percent` | the meter and fullkeyboard/scripts/speed_check.sh (emulator only) exist; no automatic release gate |
| ص۱ | built | `MirzaFeatureGuardTest.the first open is voice, one tap switches each way, and a new start opens in the last mode`<br>`MirzaFullKeyboardRegressionTest.keyboard reopens in the last mode the person left it in` |  |
| ص۲ | built | `LiveOfflineSessionTest.text shows while speaking, before any pause`<br>`LiveOfflineSessionTest.a pause makes the phrase final and starts a fresh stream` | the voice keyboard's panel, unchanged |
| ص۳ | partly | `MirzaFeatureGuardTest.«مرتب کن» writes the server's tidy text and «برگردان» puts the typed text back`<br>`ServerActionStateTest.success applies the text and ends the request` | «مرتب کن» uses today's cleanup; the tone judgement (V1) is human |
| ص۴ | partly | `MirzaFeatureGuardTest.«مرتب کن» writes the server's tidy text and «برگردان» puts the typed text back`<br>`ServerActionStateTest.success applies the text and ends the request` | «برگردان» puts the whole text back after «مرتب کن» (tested with a local stand-in server); word-level restore: V2 |
| ص۵ | not built |  | V4 |
| ص۶ | not built |  | V4 |
| ص۷ | not built |  | V5 |
| ص۸ | not built |  | V5 |
| ص۹ | not built |  | V6 |
| ب۱ | built | `OfflineModelChoiceTest.Persian and English offer three models each, light to accurate`<br>`LiveOfflineSessionTest.text shows while speaking, before any pause` | the voice keyboard's offline models |
| ب۲ | partly | `MirzaFeatureGuardTest.the shipped half-space table writes the half-space on space` | half-space by table; punctuation rules: A4 |
| ب۳ | not built |  | M1, M2 |
| ب۴ | not built |  | M2 |
| ب۵ | not built |  | M3 |
| ب۶ | built | `MirzaFeatureGuardTest.the «میرزا» row offers sign-in when signed out, refuses in private mode, and never loses the text`<br>`ServerActionStateTest.offline says the action needs internet and starts no request`<br>`ServerActionStateTest.timeout ends the request, keeps the text, and a late answer is dropped`<br>`MirzaAiRowWidthTest.every server message shows whole beside its button on a narrow phone` | V3; only «مرتب کن» is built |
| ب۷ | not built |  | C2 |
| ه۱ | not built |  | I1 |
| ه۲ | not built |  | I2 |
| ه۳ | not built |  | I3 |
| ه۴ | not built |  | I4 |
| ه۵ | not built |  | I3 |
| ا۱ | partly | `MirzaFeatureGuardTest.the «میرزا» row offers sign-in when signed out, refuses in private mode, and never loses the text`<br>`MirzaFeatureGuardTest.the top bar shows five buttons and «بیشتر» holds the rest, the microphone always in its corner`<br>`MirzaBackspaceTest.D2 nothing is learned in private mode`<br>`MirzaBackspaceTest.restores in private mode are not remembered`<br>`MirzaClipboardPageTest.private mode saves nothing and shows no chip`<br>`ServerActionStateTest.private mode blocks the action before anything is read or sent, whatever else holds` | «خصوصی» in «بیشتر»; the online microphone in private mode is not checked |
| ا۲ | not built |  | C2 |
| ا۳ | partly | `MirzaFeatureGuardTest.usage events from typing, pasting, the «میرزا» row and switching carry no text`<br>`MonitoringTest.long values are cut, so no text the user wrote can ride along`<br>`CrashScrubTest.masksEmailAndPhone` | as the voice keyboard; no user switch for usage events yet (C2) |
| ا۴ | built | `MirzaUserJourneyTest.one session types, swipes, corrects, restores, picks, pastes, switches mode, language and symbols`<br>`MirzaFullKeyboardRegressionTest.keyboard reopens in the last mode the person left it in` | the practice itself: every owner issue keeps a test (MirzaFullKeyboardRegressionTest, MirzaBackspaceTest, this file) |
| ا۵ | partly | `MirzaFeatureGuardTest.the top bar shows five buttons and «بیشتر» holds the rest, the microphone always in its corner`<br>`MirzaFullKeyboardRegressionTest.keys settings map to the keyboard engine's values` | named buttons in the bar and a height setting; key names for the screen reader and large keys: C3 |
| ا۶ | not built |  | C2b |
| م۱ | partly | `MirzaFeatureGuardTest.the symbols key opens the two persian symbols pages and «اب» comes back`<br>`MirzaLookAuditTest.rial key label fits its key` | «» are on the period key's long press, not on the symbols pages |
| م۲ | not built |  | B5 |
| م۳ | built | `MirzaFeatureGuardTest.the persian keys the keyboard shows are samsung's rows, long-press letters and number row` | the bottom row has the half-space key where Samsung has the cursor key |
| م۴ | partly | `MirzaFeatureGuardTest.the persian keys the keyboard shows are samsung's rows, long-press letters and number row` | hints on ع ص ا ی د ز ط; whether they are drawn: owner's phone (B5) |
| م۵ | partly | `MirzaClipboardPageTest.the chip shows in the top bar, one tap pastes, typing hides it`<br>`MirzaUserJourneyTest.one session types, swipes, corrects, restores, picks, pastes, switches mode, language and symbols` | text; images: B4 |
| م۶ | partly | `MirzaFeatureGuardTest.the «میرزا» row offers sign-in when signed out, refuses in private mode, and never loses the text` | the «میرزا» row has «مرتب کن» only; tone, English, bullets: V4 |
| م۷ | not built |  | I4 |
| م۸ | partly | `MirzaFeatureGuardTest.the keyboard height setting makes the keys taller and shorter`<br>`MirzaFullKeyboardRegressionTest.keys settings map to the keyboard engine's values` | height setting only; key font size and high contrast: C3 |
| م۹ | partly | `MirzaFeatureGuardTest.the settings have the languages, typing, layout, sound and licences pages` | short settings; «آمار من» later |
| م۱۰ | not built |  | V4 |

## Broken today

Tests marked `@Ignore("BROKEN: …")` because the feature does not work today. Each line: the test, then what is broken.
Fixing the feature is its work package's job; remove the `@Ignore` in the same change.

- `MirzaFeatureGuardTest.a slide on the space bar sends the cursor keys` — پ۸ (A7): a slide left on the space bar opens the symbols page and a slide right changes the language, instead of moving the cursor. `mirza/src/full/res/values/strings.xml` sets `settings_default_swipe_left/right_space_bar_action` to `cursor_left/right`, but the engine (`AnySoftKeyboardSwipeListener`) reads its default from `swipe_action_value_next_symbols` / `next_alphabet`, so Mirza's value is never used (seen in a test on 25 Nov: left = -2 `MODE_SYMBOLS`, right = -99).

## Not guarded by a unit test

Rows whose criterion is a judgement or a measurement on a real phone; the note in the table says who checks them:
ظ۱ (look beside Gboard and Samsung), ظ۳ (likeness to the voice keyboard), ظ۱۱ (Google sign-in), ص۳ (tone), س۱–س۷ (speed).

## Spot check (G1, 25 Nov 2026)

Rows whose mapped tests were read to see whether they drive the real behaviour. «real»: the real service, view or store;
«weak»: only source files, constants or a pure function; what was added is in the row above.
پ۱, پ۲, پ۴, پ۴ب, پ۵, پ۶, پ۹, ظ۲, ظ۳, ظ۴, ظ۶, ظ۷, ظ۱۱, ص۱, ب۶, ک۱, ک۳, ک۸, م۱, ا۱, ا۳: real.
پ۳ (the completion test was a pure class with a small list), پ۸ (no test), ظ۵, ظ۹, ظ۱۰ (source files only),
ص۳, ص۴ (state machine only), م۸ (constants only): weak; a real test was added for each.
س۸ (the speed meter's arithmetic on fixed numbers): left as it is; the row's gate needs the emulator (`speed_check.sh`).
