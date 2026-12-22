# Parentheses in Persian and English text

Spec row پ۱۴ (owner, 27 Nov 2026: "Writing parentheses in Persian and English is a very bad experience in all
keyboards. Put tests, build the good output, and deliver it."). Code: `MirzaParentheses.kt` and the hooks in
`MirzaFullKeyboardService.kt` (`handleSeparator`, which no longer changes the key's character, `markOpenedLine`, `deleteMarkedParenthesis`, `parenOpenedReport`,
`filterGestureCandidates`). Tests:
`ParenthesesTest` (the rules and the reading table), `MirzaParenthesesTest` (the same cases typed through the real
keyboard), `MirzaParenthesesPathsTest` (every key, page and popup that types a bracket follows rule 1), helper
`BidiReading`; `MirzaParenthesesCloseTest` (case 14b). Rule 1 was changed by the owner on 3 Dec 2026 (case 12), on
4 Dec 2026 (case 13) and on 7 Dec 2026 (case 14, with the exception of case 14b; the rule now in force).

## The glyph rule (owner, 12 Dec 2026, after test build alpha15) — it overrides the 11 Dec rule below where they differ

Owner's words: on the Persian keys, the glyph that appears at the cursor must equal the glyph printed on the key
pressed. The key «)» must show «)» (open side facing left), the key «(» must show «(». The stored code point does not
count.

Measured on his phone (Samsung SM-S731B, Android 17, alpha15, zoomed screenshots):

1. In a right-to-left run (Persian letters before the cursor, or the keyboard's U+200F after the bracket) a stored
   U+0028 is drawn «)» and a stored U+0029 is drawn «(»: the platform mirrors. Alpha15 after Persian letters: the key
   «(» stored U+0028 and showed «)» (wrong); the key «)» in its `else` branch stored U+0029 and showed «(» (wrong). Only
   its `opens_after_space` branch (the key «)» stores U+0028) showed the right glyph.
2. Some apps also flip the committed bracket to its pair (Telegram, Bale, the t3code app: `host_flipped=true`); the
   read-back and one correction of alpha15 stay. Chrome's text box does not flip (`host_flipped=false`).
3. Alpha15 in t3code and Chrome still showed «)» for the key «(»: its target code point was wrong, not its mechanism.

The rule (test build alpha16, `MirzaParentheses.drawnRightToLeft`, branch `rtl_glyph` in the beta log line): on the
Persian keys in ordinary text, when the nearest character with a direction before the cursor on its line is right to
left (a Persian or Arabic letter, or U+200F; digits, spaces and punctuation are passed over), every bracket key stores
the other bracket of its pair: «(» → U+0029, «)» → U+0028, and the same for «[ ]», «{ }», «< >» and the guillemets. The
glyph drawn is then the key's label. So after Persian letters a writer opens with «)» and closes with «(»; a smiley
«:)» after a Persian word stores U+0028 for each mouth. The guesses of 11–12 Dec (opens after a space, a smiley's
mouth, a list marker «الف)») do not apply there; a list marker after a Persian letter is typed with the key «(». The
read-back stores what the keyboard intends (the mirrored bracket) and corrects an app that flips it, once. Rule 3 is
kept: a closing bracket after a typed space joins the word before it only when a bracket of its kind is open on the
line (`MirzaParentheses.openOnLine`), so «سلام » + «(» with nothing open stays «سلام )». Elsewhere (start of a line,
after Latin text or digits with no right-to-left letter before them on the line) the 11 Dec rule below is unchanged.
The text key «()» (both brackets in one key) is committed as it is: a pair is mirrored and reversed as a whole in a
right-to-left run, so its screen order is «()» either way. Tests: `MirzaParenGlyphRuleTest` (written to fail on
alpha15); the earlier tests that typed a pair after Persian letters with «(» then «)» now press the key that shows the
glyph wanted (`GlyphKeys`, `ParenModel.keyFor`), with the same stored text.

One commit per key (owner, 13 Dec 2026, after test build alpha16: «a bracket appears, is deleted, then the other
appears»; Gboard and Samsung commit once). Cause: `keepWrittenBracket` read the bracket back and, in an app that flips
it, deleted it and committed the mirror (two visible edits), and `markClosedStretch` committed U+200F after it (a third).
Now (alpha17): the engine commits the bracket and the mark in ONE `commitText` (`mMirzaCommitMark`). The read-back of
the first press tells whether the app flips (`hostFlips`, in memory, per app + kind of field + right-to-left letter on the
line + mark in the commit; not persisted, a restart learns again with one correction): CORRECTED learns «flips», KEPT
changes nothing. From then on that app gets the pre-mirrored bracket (`mMirzaCommitAs`) in one commit and flips it to the
bracket the key means; the glyph rule above is unchanged. When the read-back shows the pre-mirrored bracket was not
flipped, the guess is forgotten and the key's bracket is written at once (host line `corrected=forgotten`). The beta log
line ends with `edits=N`: the commit and delete calls the key made for its bracket (1 normally; 3 on the first press in
an app that flips; a bracket that joins the word before a space stays 2: the delete of the space and one commit).

Not covered (not measured on the phone): a field fixed left to right with a Persian line and no Latin first letter (no
U+200F is written there, so the bracket would be drawn unmirrored); a closing bracket typed right after Latin text inside
a Persian sentence («سلام (hi» + the key «)»): its stored U+0029 is paired with the opening one and drawn mirrored, «(».
At the start of an empty line in a field whose fallback direction is right to left, the key «(» stores U+0028, drawn
«)» once the line is laid out right to left.

Release 1.1.1 (review of alpha17, 13 Dec 2026, findings 2 and 3). The mark after a bracket that the glyph rule needs
(left-to-right line, web box) is written whether or not suggestions are on: the swap is made in every ordinary text field
on the Persian keys, so the mark goes with it (`meaningChoice`; `MirzaBracketReleaseFixesTest`). This overrides the
«no mark without suggestions» lines of rules 1 and 3 below for that mark; the mark before an opening bracket at a line's
start (`markOpenedLine`) keeps its suggestions condition. The English keys now read the line too, so an app that flips
brackets is learned from them as from the Persian keys (one commit per press once learned).

Known gaps of 1.1.1 (review of alpha17; not fixed):

- Late read-back while composing (finding 4): with a word being typed, the read-back of the bracket can run on text the app has not updated yet, so it may miss a flip.
- Learned memory key shared by two fields (finding 5): two fields of one app with the same kind and the same line direction share one entry of the flip memory (`hostFlips`), so a field that does not flip gets one wrong guess, corrected once.
- Double space after a tap-moved cursor (finding 6): the flag of the one-full-stop rule (`mDoubleSpacePeriodDone`) is reset by a typed key, not by a tap, so right after a tap the next double space gives no full stop.

## The rule in force (owner, 11 Dec 2026, after test build alpha3) — everything below is history where it differs

Each bracket key writes what its label means: «(» U+0028 (opening), «)» U+0029 (closing); the phone mirrors them in
right-to-left text. No setting, no case 14b. Exceptions: (1) on the Persian keys the key «)» at the start of a line
writes U+0028; (2) on the Persian keys the key «)» after a space or right after a word writes U+0028 when no parenthesis is still open on
that line (owner, 11 and 12 Dec 2026, test builds alpha7 and alpha9: he presses it to open, and «این جا)» and «سلام)» were wrong; not after a digit or a smiley's eyes, and not for a lone word of up to three characters at the start of a line, a list marker «الف)»;
`MirzaParentheses.opensAfterSpace`); (3) when one is open, the closing parenthesis typed after a space closes it and
joins the word before it, as a comma does. The keyboard looks back at most 200 characters on the line. In a line that
may be laid out left to right, either bracket after a Persian word takes U+200F after it. Alpha3 had swapped the two
keys; the owner rejected it. Tests: `MirzaParenPersianKeysTest`, `MirzaParenthesesVisualTest`.

