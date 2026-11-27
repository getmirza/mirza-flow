# Code, shortcuts and math on the full keyboard (WP K1)

Owner, 27 Nov 2026 (6 Azar 1405): "writing math formulas, computer configs and shortcuts like Ctrl+C is hard on phone
keyboards" and «همه چیز را کامل کن». Spec rows پ۱۵–پ۱۹. Gboard, Samsung, SwiftKey and Hacker's Keyboard were behaviour
benchmarks only: no code, icon or design is taken from them.

## What the person gets

| Need | Where | What happens |
|---|---|---|
| Select, copy, cut, paste, undo, redo, move the cursor | «بیشتر» → «انتخاب» | The edit page, in the keys' frame (پ۱۵) |
| `{ } [ ] < > \| \ ~ ^` and the other signs of code, Tab, Esc, arrows | a symbols page → «کد» in the bar | The code page (پ۱۶) |
| Ctrl+C, Ctrl+Alt+Tab and other shortcuts | Ctrl and Alt on the code page | A real key event with the modifier held (پ۱۶) |
| A keyboard that does not "fix" code | the code page, or the switch «حالت کد در این برنامه» | Code mode (پ۱۷) |
| ² ³ √ π ≠ ≤ ≥ ± × ÷ ∞ ° | a long press | Math signs after the key's older choices (پ۱۸) |

## The edit page (پ۱۵)

- Buttons: select all, select word, copy, cut, paste, undo, redo, line start, line end, four arrows, «کیبرد».
- Select all, copy, cut and paste are the app's own menu actions (`InputConnection.performContextMenuAction`). The app
  decides what they do, so rich text and images keep working, and the keyboard reads nothing.
- Undo and redo are key events: Ctrl+Z and Ctrl+Shift+Z. Android has no undo call for a keyboard; an app that knows
  these keys undoes its own way.
- Select word reads at most 64 characters on each side of the cursor and selects the letters around it.
- The page takes the place of the keys below the top bar. The keyboard keeps its height (owner's rule).
- «انتخاب» used to open the engine's own small pop-up. That pop-up is not reachable from Mirza's bar any more.

## The code page (پ۱۶)

- A third symbols page with five rows, as tall as every other page. The page key («!#1») goes back to the first
  symbols page; «ABC» goes back to the letters. The two symbols pages are unchanged («1/2», «2/2»).
- Every key writes what it shows, also from the Persian letters: code is left to right, so no parenthesis is swapped
  and no hidden direction mark is written.
- Ctrl and Alt are one-shot: a tap arms one (the key shows «[Ctrl]»), a second tap disarms it, and the next key that a
  PC keyboard has uses it and clears it. They stay armed while the person changes the page, the language or shift, so
  "Ctrl, then «ABC», then c" sends Ctrl+C. Both can be armed together.
- The key event is the PC key of the character: `c` is KEYCODE_C; `{` is Shift+LEFT_BRACKET; a capital letter adds
  Shift. Meta state: `META_CTRL_ON`, `META_ALT_ON`, `META_SHIFT_ON` with their left-side bits.
- With the Persian letters shown, the key is the one of the standard Persian PC keyboard (ISIRI 9147): «ز» is C, «ر» is
  V, «ط» is X, «ظ» is Z, «ش» is A. A Persian PC keyboard sends the same.
- A character no PC key types (for example «€») clears the modifiers and is written as text.
- A new field starts with nothing armed.

## Code mode (پ۱۷)

On while the code page is open, or in an app where the person turned it on. Then:

1. No auto-correction and no suggestions: each key is written as it is.
2. No automatic half-space.
3. No space is moved or added beside a mark, and two spaces do not become a period.
4. The number row of the Persian letters shows and types Latin digits.
5. Nothing is learned (no word, no digit shape).
6. A parenthesis key writes what it shows.

Rules of the choice:

- The keyboard never turns code mode on by itself. In a terminal app (known by package name: Termux, JuiceSSH,
  ConnectBot, Termius and a few more, `MirzaCodeMode.TERMINAL_APPS`) the top bar offers «حالت کد در این برنامه» when
  the field opens. A tap turns it on; «✕» says no; the first key hides the offer until the next open.
- The choice (on, or no) is kept per app in `mirza_code_mode.txt` in the app's no-backup folder, for at most 200 apps.
  Only package names and a 0 or 1 are stored.
- On the code page the same switch is in the bar for every app, so the person can turn code mode on in an editor or
  off again in a terminal.
- A password field never gets code mode.

## Math (پ۱۸)

Long presses: «²» on 2, «³» on 3, «∞» on 8, «°» on 0 (Persian and Latin digits, on the letters and on the symbols
pages); «π» on the English p; «≠» on =, «≤» on <, «≥» on >, «±» on +, «×» on *, «√» and «÷» on /. Each key keeps the
choices it had, first. The signs are plain layout data: nothing runs on the key path for them.

## Screen reader (پ۱۹)

Every key of the code page and every button of the edit page has a Persian and an English name; Ctrl and Alt say
"on" while armed. Names were added for the signs of code and math.

## Speed

On every key: one compare of the key code and two flag reads. The work for Ctrl, Alt and the code page runs only on
those keys. Code mode makes typing lighter (no dictionary lookup).

## Seen on the emulator (27 Nov 2026, Android 15, debug build, Messages)

- «کد» is the last chip of the symbols bar; the code page has the letters' height; the key back to the letters says
  «اب» on Persian and «ABC» on English.
- `{ = }.` typed with spaces on the code page: the page stayed open and no space moved.
- Ctrl showed «[Ctrl]»; then «اب» and «ش» selected the whole text (Ctrl+A).
- The edit page: cut emptied the field, paste twice wrote the text twice, the arrows moved the cursor.
- The switch on the code page turned code mode on: «سلم» stayed «سلم», the number row showed and typed Latin digits.
- A long press on 2 showed «۲ @ ²»; on = it showed «≠».
- Not seen: a terminal app (none is installed on the emulator), Alt, the screen reader.

Screenshots (on uln, not in the repository): `/home/mahdi/wt/fk-k1-shots/`.

## Limits

- An app must handle key events with Ctrl or Alt. Most text fields know Ctrl+A, C, X, V, Z; terminal apps take all of
  them. An app that ignores them does nothing, and the keyboard cannot tell.
- The armed mark is on the Ctrl and Alt keys only. On the letters nothing shows that Ctrl is waiting.
- Persian letters outside the 26 letter keys of a PC keyboard («ک گ و ج چ» and others) have no key: with Ctrl armed
  they clear it and are written.
- The code page has no digit row (five rows are full). Digits are on the letters' number row, Latin in code mode.
- Terminal apps are known by package name only; a terminal the list does not name gets no offer (the switch on the
  code page still works there).
- The buttons of the edit page do not repeat while held. The arrows of the code page do.
- Long-press choices are not read by the screen reader yet (open follow-up of ا۵).
- Auto-capitalisation follows the field as before; code mode does not change it.
- Swipe typing is not changed by code mode.
