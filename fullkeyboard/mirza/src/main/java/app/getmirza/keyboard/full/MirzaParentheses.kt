package app.getmirza.keyboard.full

/**
 * Parentheses in Persian text (spec پ۱۴; the cases and the reasons are in keyboard/PARENTHESES.md). Plain Kotlin, so
 * JVM tests cover it (ParenthesesTest); the service calls it for a parenthesis key, for the first Latin letter after
 * an opening parenthesis and for a backspace in a field that holds a mark.
 */
object MirzaParentheses {
    /** U+200F, the invisible right-to-left mark. */
    const val RLM = '‏'
    /** How far before the cursor the start of the line is looked for. */
    const val LOOK_BEHIND = 64

    fun mirror(code: Int): Int = when (code) { '('.code -> ')'.code; ')'.code -> '('.code; else -> code }

    /**
     * The character a key that shows [code] writes. On right-to-left letters and their symbols pages a parenthesis key
     * writes the other parenthesis, because Persian text draws it mirrored: the shape on the key is the shape in the
     * text. A password, an address, an e-mail, a number or a code is not Persian text: there the key writes what it shows.
     */
    fun written(code: Int, rtlKeys: Boolean, kind: FieldKind): Int = if (rtlKeys && kind == FieldKind.TEXT) mirror(code) else code

    /**
     * [before] (the text before the cursor) ends with an opening parenthesis that has no letter before it in its
     * line. A Latin letter typed now would be the line's first letter and turn the whole line left to right in a
     * field that follows its first letter; the mark before the parenthesis keeps the line right to left. False when
     * the start of the line is farther back than [LOOK_BEHIND] (not known).
     */
    fun opensLine(before: CharSequence): Boolean {
        if (before.isEmpty() || before.last() != '(') return false
        for (i in before.length - 2 downTo 0) {
            val c = before[i]
            if (c == '\n') return true
            when (Character.getDirectionality(c)) {
                Character.DIRECTIONALITY_LEFT_TO_RIGHT,
                Character.DIRECTIONALITY_RIGHT_TO_LEFT,
                Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC,
                -> return false
            }
        }
        return before.length < LOOK_BEHIND
    }

    /** [before] ends with a mark and its opening parenthesis: one backspace takes both. */
    fun endsWithMarked(before: CharSequence): Boolean =
        before.length >= 2 && before[before.length - 1] == '(' && before[before.length - 2] == RLM

    /** A letter that is written left to right (Latin, Greek, Cyrillic). */
    fun isLeftToRightLetter(code: Int): Boolean =
        Character.isLetter(code) && Character.getDirectionality(code) == Character.DIRECTIONALITY_LEFT_TO_RIGHT
}