Owner, 22 Dec 2026: on a line with no letter yet (the start of a field, a new line, only brackets so far) both keys of
a pair wrote the opening bracket. There the Persian keys now store the other bracket of the key's pair, as after a
Persian letter: the key «)» U+0028 (as before), the key «(» U+0029 (was U+0028). The two keys differ, the same key
twice gives the same bracket twice, and each bracket is drawn as its key once the line has its Persian letter (at
once in a field laid out right to left). In an empty field laid out left to right the bracket shows the other shape
until that letter comes. A space, a digit or a letter on the line: the rules above, unchanged. Not «< >». Code:
`MirzaParentheses.bareLine`, `mirrorsOnBareLine`. Tests: `MirzaBracketEmptyLineTest`, `MirzaParenLockTest`.

The same holds for «[ ]», «{ }» and the guillemets (Ali and the owner, 11 Dec 2026; `MirzaBracketJoinTest`). «< >»
take only the direction mark: «>» is also "greater than", an arrow head and the Markdown quote mark, so it does not
join the word before a space and does not turn into «<» at the start of a line.
No closing bracket joins in a password or another non-text field, and none joins an opening bracket: an empty pair
(«( )», «- [ ]») stays as typed. A closing bracket that should have joined and did not sends the event
`full_bracket_not_joined` (flags and character classes only; `MirzaBracketDiagnosticTest`).
A smiley's mouth goes on closing: «:))», «:-)))» (review of alpha13: the second «)» was stored as an opening).
A beta test build (update channel `beta`) logs one logcat line per bracket key, tag `MirzaBracket`: the key's label,
the brackets and marks written, the branch that chose the bracket, whether a word was being composed, and the last
three characters before and after the key as classes (brackets and marks by code point), the host app and the channel.
No letter or digit of the text, no network, no event (owner's phone, 12 Dec 2026: alpha13 in Telegram did not do what
the tests do; `MirzaParenPersianKeysTest`).
Some apps mirror a bracket right after it is committed in a line that already has right-to-left letters (owner's
phone, 12 Dec 2026, alpha14: Telegram and Bale; not at the start of an empty line). After each bracket key the keyboard
reads the bracket back; where the app holds the other bracket of the pair, the keyboard writes that one in its place
(one batch edit), the app mirrors it again, and the bracket the rules chose is stored. One try per key; an app that does
not mirror sees no extra edit. The log line adds `host_flipped=true|false|unchecked` and `corrected=true|false|failed`
(`MirzaBracketMirrorHostTest`).

## Why parentheses go wrong

A text holds its characters in the order they were typed. The screen decides where each one is drawn (the Unicode
bidirectional algorithm, UAX #9). Two facts matter:

1. A parenthesis has no direction of its own. It takes the direction of the text around it, and inside Persian text
   it is drawn mirrored: the character «(» (U+0028, "opening") is drawn «)» and stands at the right.
2. The line itself has a direction. An ordinary Android field takes it from the first letter of the line. Some
   fields fix it left to right whatever is typed (many web forms, apps not made for Persian).

`MirzaParenthesesVisualTest` types through the keyboard service and compares the stored characters, the
left-to-right screen order, and the caret. For each paragraph, `BidiReading.visualOrder` uses `java.text.Bidi`
with first-strong direction and the field's locale direction as fallback. It mirrors parentheses in right-to-left
runs and keeps spaces visible in the comparison. A final key press checks where the next character lands.
[Android text direction](https://developer.android.com/reference/android/view/View#attr_android:textDirection)

## What was measured (27 Nov, before the change)

| # | Case | Field | Expected by a Persian reader | Before | After |
|---|---|---|---|---|---|
| 1 | Key shapes on the Persian symbols page | text | the key that shows «(» puts the shape «(» into Persian text | right (the engine already writes the other character on right-to-left letters) | right, now guarded by a test; **replaced 3 Dec** by case 12, then 4 Dec by case 13 |
| 2 | Same keys in a password, address or e-mail field on Persian letters | password, URL, e-mail | the key writes what it shows | **wrong**: «(hello)» was written as «)hello(», so a password with a parenthesis got the other character | right |
| 3 | «سلام (hello) خوبی» | first letter decides / right to left | as written | right | right |
| 4 | «سال (۲۰۰ من)», «سلام (خوبی)», a line that ends with «)» | all three kinds | as written | right | right |
| 5 | «من)» (a lone closing parenthesis) | first letter decides / right to left | curves toward the word | right | right |
| 6 | «(hello) سلام» (a Persian line that starts with a Latin word in parentheses) | first letter decides | Latin word at the right, then «سلام» | **wrong**: the line turned left to right; the reader met «سلام» first and the Latin word last | right, with one mark before the parenthesis |
| 7 | "hello (سلام) they" on the English keys | first letter decides / left to right | as written | right | right |
| 8 | Backspace over «()» | text | one parenthesis per press | right | right; a parenthesis with a mark goes with its mark in one press |
| 9 | «سلام (Google) خوبی» | fixed left to right | as written | wrong: read from the right it is «خوبی (Google) سلام» | **not mended** (see limits) |
| 10 | «الف)» | fixed left to right | «)» after the word | wrong: «)» lands at the far right | **not mended** (see limits) |

