package app.getmirza.keyboard.full

/**
 * Parentheses in Persian text (spec پ۱۴; the cases and the reasons are in keyboard/PARENTHESES.md). Plain Kotlin, so
 * JVM tests cover it (ParenthesesTest); the service calls it for a parenthesis key, for the first Latin letter after
 * an opening parenthesis and for a backspace while the field holds a mark the keyboard wrote.
 */
object MirzaParentheses {
    /** U+200F, the invisible right-to-left mark. */
    const val RLM = '‏'
    /** How far before the cursor the start of the line is looked for. */
    const val LOOK_BEHIND = 64

    fun mirror(code: Int): Int = when (code) { '('.code -> ')'.code; ')'.code -> '('.code; else -> code }

    /**
     * The character a parenthesis key that shows [code] writes. On right-to-left letters and their symbols pages, in
     * Persian text, either key opens or closes by [before], the text before the cursor ([byContext]; owner, 3 Dec: he
     * presses the key that shows «(» first, as in English, and the shape rule gave «سلام) خوب(»). Without [before] (the
     * app does not give it) the key writes the shape it shows, as before. A password, an address, an e-mail, a number
     * or a code is not Persian text: there the key writes what it shows.
     */
    fun written(code: Int, rtlKeys: Boolean, kind: FieldKind, persianBefore: Boolean = false, before: CharSequence? = null): Int {
        val persianText = rtlKeys && (kind == FieldKind.TEXT ||
            // An address bar is mostly a search box (owner, 2 Dec: Chrome's address bar showed «سلام (خوبی)» reversed).
            // After a Persian word it holds Persian text; at the start of the line or after a Latin word it is an
            // address, and the key writes what it shows.
            kind == FieldKind.URL && persianBefore)
        return when {
            !persianText || (code != '('.code && code != ')'.code) -> code
            before == null -> mirror(code)
            else -> byContext(before)
        }
    }

    /**
     * Open or close, from [before] (the text before the cursor; its line is used). Owner, 3 Dec. Opens at the start of
     * the line and after an opening bracket (nesting). Closes while a parenthesis is still open on the line, also after
     * a space (a picked word leaves one; the engine then puts the bracket against the word). Otherwise opens after a
     * space and closes after anything else: a word («من)»), a list marker («الف)», «۱)»), a closing bracket.
     * The stored character is the logical one, so a right-to-left line draws it in the right shape.
     */
    fun byContext(before: CharSequence): Int {
        var start = before.length
        while (start > 0 && Character.getDirectionality(before[start - 1]) != Character.DIRECTIONALITY_PARAGRAPH_SEPARATOR) start--
        val line = before.subSequence(start, before.length)
        val last = line.lastOrNull { it != RLM } ?: return '('.code
        if (opens(last.code)) return '('.code
        if (line.count { it == '(' } > line.count { it == ')' }) return ')'.code
        return if (Character.isWhitespace(last) || Character.isSpaceChar(last)) '('.code else ')'.code
    }

    /**
     * The last letter with a direction before the cursor, in its line, is right to left (Persian, Arabic). False when
     * the line has none in [before] (its start, or only digits and marks).
     */
    fun persianBefore(before: CharSequence): Boolean {
        for (i in before.length - 1 downTo 0) {
            when (Character.getDirectionality(before[i])) {
                Character.DIRECTIONALITY_PARAGRAPH_SEPARATOR, Character.DIRECTIONALITY_LEFT_TO_RIGHT -> return false
                Character.DIRECTIONALITY_RIGHT_TO_LEFT, Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> return true
            }
        }
        return false
    }

    /**
     * An opening bracket or opening quote, by the character's own Unicode class (open punctuation, initial quote):
     * «( [ {», the guillemet U+00AB, the curly quotes, the Arabic ornate U+FD3F. Not by its drawn shape: the Persian
     * keys already store U+0028 for the parenthesis a Persian writer opens with ([written]). A word swiped right
     * after one is written against it, with no space.
     */
    fun opens(code: Int): Boolean = when (Character.getType(code).toByte()) {
        Character.START_PUNCTUATION, Character.INITIAL_QUOTE_PUNCTUATION -> true
        else -> false
    }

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
            when (Character.getDirectionality(c)) {
                // A paragraph end (\n, \r, U+0085, U+2029): the line starts here. U+2028 breaks the line, not the paragraph.
                Character.DIRECTIONALITY_PARAGRAPH_SEPARATOR -> return true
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

    /**
     * Where the keyboard itself wrote a mark, as places in the field, in one input session. A mark the person, a
     * paste or the app wrote is not here: a backspace deletes that one as an ordinary character. Another session of
     * the field (it opened again, or the app restarted the input) forgets them all: the text may have changed.
     */
    class OwnMarks {
        private val places = ArrayList<Int>()
        private var session = -1

        /** The keyboard may have a mark in the field of [session]: only then a backspace reads the field. */
        fun any(session: Int): Boolean = places.isNotEmpty() && session == this.session

        fun wrote(at: Int, session: Int) {
            if (session != this.session) places.clear()
            this.session = session
            if (places.size == KEPT) places.removeAt(0)
            places.add(at)
        }

        /** The mark at [at] is the keyboard's own; it is forgotten, because the caller deletes it. */
        fun take(at: Int, session: Int): Boolean {
            if (session != this.session) places.clear()
            return places.remove(at as Any)
        }

        private companion object { const val KEPT = 16 }
    }
}
