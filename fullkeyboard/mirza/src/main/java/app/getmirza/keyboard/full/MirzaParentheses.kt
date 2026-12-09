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
    /** U+200E, the invisible left-to-right mark. */
    const val LRM = '\u200E'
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

    /** A character's own direction: true right to left (U+200F too), false left to right, null for a neutral or weak one. */
    private fun strongRtl(code: Int): Boolean? = when (Character.getDirectionality(code)) {
        Character.DIRECTIONALITY_LEFT_TO_RIGHT -> false
        Character.DIRECTIONALITY_RIGHT_TO_LEFT,
        Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> true
        else -> null
    }

    /**
     * Case 14 by the line (owner, 9 Dec 2026, reports B–D; two reviews of b4cc47af): whether the bracket key labelled
     * [shown] («(» or «)») writes the other bracket ([written]), so that it draws its label's shape where it lands.
     * [before] is the text before the cursor. Null when its line has no letter with a direction yet: the caller falls back.
     * - The nearest letter before the cursor has the line's direction (its first letter's): the line decides. A
     *   right-to-left line draws a bracket after such a letter mirrored.
     * - It has the other direction (an English stretch in a Persian line, a Persian stretch in an English line): what
     *   follows decides the shape. After the opening key comes its content, typed on the same keys, so the keys decide
     *   ([rtlKeys]): «تابع print(x) را» stays `print(x)`.
     * - The key must draw its label where it lands (review 2), by the bidirectional algorithm ([java.text.Bidi], paired
     *   brackets included): the closing key at the line's end and with a letter of the line's own script after it, the
     *   opening key with its content (on the same keys) after it. When the choice above does not and the other bracket
     *   does, the other bracket is written. When neither bracket draws the label the choice above stays (PARENTHESES.md).
     * - [Choice.mark] (review 3 of ae70ac73, with [marks]: ordinary text only): the closing key after a letter of the
     *   other direction must be right whatever comes next: at the line's end, before a letter of either script and after
     *   a full stop («Google سرویس (جیمیل) را», «سلام (hello) world», «. بله»). Right means it draws «)», it reads at the
     *   direction of the bracket it closes (so the two stay around their content), and that bracket still draws «(».
     *   When no bracket alone is right, a direction mark after it (U+200F or U+200E) keeps its direction whatever
     *   comes next. The bracket it closes: the nearest one before it that draws «(» and is not closed by one that
     *   draws «)»; with none, the line's own direction.
     */
    fun swapped(before: CharSequence, shown: Int, rtlKeys: Boolean): Boolean? = choice(before, shown, rtlKeys, marks = false)?.swapped

    /** What a bracket key writes: the other bracket when [swapped] ([written]), then [mark] (U+200F, U+200E or none). */
    class Choice(val swapped: Boolean, val mark: Char?)

    /** [swapped], with the mark of a closing bracket after a stretch of the other direction when [marks]. */
    fun choice(before: CharSequence, shown: Int, rtlKeys: Boolean, marks: Boolean): Choice? {
        var line: Boolean? = null
        var near: Boolean? = null
        var start = 0
        var end = before.length
        while (end > 0) {
            val code = Character.codePointBefore(before, end)
            if (Character.getDirectionality(code) == Character.DIRECTIONALITY_PARAGRAPH_SEPARATOR) { start = end; break }
            strongRtl(code)?.let { if (near == null) near = it; line = it }
            end -= Character.charCount(code)
        }
        val lineRtl = line ?: return null
        val nearRtl = near ?: lineRtl
        val chosen = if (nearRtl == lineRtl) lineRtl else rtlKeys
        val text = before.subSequence(start, before.length).toString()
        if (marks && shown == ')'.code && nearRtl != lineRtl) {
            val opener = openBracket(text)
            for (mark in listOf(null, RLM, LRM)) for (s in listOf(chosen, !chosen)) {
                if (closesRight(text, opener, written(shown, s).toChar() + (mark?.toString() ?: ""))) return Choice(s, mark)
            }
        }
        // What may follow the bracket: after the opening key its content, on the same keys (and the line's end when
        // the keys write the line's script); after the closing key the line's end and a letter of the line's script.
        val keysLetter = if (rtlKeys) "ب" else "x"
        val followers = when {
            shown == ')'.code -> listOf("", if (lineRtl) " ب" else " x")
            rtlKeys == lineRtl -> listOf("", keysLetter)
            else -> listOf(keysLetter)
        }
        return Choice(
            when {
                draws(text, shown, chosen, followers) -> chosen
                draws(text, shown, !chosen, followers) -> !chosen
                else -> chosen
            },
            null,
        )
    }

    /** What may follow a closing bracket: the line's end, a letter of either script, a full stop before either. */
    private val EVERYWHERE = listOf("", " ب", " x", ". ب", ". x")

    /**
     * [closing] (a bracket and maybe its mark) written after [line] is right before each of [EVERYWHERE]: it draws «)»,
     * at the direction of [opener] (the place of the bracket it closes, or -1: the line's direction), and [opener]
     * still draws «(».
     */
    private fun closesRight(line: String, opener: Int, closing: String): Boolean = EVERYWHERE.all { after ->
        val text = line + closing + after
        val bidi = java.text.Bidi(text, java.text.Bidi.DIRECTION_DEFAULT_LEFT_TO_RIGHT)
        val at = line.length
        val rtl = bidi.getLevelAt(at) % 2 == 1
        val wanted = if (opener >= 0) bidi.getLevelAt(opener) % 2 == 1 else !bidi.baseIsLeftToRight()
        shape(text[at], rtl) == ')' && rtl == wanted && (opener < 0 || shape(text[opener], bidi.getLevelAt(opener) % 2 == 1) == '(')
    }

    /** The shape a bracket [c] is drawn with: mirrored at a right-to-left level. */
    private fun shape(c: Char, rtl: Boolean): Char = if (!rtl) c else if (c == '(') ')' else if (c == ')') '(' else c

    /** The nearest bracket in [line] that draws «(» and is not closed by a later one that draws «)»; -1 when none. */
    private fun openBracket(line: String): Int {
        val bidi = java.text.Bidi(line, java.text.Bidi.DIRECTION_DEFAULT_LEFT_TO_RIGHT)
        var closed = 0
        for (i in line.indices.reversed()) {
            val c = line[i]
            if (c != '(' && c != ')') continue
            if (shape(c, bidi.getLevelAt(i) % 2 == 1) == ')') closed++
            else if (closed == 0) return i else closed--
        }
        return -1
    }

    /** The key labelled [shown], writing with [swapped] after [line], draws its label before each of [followers]. */
    private fun draws(line: String, shown: Int, swapped: Boolean, followers: List<String>): Boolean {
        val text = line + written(shown, swapped).toChar()
        return followers.all { after ->
            val all = text + after
            val mirrored = java.text.Bidi(all, java.text.Bidi.DIRECTION_DEFAULT_LEFT_TO_RIGHT).getLevelAt(line.length) % 2 == 1
            (all[line.length].code == shown) != mirrored
        }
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

    /** [text] of a text key with each parenthesis as its key would write it: «(» swapped by [opening], «)» by [closing]. */
    fun writtenText(text: CharSequence, opening: Boolean, closing: Boolean): CharSequence =
        if (text.none { it == '(' || it == ')' }) text
        else String(CharArray(text.length) { i -> written(text[i].code, if (text[i] == '(') opening else closing).toChar() })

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

    /** [before] ends with a closing bracket and the direction mark after it ([Choice.mark]): one backspace takes both. */
    fun endsWithClosingMark(before: CharSequence): Boolean =
        before.length >= 2 && (before[before.length - 1] == RLM || before[before.length - 1] == LRM) &&
            (before[before.length - 2] == '(' || before[before.length - 2] == ')')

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