| 12 | «سلام » + the key that shows «(» + «خوب» + the key that shows «)», the English habit (owner, reported three times, last 3 Dec) | text, address bar after a Persian word | «سلام (خوب)» | **wrong** by the old rule 1: «سلام) خوب(» | right (3 Dec): either key opened or closed by the text before it; **replaced 4 Dec** by case 13 |
| 13 | The owner, 4 Dec: «اصل مشکل اینه که معلوم نیست چه زمانی کیبرد داره پرانتز باز را ثبت می‌کنه و چه زمانی پرانتز بسته. به این مورد مخصوصا در ابتدای یک خط و میان ان باید خیلی دقیق توجه کنی. )( الان هر دوی این علامت ها با دکمه ی پرانتز باز از کیبرد فارسی در میانه ی جمله فارسی نوشته شده است!!!! این ها هم هر دو با دکمه پرانتز بسته نوشته شده است )()(!!!!» | text | each key does one thing: «دکمه‌ی پرانتز باز» opens, «دکمه‌ی پرانتز بسته» closes, at the start of a line and mid-sentence | **wrong** by the 3 Dec rule: the same key gave «(» or «)» by the text before it, so the opening key twice gave «)(» | right (4 Dec): the key labelled «(» always writes U+0028 and the key labelled «)» always U+0029; the opening key twice gives «((», the closing key twice «))» |
| 14 | The owner, 7 Dec 2026: «هرچه روی کلید است همان عمل کند». The shape on the key is the shape on the screen. | text (Persian, Arabic letters and their pages) | the key whose label shows «(» draws «(» where it is typed, the key labelled «)» draws «)» | case 13: the key labelled «(» stored U+0028, which a right-to-left line draws as «)» | right (7 Dec): on right-to-left letter pages and their symbols pages, the code page and the phone pad when the letters are right to left, in ordinary text, the key labelled «(» writes **U+0029** and the key labelled «)» writes **U+0028**, always, by every road. English pages and left-to-right locales write what they show. A setting turns it off. See "The rule". |
| 14b | The owner, 7 Dec 2026: the one exception to case 14. | text | after «(لف» (a bracket still open) and a word, the opening key closes | the opening key opened a second bracket | right (7 Dec): see rule 1b |
| 15 | The owner, 9–10 Dec 2026, under case 14: «قبل اسپیس پرانتز باز کردم)», «بعد از کلمه( … پرانتز بسته زدم پرانتز باز شد», «پرانتز باز گذاشتم ) ولی پرانتز بسته نوشت», «هنوز پرانتز کار نمی‌کنه», «پرانتز در زبان‌های راست به چپ با چپ به راست فرق دارد» | text | the opening key opens, the closing key closes; the phone draws each in the line's direction | **wrong** by case 14: each report is case 14 working as built (the «(» it drew after a Persian word curves back toward the word, a closing bracket to a Persian reader) | right (10 Dec): the setting is off by default (new preference key, so every install moves): each key writes its meaning, U+0028 or U+0029. The opening key after a Persian word takes U+200F after it where the line may be drawn left to right (a line that starts with a Latin word or link, a web page's box) and no Persian letter follows on the line, so it is drawn opening at once (`opensNeedsMark`; the 7 Dec report under case 13). Case 14b stays. Test: `MirzaParenByMeaningTest` |
| 11 | «سلام (خوبی)» typed by the key shapes in an address bar that is a search box (Chrome's, owner 2 Dec) | address (URI) | as written | **wrong** (alpha53, emulator): rule 2 kept the address keys plain, so the line read «سلام) خوبی(» | right: after a Persian word the keys write the shape they show there too; an address (no Persian letter before the cursor on its line) stays plain; no mark is written there |

Emulator check, 2 Dec (keys picked by shape on the Persian symbols page): a Chrome page text box, a right-to-left
text box and Google Messages read «سلام (خوبی)» right before and after this change; Chrome's address bar read it
reversed before and right after. Telegram and a notes app were not on the emulator. Which app the owner used is not
known.

So the owner's "very bad experience" has three real causes here: case 2 (a bug of ours), case 6 (every keyboard), and
cases 9–10 (the app's field, every keyboard).

## What the other keyboards do (behaviour only)

- Android's open-source keyboard, which Gboard grew from, has for Persian and Arabic: the key that shows «(» writes
  «)» and the key that shows «)» writes «(» (public resource `values-fa/donottranslate-more-keys.xml`:
  `keyspec_left_parenthesis` = `(|)`). The key order stays «(» then «)». The same holds there for «[ ]», «{ }» and «< >».
  This was the rule our engine had until 4 Dec (case 13), and the Persian standard layout (ISIRI 9147) does the same on a
  computer. The owner decided against it on 4 Dec (each key writes what its label means) and for it again on 7 Dec
  (case 14), with a setting to go back.
- Not checked on a phone in this work package: Gboard's and Samsung's current behaviour, and whether either writes a
  direction mark. From the open-source keyboard, no mark is written. Case 6 goes wrong there for the same reason it
  went wrong here.

## The rule

1. **The key writes the character that draws the shape on its label** (owner, 7 Dec 2026, case 14; it replaces the 4 Dec
   rule "each key writes what its label means", which replaced the 3 Dec rule "either key opens or closes by the text
   before it"). Since 9 Dec 2026 (owner's reports A–D) the line decides, not the letters in use: the keyboard reads
   up to 200 characters before the cursor and takes the direction of the line from its first letter with a direction,
   as an Android field does by default (U+200F counts as right to left). In a right-to-left line **the key labelled «(»
   writes U+0029 and the key labelled «)» writes U+0028**, on the Persian, Arabic and English keys alike; in a
   left-to-right line each key writes what it shows. With no such letter in the line yet, an ordinary text field
   follows the letters in use (Persian keys: right to left) and an address or e-mail field stays left to right. The
   code page does not read the line: it follows the letters in use.
   **Inside a stretch of the other direction** (two reviews of b4cc47af, 9 Dec 2026): the line decides only when the
   letter nearest the cursor has the line's direction; there a bracket is drawn the same whatever follows. After a
   letter of the other direction (an English stretch in a Persian line, a Persian stretch in an English line) the
   shape depends on what follows. The opening key is followed by its content, typed on the same keys, so the letters in
   use decide, as before 9 Dec («تابع print(x) را» stays `print(x)`). **The closing key draws «)» at the line's end and
   with a letter of the line's own script after it** (review 2): when the letters' choice does not, by the
   bidirectional algorithm (`java.text.Bidi`, paired brackets included), the other bracket is written («سلام (نسخه beta»
   + the English «)» stores `سلام )نسخه beta(`; «hi سلام» + the Persian «)» stores U+0029). A text key holding brackets
   writes each as its own key would. Case 14b looks for the open partner of what the closing key writes now.
   **A mark after the closing bracket** (review 3 of ae70ac73, 1.0.41): in ordinary text the closing key after a letter
   of the other direction must be right whatever comes next: at the line's end, before a letter of either script, and
   after a full stop («Google سرویس (جیمیل) را معرفی کرد», «سلام (hello) world», «. بله»). Right means it is drawn «)»,
   in the direction of the bracket it closes (the nearest one before it drawn «(» that is not closed yet; with none,
   the line's direction), and that bracket is still drawn «(», so the pair stays around its words. When no bracket
   alone is right, the bracket is followed by a direction mark (U+200F or U+200E, the one that is right): between two
   characters of one direction the bracket keeps that direction whatever follows. «Google سرویس (جیمیل)» stores
   `Google سرویس )جیمیل(` + U+200F; «سلام (hello)» stores `سلام )hello(` + U+200F; «hi سلام)» stores U+0029 + U+200E.
   No mark where a bracket alone is right («تابع print(x)», a Persian pair, an English pair). The mark is the
   keyboard's own, as rule 3's. One backspace takes a bracket and the mark right after it together, whoever wrote
   them and whatever happened since (the keyboard hidden and shown again, text put in earlier in the line), so the
   mark is never left alone (`deleteMarkedParenthesis`; review of 0f179489). Never in an address or e-mail field
   (rule 2), on the code page, or in a field without suggestions (the app asked for none, or the person turned them
   off: a search or user-name box), as for rule 3: the bracket alone there. `MirzaParentheses.choice`. In an
   address or e-mail field too, inside such a stretch the letters in use decide. `MirzaParentheses.swapped`; one read of
   the field per bracket key, shared with case 14b. Every road follows the key's identity: a tap, the
   «۱۲۳» slide, a long press, the popups, the number row's long press, a text key (each bracket in its text). So the
   key's shape is the shape drawn where it lands, also for the English keys in a Persian line («سلام (hello) خوبی»
   with the English closing key) and for the Persian keys in an English line. The setting «پرانتز مطابق شکل کلید»
   (Settings, typing; default on until 10 Dec 2026, off since: case 15) off restores the 4 Dec rule on every road: each key writes U+0028 or U+0029 by its
   meaning. A mixed pair (one key from each language) is no longer two of the same character.
   What changed in the finished sentence: with case 14 the stored text is «سلام )خوبی(» and the pair faces outward in a
   right-to-left line («(» at the right end, «)» at the left end of the words). The owner accepted that knowingly on 7 Dec
   2026; the setting exists to go back.
   **A typed space stays where it is** (owner, 9 Dec 2026, report A). The engine's swap of punctuation and space
   («word )» → «word) ») no longer moves a bracket in front of a space typed with the space key; it still moves a
   closing bracket in front of the space the suggestion bar adds after a picked word («word) »). The same holds for every
   closing bracket `) ] } »` (`]` is a sentence separator too). The engine decides
   the sentence end and that swap by the key's meaning (`mirzaBracketKeyMeaning`), not by the stored character.

