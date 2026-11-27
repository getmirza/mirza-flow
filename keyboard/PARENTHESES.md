# Parentheses in Persian and English text

Spec row پ۱۴ (owner, 27 Nov 2026: "Writing parentheses in Persian and English is a very bad experience in all
keyboards. Put tests, build the good output, and deliver it."). Code: `MirzaParentheses.kt` and three hooks in
`MirzaFullKeyboardService.kt` (`handleSeparator`, `markOpenedLine`, `deleteMarkedParenthesis`). Tests:
`ParenthesesTest` (the rules and the reading table), `MirzaParenthesesTest` (the same cases typed through the real
keyboard), helper `BidiReading`.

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
| 1 | Key shapes on the Persian symbols page | text | the key that shows «(» puts the shape «(» into Persian text | right (the engine already writes the other character on right-to-left letters) | right, now guarded by a test |
| 2 | Same keys in a password, address or e-mail field on Persian letters | password, URL, e-mail | the key writes what it shows | **wrong**: «(hello)» was written as «)hello(», so a password with a parenthesis got the other character | right |
| 3 | «سلام (hello) خوبی» | first letter decides / right to left | as written | right | right |
| 4 | «سال (۲۰۰ من)», «سلام (خوبی)», a line that ends with «)» | all three kinds | as written | right | right |
| 5 | «من)» (a lone closing parenthesis) | first letter decides / right to left | curves toward the word | right | right |
| 6 | «(hello) سلام» (a Persian line that starts with a Latin word in parentheses) | first letter decides | Latin word at the right, then «سلام» | **wrong**: the line turned left to right; the reader met «سلام» first and the Latin word last | right, with one mark before the parenthesis |
| 7 | "hello (سلام) they" on the English keys | first letter decides / left to right | as written | right | right |
| 8 | Backspace over «()» | text | one parenthesis per press | right | right; a parenthesis with a mark goes with its mark in one press |
| 9 | «سلام (Google) خوبی» | fixed left to right | as written | wrong: read from the right it is «خوبی (Google) سلام» | **not mended** (see limits) |
| 10 | «الف)» | fixed left to right | «)» after the word | wrong: «)» lands at the far right | **not mended** (see limits) |

So the owner's "very bad experience" has three real causes here: case 2 (a bug of ours), case 6 (every keyboard), and
cases 9–10 (the app's field, every keyboard).

## What the other keyboards do (behaviour only)

- Android's open-source keyboard, which Gboard grew from, has for Persian and Arabic: the key that shows «(» writes
  «)» and the key that shows «)» writes «(» (public resource `values-fa/donottranslate-more-keys.xml`:
  `keyspec_left_parenthesis` = `(|)`). The key order stays «(» then «)». The same holds there for «[ ]», «{ }» and «< >».
  This is the rule our engine already had, and the Persian standard layout (ISIRI 9147) does the same on a computer.
- Not checked on a phone in this work package: Gboard's and Samsung's current behaviour, and whether either writes a
  direction mark. From the open-source keyboard, no mark is written. Case 6 goes wrong there for the same reason it
  went wrong here.

## The rule

1. **The shape on the key is the shape in the text.** On Persian (and Arabic) letters and their symbols pages, in an
   ordinary text field, a parenthesis key writes the other parenthesis character. The writer picks by the eye: in
   Persian the opening parenthesis is the one drawn «)», at the right.
2. **Outside ordinary text the key writes what it shows.** Password, address, e-mail, phone, number, card and
   one-time-code fields hold no Persian sentence; nothing is swapped and no mark is ever written there.
3. **One mark, in one place.** When an opening parenthesis from the Persian keys is the first thing with a direction
   in its line, and the next character is a Latin letter (typed or swiped), a right-to-left mark (U+200F) is written
   before that parenthesis. Without it the Latin letter is the line's first letter and the whole line turns left to
   right. Nothing is written when a Persian letter follows, when a letter stands before the parenthesis in the line,
   or when the parenthesis came from the English keys.
4. **Backspace takes the mark with its parenthesis** in one press, so no invisible character is left behind. A mark
   written before the keyboard closed is known again from the text the app hands over when the field opens.
5. No left-to-right mark (U+200E) is ever written.

Why this and not more: with paired brackets in the layout algorithm, every other case in the table is already right
without a mark, and a mark that is not needed is a stray character in what the person copies or sends. The mark of
rule 3 is the only one a test showed to be needed and mendable.

Cost on the key path: one flag check per key. The field is read once when a Latin letter follows such a parenthesis,
and once per backspace only in a field that holds a mark.

## Limits (not done, and why)

- **A field fixed left to right** (cases 9 and 10). A Latin word inside a Persian line is out of place there with or
  without parentheses («سلام Google خوبی» reads «خوبی Google سلام»), and a mark next to the parenthesis does not
  mend it (test `پ۱۴ persian text in a field fixed left to right…`). A mark after a lone line-end «)» would mend case
  10 there, but the keyboard cannot see which kind of field it is in, and in every other field that mark would be
  stray. Only the app can turn its line.
- **A parenthesis and digits with no letter before them** on the Persian keys («(۰۲۱)» alone in an empty field): the
  line has no direction yet, so the two shapes show the other way round until a Persian letter is typed. The open
  keyboard above has the same. Phone and number fields are not touched (rule 2).
- **While typing** in a field fixed left to right, an opening parenthesis after a Persian word sits at the far right
  until the next Persian letter is typed. It heals by itself.
- **A mark that stops being needed** (the Latin word is deleted and a Persian one typed in its place) stays; the line
  is right to left either way.
- **Brackets «[ ] { } < >» and «« »»** are not part of this change. The engine does not mirror them on the Persian keys.
- The mark of rule 3 for an Arabic line follows the same rule (the engine's swap is for every right-to-left layout).
- Checked with the layout algorithm in unit tests, not on the emulator screen.
