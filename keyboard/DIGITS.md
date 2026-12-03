# Digits of the full keyboard: which shape, and what happens when it is wrong

Spec rows ع۱–ع۵ (work package B1+B2, wave 2b reviews D-2 and R10). Code: `FieldContext.wantedShape`
(`fullkeyboard/mirza/src/main/java/app/getmirza/keyboard/full/FieldContext.kt`). Tests: `FieldContextTest`,
`MirzaDigitFieldTest`, `MirzaDigitSafetyTest`.

## The setting «عدد روی حروف» (owner, 29 Nov; spec ع۶)

Persian (the default): the Persian letters show Persian digits, and the Persian symbols page shows English digits
first (Persian on its page 2). English: the letters show English digits, the symbols page Persian first. Automatic:
the precedence below decides (the behaviour before 29 Nov), the symbols page Persian first. With Persian or English
only steps 1 to 3 below still apply before the choice: password, the field's declared kind, a number being typed.
Code: `MirzaLetterDigits` (`MirzaKeysSettings.kt`), `KeyboardSwitcher.sMirzaSymbolsLatinDigits`. Test: `MirzaDigitChoiceTest`.

## Precedence (the first that applies decides)

1. Password field: the layout's own digits; no conversion of any kind.
2. The field's declared kind: phone, number, date/time, URL, email, `IME_FLAG_FORCE_ASCII`, or a text field whose
   short hint names a one-time code, card, phone or amount field (whole words) → Latin.
3. A number being typed goes on in its shape (the digit before the cursor, or a digit and one mark).
4. The shape this app learned (two numbers in a row started with the long press; ordinary text fields only).
5. The script of the last letter before the cursor: Latin → Latin, Persian or Arabic → Persian.
6. The field's hint locale (Persian-script languages → Persian, others → Latin).
7. A form-like field (single line, plain text, IME action next / done / go / previous) → Latin.
8. The layout's own digits (Persian keys: Persian).

The long press on a number key always gives the other shape.

## Failure direction of each default

| Field | Default | If wrong |
|---|---|---|
| Declared phone / number / date-time | phone or number pad, Latin | none for digits; letters need the layout key (as before) |
| Password | layout's own digits, no conversion | none |
| URL, email, `IME_FLAG_FORCE_ASCII` | Latin | Persian digits need the long press |
| Text field with a whole-word code / card / phone / amount name | Latin on letter keys | Persian digits need the long press |
| Form-like field, nothing typed yet | Latin | a Persian title gets Latin digits until a Persian letter is typed, or the long press |
| Chat, multi-line or search field, no hint | follows the text before the cursor, else Persian | a form not recognised as one gets Persian digits; the long press gives Latin |
| Hint with a bare «کد» / «کارت» / code / card in a text field | ordinary text | a real code field shows Persian digits; the long press gives Latin |

## A form field can start in Persian when

- its app does not mark it as a form (no next / done / go / previous action, or it is multi-line);
- the person taught this app Persian digits (step 4);
- a Persian letter is before the cursor in the same field (step 5);
- the field says its language is Persian (step 6);
- a Persian number is being continued (step 3).

Text fields are never switched to the phone pad: `ime/app/src/main/res/xml/simple_phone.xml` has no key back to
letters, so a field recognised wrongly would leave the person without letters.