1b. **One exception: the opening key closes an open bracket after a word** (case 14b, owner, 7 Dec 2026). On right-to-left
   letters, in ordinary text, when a bracket opened earlier in the same line is still open (checked up to 200
   characters back) and the cursor is right after a word (a letter, digit or mark), the first press of the opening
   key writes the closing bracket. An earlier unmatched closing bracket cannot cancel a later opening bracket. If the
   person then presses Backspace (taking that bracket away) and the opening key again, it writes an opening bracket.
   The undo means «I meant to open». A space, a new line or another character after the word cancels it: the opening key opens. The
   closing key is never changed. Where that bracket takes a direction mark (rule 1), the Backspace takes both and the
   undo holds the same (review of 0f179489). The keyboard remembers one place (`autoClosedFrom`, `autoClosedAt`, `undoOpenAt`), checked against the
   cursor when the key is pressed, and reads the field once, only for the opening key. It holds with the setting on and
   off, on every road of the opening key except a text key. Not in password, address, e-mail, phone, number, card or
   code fields (rule 2), not on the English keys, not on the code page (code opens a bracket after a name: `f(g(`).
   Brackets that open nothing are not counted (owner, 10 Dec 2026, fix 2): a pair in English order with no
   right-to-left letter inside («f(x)», «(see this)», «(12)»: the Persian keys write a pair as «)…(» in a
   right-to-left line), a U+0029 after the number of a list item (digits at the line's start or after a space, the
   bracket at the line's end or before a space: «1) », «۱)»; review of 18a7f8cb: «در ۱۴۰۳(شمسی» opens a bracket), a
   smiley («:)», «:-)», «;)», «=)»), and a bracket right after a Latin letter with no right-to-left letter or mark
   after it («f(x», «a) b»). Tests:
   `MirzaParenthesesVisualTest.theOpeningKeyIsNotFooledByBracketsThatOpenNothing`.
