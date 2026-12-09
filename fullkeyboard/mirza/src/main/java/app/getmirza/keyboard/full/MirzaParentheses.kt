package app.getmirza.keyboard.full

/**
 * Parentheses in Persian text (spec پ۱۴; the cases and the reasons are in keyboard/PARENTHESES.md). Plain Kotlin, so
 * JVM tests cover it (ParenthesesTest); the service calls it for the first Latin letter after an opening
 * parenthesis, for a word swiped after an opening bracket and for a backspace while the field holds a mark the
 * keyboard wrote. Which parenthesis a key writes follows the key's identity, never the text before the cursor
 * ([written]; owner, 7 Dec, case 14).
 */
object MirzaParentheses {
    /** U+200F, the invisible right-to-left mark. */
    const val RLM = '‏'
    /** How far before the cursor the start of the line is looked for. */
    const val LOOK_BEHIND = 64

    /**
     * An opening bracket or opening quote, by the character's own Unicode class (open punctuation, initial quote):
     * «( [ {», the guillemet U+00AB, the curly quotes, the Arabic ornate U+FD3F. Not by its drawn shape: the key
     * labelled «(» stores U+0028 on every keyboard (owner, 4 Dec), drawn «)» in a right-to-left line. A word swiped right
     * after one is written against it, with no space.
     */
    fun opens(code: Int): Boolean = when (Character.getType(code).toByte()) {
        Character.START_PUNCTUATION, Character.INITIAL_QUOTE_PUNCTUATION -> true
        else -> false
    }

    /**
     * The character a bracket key labelled [shown] («(» or «)») writes. With [swapped] (right-to-left keys in ordinary
     * text, the setting on; owner, 7 Dec, case 14) it is the other one: a right-to-left line draws U+0029 as «(», so
     * the shape on the key is the shape on the screen. Nothing here reads the text before the cursor.
     */
    fun written(shown: Int, swapped: Boolean): Int = when {
        !swapped -> shown
        shown == '('.code -> ')'.code
        shown == ')'.code -> '('.code
        else -> shown
    }

    /** The direction of the paragraph [before] ends in, by its first strong character; null when it has none. */
    fun paragraphIsRtl(before: CharSequence): Boolean? {
        var rtl: Boolean? = null
        var end = before.length
        while (end > 0) {
            val code = Character.codePointBefore(before, end)
            when (Character.getDirectionality(code)) {
                Character.DIRECTIONALITY_PARAGRAPH_SEPARATOR -> return rtl
                Character.DIRECTIONALITY_LEFT_TO_RIGHT -> rtl = false
                Character.DIRECTIONALITY_RIGHT_TO_LEFT,
                Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> rtl = true
            }
            end -= Character.charCount(code)
        }
        return rtl
    }

    /**
     * Case 14b (owner, 7 Dec): the opening key, pressed right after a word while a bracket opened earlier in the same
     * line is still open, writes the closing bracket (once). [before] is the text before the cursor; [opened] and
     * [closed] are the characters the opening and the closing key write now (they depend on [written]). A line starts
     * after a paragraph end. True only when the cursor is right after a letter, digit or mark (a space, a bracket or
     * any other sign after the word cancels it) and there is an unmatched [opened] in the line.
     */
    fun closesInstead(before: CharSequence, opened: Char, closed: Char): Boolean {
        if (before.isEmpty()) return false
        val last = before.last()
        if (!(Character.isLetterOrDigit(last) || Character.getType(last).toByte() == Character.NON_SPACING_MARK)) return false
        var pendingClosings = 0
        for (i in before.length - 1 downTo 0) {
            val c = before[i]
            if (Character.getDirectionality(c) == Character.DIRECTIONALITY_PARAGRAPH_SEPARATOR) break
            if (c == closed) pendingClosings++
            if (c == opened) {
                if (pendingClosings == 0) return true
                pendingClosings--
            }
        }
        return false
    }

    /** [text] of a text key with each parenthesis swapped (the same rule, [written], for the brackets in it). */
    fun writtenText(text: CharSequence): CharSequence =
        if (text.none { it == '(' || it == ')' }) text
        else String(CharArray(text.length) { i -> written(text[i].code, true).toChar() })

    /**
     * [before] (the text before the cursor) ends with an opening parenthesis that has no letter before it in its
     * line. A Latin letter typed now would be the line's first letter and turn the whole line left to right in a
     * field that follows its first letter; the mark before the parenthesis keeps the line right to left. False when
     * the start of the line is farther back than [LOOK_BEHIND] (not known).
     */
    fun opensLine(before: CharSequence, written: Char = '('): Boolean {
        if (before.isEmpty() || before.last() != written) return false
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
        before.length >= 2 && (before[before.length - 1] == '(' || before[before.length - 1] == ')') && before[before.length - 2] == RLM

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
