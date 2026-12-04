# Parentheses in Persian and English text

Spec row پ۱۴ (owner, 27 Nov 2026: "Writing parentheses in Persian and English is a very bad experience in all
keyboards. Put tests, build the good output, and deliver it."). Code: `MirzaParentheses.kt` and the hooks in
`MirzaFullKeyboardService.kt` (`handleSeparator`, which no longer changes the key's character, `markOpenedLine`, `deleteMarkedParenthesis`, `parenOpenedReport`,
`filterGestureCandidates`). Tests:
`ParenthesesTest` (the rules and the reading table), `MirzaParenthesesTest` (the same cases typed through the real
keyboard), `MirzaParenthesesPathsTest` (every key, page and popup that types a bracket follows rule 1), helper
`BidiReading`. Rule 1 was changed by the owner on 3 Dec 2026 (case 12) and again on 4 Dec 2026 (case 13; the rule
now in force).

## Why parentheses go wrong

A text holds its characters in the order they were typed. The screen decides where each one is drawn (the Unicode
bidirectional algorithm, UAX #9). Two facts matter:

1. A parenthesis has no direction of its own. It takes the direction of the text around it, and inside Persian text
   it is drawn mirrored: the character «(» (U+0028, "opening") is drawn «)» and stands at the right.
2. The line itself has a direction. An ordinary Android field takes it from the first letter of the line. Some
   fields fix it left to right whatever is typed (many web forms, apps not made for Persian).

How the tests see it: `java.text.Bidi` (the same algorithm, with paired brackets, as Android 7 and later; the app's
minimum is Android 8) orders the text; `BidiReading.fromRight` gives the line as a Persian reader's eye meets it.
When the layout is right, that equals the sentence as it was meant.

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
  computer. The owner decided against it: each key writes what its label means.
- Not checked on a phone in this work package: Gboard's and Samsung's current behaviour, and whether either writes a
  direction mark. From the open-source keyboard, no mark is written. Case 6 goes wrong there for the same reason it
  went wrong here.

## The rule

1. **Each key writes what its label means, always** (owner, 4 Dec 2026, case 13; this replaces the 3 Dec rule "either
   key opens or closes by the text before it" and, before it, "the shape on the key is the shape in the text"). The
   key labelled «(» writes the opening parenthesis U+0028 and the key labelled «)» writes the closing one U+0029, on the
   Persian, Arabic and English letters, every symbols page, the code page and the phone pad, and by every road: a tap,
   the «۱۲۳» slide, a long press, a text key. Nothing guesses from the text before the cursor, and neither the keyboard
   nor the engine mirrors a parenthesis any more (the engine's old right-to-left swap, "Issue 146", is removed). In a
   right-to-left line the layout draws U+0028 as «)» to the right of the words it encloses: that is the Persian shape,
   and it is kept. `MirzaParenthesesPathsTest` checks every road after «سل » and inside an open bracket after «(سل».
   Why: the owner could not tell which character a key would write (case 13); one fixed character per key is
   predictable. The brackets «[ ] { } < >» were never mirrored by the engine; they already write what they show.
2. **Outside ordinary text the key writes what it shows.** Password, address, e-mail, phone, number, card and
   one-time-code fields hold no Persian sentence; nothing is swapped and no mark is ever written there.
3. **One mark, in one place.** When an opening parenthesis from the Persian keys is the first thing with a direction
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
   behind. The keyboard remembers the place of each mark it wrote, for the input session it wrote it in
   (`MirzaParentheses.OwnMarks`). A mark the person, a paste or the app wrote is never deleted with its
   parenthesis: it goes as an ordinary character, one press each.
5. No left-to-right mark (U+200E) is ever written.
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

Why this and not more: with paired brackets in the layout algorithm, every other case in the table is already right
without a mark, and a mark that is not needed is a stray character in what the person copies or sends. The mark of
rule 3 is the only one a test showed to be needed and mendable.

Cost on the key path: one flag check per key and per cursor report. The field is read once when a Latin letter
follows such a parenthesis (64 characters on Android 12+; the extracted text on Android 8–11, as the whole-word
backspace reads it), and once per backspace only while the field holds a mark the keyboard wrote in this session.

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

- **A field fixed left to right** (cases 9 and 10). A Latin word inside a Persian line is out of place there with or
  without parentheses («سلام Google خوبی» reads «خوبی Google سلام»), and a mark next to the parenthesis does not
  mend it (test `پ۱۴ persian text in a field fixed left to right…`). A mark after a lone line-end «)» would mend case
  10 there, but the keyboard cannot see which kind of field it is in, and in every other field that mark would be
  stray. Only the app can turn its line. The same holds for a Persian line that starts with «(» in such a field (emulator, 4 Dec, a Chrome
  `<textarea>`): «(سلام) خوب» is stored right but shown with «خوب» at the right.
- **A parenthesis and digits with no letter before them** on the Persian keys («(۰۲۱)» alone in an empty field): the
  line has no direction yet, so it is drawn left to right until a Persian letter is typed. Phone and number fields are not touched (rule 2).
- **While typing** in a field fixed left to right, an opening parenthesis after a Persian word sits at the far right
  until the next Persian letter is typed. It heals by itself.
- **A mark that stops being needed** (the Latin word is deleted and a Persian one typed in its place) stays; the line
  is right to left either way.
- **Brackets «[ ] { } < >» and «« »»** were never swapped on the Persian keys; like the parentheses since 4 Dec, each
  key writes what it shows.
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