1c. **Web text boxes** (owner, 10 Dec 2026, report B on 1.0.41). A web page's multi-line box (a `textarea` or a
   `contenteditable`) draws a line left to right when the page sets no `dir`, and by its first letter with `dir=auto`;
   the keyboard cannot see which. Such a box is known by its kind alone: Chromium gives every web field the variation
   web edit-text and adds the multi-line flag for these two (`ImeUtils.computeEditorInfo`), in Chrome and in the
   Android System WebView alike, so a WebView inside any app counts and a browser's own native field (an address bar)
   does not (review of 18a7f8cb). Firefox (GeckoView) was not checked. In such a box, in a line whose first letter is
   right to left, each bracket key writes a bracket that draws its label under both layouts; where no bare bracket
   does (at the line's end), the bracket takes U+200F after it, and one Backspace takes both. Only where rule 3 writes
   marks (never in an address, e-mail, password or no-suggestion field), and only after a letter of the line's own
   direction: after a Latin word in a Persian line no bracket keeps its pair around the word in a line drawn left to
   right (below, «A field fixed left to right»), so there the first letter decides, as in any field. Case 14b reads
   which bracket is open by the first letter too. A one-line web field and an app's own field follow Android's default
   (the first letter) and keep the bare bracket. Tests: `MirzaParenthesesVisualTest.webBox…`, `webViewBox…`,
   `appFieldKeepsTheBareBracket`, and the sweep's web edit-text field under both layouts.
1d. **A Persian stretch in a line that starts in English** (owner, 10 Dec 2026, report B; seen on the emulator in a copy
   of T3 Code's composer, a native `EditText`, text and multi-line, laid out by its first letter; the composer sets no
   direction and adds no hidden character). A line that starts with a Latin word or a file chip («@AGENTS.md سلام») is
   drawn left to right. The Persian opening key after a Persian word wrote U+0029, which drew «)» at the line's end
   until its content was typed. It now takes U+200F after it and draws «(» at once; one Backspace takes both, and a
   swiped word after it gets no space (rule K2 looks past the mark). When the keyboard would write a mark after an
   opening bracket (here or by rule 1c), it reads the rest of the line after the cursor once; a Persian word there
   already makes the bare bracket right, so no mark is written (re-review of a357e345). Only
   where rule 3 writes marks; in a no-suggestion field it still draws «)» until its content is typed. The English keys
   after a Latin word in a Persian line keep the bare bracket («تابع print(x) را» stays `print(x)`). Tests:
   `MirzaParenthesesVisualTest.theOpeningKeyAfterAStretchOfTheOtherScriptDrawsItsShapeAtOnce`, `midLineInAnEnglishLine`.
2. **Outside ordinary text the key writes what it shows.** Password, phone, number, card and one-time-code fields and
   code mode hold no Persian sentence; nothing is swapped there. An address or e-mail field is the same until its line
   is right to left (a Persian search in an address bar, case 11): then rule 1 holds there too. No mark is ever
   written in any of these fields, nor in a text field without suggestions (rules 1 and 3).
3. **The mark before an opening bracket at a line's start.** When the opening key of the Persian keys (its identity, the key labelled «(»; the character
   it stored is U+0029 now) is the first thing with a direction
   in its line, and the next character is a Latin letter (typed or swiped), a right-to-left mark (U+200F) is written
   before that parenthesis. Without it the Latin letter is the line's first letter and the whole line turns left to
   right. Nothing is written when a Persian letter follows, when a letter stands before the parenthesis in the line,
   or when the parenthesis came from the English keys. More exactly:
   - A line starts after a paragraph end (Unicode class B: `\n`, `\r`, U+0085, U+2029). U+2028 breaks the line and
     not the paragraph, so the word before it still gives the direction and no mark is written after it (test).
   - Only for a letter the person types or swipes right after the parenthesis. The cursor moved away (a tap, the
     app), a paste, dictated text, an emoji or a conversion ends the wait: no mark then, and none later.
   - A swipe gets the mark only when it gives a word; a swipe that gives none writes nothing, and the letter typed
     next still gets the mark.
   - Not in a field without suggestions (the app asked for none, or the person turned them off): such a field
     often holds a code, a user name or a search word, and a hidden character there does harm.
   - Not where the app does not tell the place of the cursor: the mark could not be known again for rule 4.
4. **Backspace takes the keyboard's own mark with its parenthesis** in one press, so no invisible character is left
   behind. For rule 3's mark (before an opening bracket) the keyboard remembers the place of each mark it wrote, for
   the input session it wrote it in (`MirzaParentheses.OwnMarks`); a mark the person, a paste or the app wrote there
   is never deleted with its parenthesis: it goes as an ordinary character, one press each. A bracket followed by a
   mark (rule 1's mark after a closing bracket) is always one unit for Backspace, whoever wrote it.
5. Two marks exist: U+200F before an opening bracket at a line's start (rule 3), and U+200F or U+200E right after a
   closing bracket where no bracket alone is right (rule 1). No other mark is written.
6. The edit that writes or deletes the mark is announced to the engine first (`markExpectingSelectionUpdate`), and
   goes through the edit connection, so the app's late cursor reports of it are taken for the keyboard's own and
   the Latin word that follows stays composed (tests with late reports; see "Checked" below for the emulator).

7. **No space after an opening bracket** (work package K2). A swiped word right after an opening bracket or
   opening quote is written against it: «(they», not «( they». The swipe engine put a space before a swiped word
   after every character except a space, a new line, an apostrophe and a hyphen. "Opening" is the character's own
   Unicode class (open punctuation and initial quote: «( [ {», the guillemet U+00AB, the curly quotes U+201C and
   U+2018, the Arabic ornate U+FD3F), not its drawn shape: rule 1 stores U+0028 for the key labelled «(». After a closing bracket, a word or a comma the space stays. A word picked from the
   bar after an opening bracket never had a space before it; a test now guards that. The mark of rule 3 is still
   written for a swiped Latin word (`MirzaParentheses.opens`, hook `isGestureJoinedTo` in the swipe engine).

Why this and not more: with paired brackets in the layout algorithm, most cases in the table are already right
without a mark, and a mark that is not needed is a stray character in what the person copies or sends. A mark is
written only where a test showed no bracket alone to be right: rule 3's before an opening bracket, and rule 1's after
a closing bracket (1.0.41). Neither is written in password, address, e-mail or no-suggestion fields, or on the code
page.

Cost on the key path: one flag check per key and per cursor report. The field is read once when a Latin letter
follows such a parenthesis (64 characters on Android 12+; the extracted text on Android 8–11, as the whole-word
backspace reads it). Each backspace reads the two characters before the cursor; the place of the cursor is read
only when they are a bracket with a mark.

## Not mended (reviews 2 and 3, 9 Dec 2026)

A bracket is a neutral character: its shape and place on the screen depend on the letters on both sides, and the
keyboard writes it before the letters after it exist. Since 1.0.41 the closing key writes a direction mark where no
bracket alone is right (rule 1, «A mark after the closing bracket»), so the cases listed here in 1.0.40 are mended:
«سلام (hello) world», «ok سلام (خوبی) ب», «سلام (a) (b) خوبی», and «hi سلام (ب) x» (the opening bracket is drawn
around «ب» now, not between the Persian words). These stay:

- **An address or e-mail field, Persian keys in a left-to-right line.** No mark is ever written there (rule 2), and no
  bracket alone is right both before English and before Persian. «hi سلام (ب)» stores `hi سلام )ب)`: right at the
  line's end and before English («hi سلام (ب) x»); before Persian («hi سلام (ب) د») the closing bracket draws «(».
  Pinned by `MirzaParenthesesVisualTest.anAddressFieldKeepsNoMarkAndThePersianEndingIsNotMended`.
- **A second opening bracket inside a bracketed stretch of the other script**: «hi (سلام (» on the Persian keys in an
  English line. The new bracket pairs with the first one (the bidirectional algorithm pairs brackets, paired brackets
  rule N0), and no stored bracket draws «(» there, alone or with a mark after it; the keyboard keeps its usual choice.
  The sweep (MirzaParenthesesSweepTest) prints such rows as `NOT MENDED` and asserts their exact number in each of
  its three tests: a row counts so only when no form (either bracket, alone or with either mark after it) draws the
  key's label before every follower it is judged with, and only for an opening key inside an open bracket. Any other
  wrong shape, or a change of the number, fails the sweep.

## Limits (not done, and why)

- **After the field opens again** (the keyboard closed and opened, another field and back, the app restarted the
  input), the keyboard no longer knows its mark: the text may have changed meanwhile, and a mark found in a field has
  no known author. Backspace then takes two presses there (the parenthesis, then the mark). The same on every
  Android version; nothing is read from the field when it opens (tests).
- **Text typed or deleted before a mark** moves it; the keyboard does not follow. That mark then also takes two presses.
- **Pasted or dictated Latin text** right after an opening parenthesis at the start of a line gets no mark, so that
  line turns left to right as before this change. Decision: the mark is written only for what the person types or
  swipes; a paste or a dictation never gets a hidden character added (tests show none is written, then or after).
- **A pair put around selected text** (the engine wraps a selection when a parenthesis key is pressed) gets no mark.
- **A person who turned suggestions off** gets no mark anywhere (rule 3).
- The mark is also written in a field the app fixed right to left or left to right, where it is not needed: the
  keyboard cannot see the direction of the field. It is one invisible character in what is copied out.

- **Case 14 in a field fixed left to right:** «سلام (خوبی)» typed on the Persian keys is stored «سلام )خوبی(» and reads
  «(سلام )خوبی» there (the pair no longer encloses the word; it did before 7 Dec). Known to the owner; the setting
  goes back. The same line in a field the app turns by its first letter or fixes right to left reads in the typed order.
- **Case 14b is not done for a bracket from another page or key** (a bracket the English keys wrote counts as the
  closing character of the Persian keys when it is a U+0029 pair); an open bracket farther than 200 characters back is
  not seen; a text key (the key writes a whole text) never closes.
- **A field fixed left to right** (cases 9 and 10). A Latin word inside a Persian line is out of place there with or
  without parentheses («سلام Google خوبی» reads «خوبی Google سلام»), and a mark next to the parenthesis does not
  mend it (test `پ۱۴ persian text in a field fixed left to right…`). A mark after a lone line-end «)» would mend case
  10 there, but the keyboard cannot see which kind of field it is in, and in every other field that mark would be
  stray. Only the app can turn its line. The same holds for a Persian line that starts with «(» in such a field (emulator, 4 Dec, a Chrome
  `<textarea>`): «(سلام) خوب» is stored right but shown with «خوب» at the right.
- **Rule 1 reads only the text before the cursor** (200 characters). A bracket typed at the start of a line that
  already has words after the cursor follows the letters in use, not those words; a line that starts farther back than
  200 characters is judged by its last 200. A field fixed in one direction by the app is not seen either (below).
- **Parentheses and digits in a paragraph with no strong character** follow the editor's locale fallback. With a
  left-to-right fallback, the stored Persian keys' parentheses draw unmirrored until a strong RTL character sets
  the paragraph direction. Phone and number fields follow rule 2.
- **While typing** in an app's field fixed left to right, an opening parenthesis after a Persian word sits at the far
  right until the next Persian letter is typed. It heals by itself. In a web page's multi-line box rule 1c mends it.
- **A mark that stops being needed** (the Latin word is deleted and a Persian one typed in its place) stays; the line
  is right to left either way.
- **Brackets «[ ] { } < >» and «« »»** were never swapped on the Persian keys; each key writes what it shows (only
  the parentheses follow case 14).
- The mark of rule 3 for an Arabic line follows the same rule (the engine's swap is for every right-to-left layout).
- Gboard and Samsung were not checked on a phone.

## Checked

- Unit tests: the layout algorithm (`java.text.Bidi`) reads every case of the table; the same cases are typed through
  the real keyboard service on a fake field, also with cursor reports that arrive 0 to 3 keys late.
- The late-report tests pass with and without `markExpectingSelectionUpdate()`: in the tests the letter that follows
  the mark announces its own edit in the same key press, and the edit connection already notes every edit. So the
  tests guard the result, and the emulator check below is the evidence for rule 6.
- Emulator (27 Nov 2026, `qalam-emu`, Android 15, Messages draft, release build of this branch): «(» on the Persian
  symbols page, then "hello" on the English keys. The field held U+200F «(hello»; the log showed four late reports of
  own edits (`MirzaOrder: late own report`); "hello" stayed underlined as the word being composed and the strip
  showed «hello, Jello, yellow». Five backspaces left the mark and «(»; one more emptied the field. The whole line
  «(hello) سلام» showed the Latin word at the right, as a Persian reader expects.
- Emulator (3 Dec 2026, owner's alpha72 report "reversed again", Telegram suspected; debug build of e8aee9f1): in
  Telegram's country search field and a Google Messages draft, dark and light, «سلام (خوب)» picked by shape (tap,
  «۱۲۳» slide, swipe beside the bracket) held U+0028 after «سلام » and U+0029 after «خوب», no mark, and read right;
  Telegram removed or moved nothing. Pressing the key that shows «(» first gave «سلام) خوب(» (U+0029 is a closing mark,
  so the engine also puts it before the space). That order was the old rule 1; the owner decided the same day to change
  it (rule 1 now; case 12). The new rule is checked in unit tests only, not yet on the emulator. Telegram's chat field was not reached (it needs a sign-in).
- Emulator (4 Dec 2026, owner's rule of case 13; debug build of this branch, Android 15, light and dark): keys picked by
  their labels on the Persian symbols page. Google Messages: «سلام (خوبی)» held U+0028 after «سلام » and U+0029 after
  «خوبی»; «(سلام) خوب» held U+0028 at the start and U+0029 after «سلام»; both read right. The owner's sequences
  mid-sentence: the opening key twice gave «((», the closing key twice gave two U+0029 («سلام) )»: the engine puts the
  first closing mark against the word, as before). A Chrome page `<textarea>` (fixed left to right) held the same
  characters; «سلام (خوبی)» read right there, «(سلام) خوب» did not (limit above). Screenshots and code points:
  `~/tmp-scripts/alpha74/brackets/`.
- Unit tests, 7 Dec 2026 (case 14 and 14b): the rule on every road and state, with the setting on and off
  (`MirzaParenthesesPathsTest`, `MirzaParenthesesMatrixTest`, `MirzaParenthesesTouchTest`), the cases through the real
  service (`MirzaParenthesesTest`, `MirzaParenthesesCloseTest`), the rules alone (`ParenthesesTest`). Not checked on a
  phone or the emulator yet.

## Screen order before and after the auto-close fix

The Robolectric baseline at `cb5f62e6` already kept the opening bracket after the typed space in the reported
sequence. The failure reproduced here was in rule 1b. An unmatched closing bracket earlier in the line hid a
later unfinished pair, so the opening key opened again. The fixed run passed 106 targeted parentheses tests,
including all 36 scenarios below. Each row also checked the stored text, caret, and insertion point of the next
character. The physical-phone report remains unverified.

The visual columns run from the left edge of the field to the right. To keep this table itself from reordering
Persian runs, `S L A M B D` represent `س ل ا م ب د`. Superscript digits represent Persian digits and the comma and
question mark stand for `،` and `؟`. `·` is a space, `↵` is Enter or a new line, `⇄` switches language, `←` moves the
caret one stored character back, and `⌫` is Backspace. `‹` and `›` select the opening and closing shapes from a popup.
Rows start on Persian keys except those that explicitly begin in English. The last four rows have the shape setting off.

| Scenario | Typed keys | Expected visual | Before | After |
|---|---|---|---|---|
| opening at line start | `(` | `(` | `(` | `(` |
| closing at line start | `)` | `)` | `)` | `)` |
| opening right after word | `SLAM(` | `(MALS` | `(MALS` | `(MALS` |
| opening after typed space | `SLAM·(` | `(·MALS` | `(·MALS` | `(·MALS` |
| opening after space inside text | `SLAM·B←(` | `B(·MALS` | `B(·MALS` | `B(·MALS` |
| closing right after word | `SLAM)` | `)MALS` | `)MALS` | `)MALS` |
| closing after typed space | `SLAM·)` | `·)MALS` | `·)MALS` | `·)MALS` |
| opening after Enter | `SLAM↵(` | `MALS↵(` | `MALS↵(` | `MALS↵(` |
| closing after Enter | `SLAM↵)` | `MALS↵)` | `MALS↵)` | `MALS↵)` |
| consecutive openings | `SLAM·((` | `((·MALS` | `((·MALS` | `((·MALS` |
| consecutive closing keys | `SLAM·))` | `)·)MALS` | `)·)MALS` | `)·)MALS` |
| opening and closing together | `SLAM·()` | `)(·MALS` | `)(·MALS` | `)(·MALS` |
| opening, word, closing | `SLAM·(B)` | `)B(·MALS` | `)B(·MALS` | `)B(·MALS` |
| nested brackets | `SLAM·(B·(D))` | `))D(·B(·MALS` | `))D(·B(·MALS` | `))D(·B(·MALS` |
| Persian digits | `SLAM·(¹²)` | `)¹²(·MALS` | `)¹²(·MALS` | `)¹²(·MALS` |
| Latin digits | `SLAM·(⇄12⇄)` | `)12(·MALS` | `)12(·MALS` | `)12(·MALS` |
| comma after space, then a pair and a question mark | `SLAM·,(B)?` | `?)B(·,MALS` | `?)B(·,MALS` | `?)B(·,MALS` |
| opening from a popup after space | `SLAM·‹` | `(·MALS` | `(·MALS` | `(·MALS` |
| closing from a popup after a word | `SLAM·(B›` | `)B(·MALS` | `)B(·MALS` | `)B(·MALS` |
| English pair | `hi·(go)` | `hi·(go)` | `hi·(go)` | `hi·(go)` |
| Persian word in Latin-started field | `hi·⇄SLAM` | `hi·MALS` | `hi·MALS` | `hi·MALS` |
| Persian word in English parentheses | `hi·(⇄SLAM⇄)·go` | `hi·(MALS)·go` | `hi·(MALS)·go` | `hi·(MALS)·go` |
| English field after Enter, opening on English keys | `hi↵(` | `hi↵(` | `hi↵(` | `hi↵(` |
| English word in Persian parentheses | `SLAM·(⇄hi⇄)·B` | `B·)hi(·MALS` | `B·)hi(·MALS` | `B·)hi(·MALS` |
| Latin first word after opening on Persian keys | `(⇄hi⇄)` | `)hi(` | `)hi(` | `)hi(` |
| opening key closes an unfinished pair | `SLAM·(B(` | `)B(·MALS` | `)B(·MALS` | `)B(·MALS` |
| Backspace removes the auto-close | `SLAM·(B(⌫` | `B(·MALS` | `B(·MALS` | `B(·MALS` |
| opening again after Backspace opens | `SLAM·(B(⌫(` | `(B(·MALS` | `(B(·MALS` | `(B(·MALS` |
| space cancels auto-close | `SLAM·(B·(` | `(·B(·MALS` | `(·B(·MALS` | `(·B(·MALS` |
| an earlier unmatched closing does not cancel a later opening | `)·SLAM·(B(` | `)B(·MALS·)` | `(B(·MALS·)` | `)B(·MALS·)` |
| auto-close after moving off the last typed space | `SLAM·(B·D·←←←(` | `·D·)B(·MALS` | `·D·)B(·MALS` | `·D·)B(·MALS` |
| closing after moving off the last typed space | `SLAM·B·←←←)` | `·B·)MALS` | `·B·)MALS` | `·B·)MALS` |
| opening after space | `SLAM·(` | `)·MALS` | `)·MALS` | `)·MALS` |
| finished pair | `SLAM·(B)` | `(B)·MALS` | `(B)·MALS` | `(B)·MALS` |
| exception still closes | `SLAM·(B(` | `(B)·MALS` | `(B)·MALS` | `(B)·MALS` |
| undo still opens | `SLAM·(B(⌫(` | `)B)·MALS` | `)B)·MALS` | `)B)·MALS` |

## Sweep of 9 Dec 2026 (owner's reports A–D)

`MirzaParenthesesSweepTest` types every combination through the keyboard service and prints the keys, the stored
text, the caret and the screen order (line direction as Android decides it, and fixed RTL and LTR): the setting on and
off; text, multi-line, short message, web text, no-suggestions, address and e-mail fields; Persian and English keys;
before it nothing, «سلام», «hi», «سلام hi», «hi سلام»; no space, a typed space (fast and after 2 s), two spaces, a word
picked from the bar; the symbols-page key and the long-press popup; the swap of punctuation and space on and off.
It checks that the key adds one bracket at the caret, keeps a typed space before it, and draws the shape on its label
(setting on) or writes its meaning (setting off). On `b18c5376`: 600 of 1384 rows wrong, in three groups:

| Group | Example (keys → stored) | What the reader saw |
|---|---|---|
| closing key after a typed space, every field and key set | `سلام·)` → `سلام(·` | the bracket jumped in front of the space, against the word |
| English keys in a right-to-left line | `سلام` + English `)` → `سلام)` | an opening shape «(» from the closing key |
| Persian keys in a left-to-right line, Persian keys in an address or e-mail field after a Persian word | `hi·` + Persian `(` → `hi·)` | each key drew the other shape |

With the setting off (Persian or English keys), and on the English keys with it on, the closing key after a typed
space in a Persian line gave `سلام)·`: the shape «(» against the word, in front of the space. That is what report A
describes; whether the owner pressed that key is not known (hypothesis). The opening key after a typed
space stayed after the space in every row. After the change: 0 of 1384 wrong. Not checked on a phone.

Review of b4cc47af (9 Dec 2026): the sweep judged each bracket only as the line's last character, so it did not see
that the line rule broke brackets inside a stretch of the other direction («تابع print(x) را» stored `print)x(`; «ok
سلام (خوبی)» on the Persian keys drew each key's other shape). Now each row is judged with one more letter typed on
the same keys after the bracket (when the line already has a letter), and `MirzaParenthesesVisualTest` (`midLine…`)
types brackets in the middle of lines with text after them and checks the stored text and the screen order of the
whole line.
Review 2 (9 Dec 2026): the closing key is now judged at the line's end and with a letter of the line's script after
it (both); the opening key with a letter on the same keys after it, and also at the line's end when those keys write
the line's direction. Priors with an open bracket before a stretch of the other script («سلام (hi», «hi (سلام»,
«سلام (نسخه beta», «سلام (a) (b») are swept too. `ParenModel` states the rule by the drawn result (java.text.Bidi),
not by the keyboard's steps.
