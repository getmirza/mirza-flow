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
    fun choice(
        before: CharSequence, shown: Int, rtlKeys: Boolean, marks: Boolean, ltrBox: Boolean = false, after: CharSequence = "",
    ): Choice? {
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
        // Owner, 10 Dec 2026 (report B): a web page's multi-line box may draw a line left to right whatever its first letter
        // (no `dir`), or by its first letter (`dir=auto`); the keyboard cannot see which. In a right-to-left line there, the
        // bracket must be right under both (rule 3's marks allowed, so never in an address, e-mail or no-suggestion field).
        // After a stretch of the other script (a Latin word in a Persian line) no bracket keeps its pair around the word in
        // a line drawn left to right («Limits»): there the first letter's layout decides, as in any field.
        val flags = if (ltrBox && lineRtl && marks && nearRtl == lineRtl) BOTH_LAYOUTS else FIRST_LETTER_LAYOUT
        // Owner, 10 Dec 2026 (report B, seen in a copy of T3 Code's composer, a native field laid out by its first letter):
        // in a line that starts with a Latin word or chip («@AGENTS.md سلام»), the Persian opening key after a Persian word
        // must draw its shape at once, at the line's end, not only once its content is typed: U+200F after it does that
        // (rule 3's fields only). The English keys after a Latin word in a Persian line keep their bare bracket
        // («تابع print(x) را», review of b4cc47af): there the shape is right once the content is typed.
        val opensMixed = marks && shown == '('.code && rtlKeys && nearRtl && !lineRtl
        if (marks && shown == ')'.code && nearRtl != lineRtl) {
            val opener = openBracket(text)
            for (mark in listOf(null, RLM, LRM)) for (s in listOf(chosen, !chosen)) {
                if (closesRight(text, opener, written(shown, s).toChar() + (mark?.toString() ?: ""), lineRtl)) return Choice(s, mark)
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
        // Re-review of a357e345: the rest of the line after the cursor, when known, follows the opening bracket and its content.
        val rest = after.toString().let { a -> a.indexOfFirst { Character.getDirectionality(it) == Character.DIRECTIONALITY_PARAGRAPH_SEPARATOR }.let { if (it < 0) a else a.substring(0, it) } }
        val opening = { base: List<String> -> if (rest.isEmpty()) base else base.map { it + rest } }
        if (opensMixed) {
            // The bracket belongs to the Persian content the same keys type next: the letters' choice, bare or with U+200F.
            for (mark in listOf(null, RLM)) {
                if (draws(text, shown, chosen, opening(listOf("", keysLetter)), flags, mark)) return Choice(chosen, mark)
            }
        }
        if (flags.size > 1) {
            // Report B: a bare bracket right under both layouts, else one with a mark after it (one Backspace takes both).
            val next = if (shown == '('.code) opening(followers) else followers
            for (mark in listOf(null, RLM, LRM)) for (s in listOf(chosen, !chosen)) {
                if (draws(text, shown, s, next, flags, mark)) return Choice(s, mark)
            }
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

    /** How a field lays a line out: by its first letter (Android's default, `dir=auto`), or left to right whatever it holds. */
    private val FIRST_LETTER_LAYOUT = listOf(java.text.Bidi.DIRECTION_DEFAULT_LEFT_TO_RIGHT)
    private val BOTH_LAYOUTS = listOf(java.text.Bidi.DIRECTION_DEFAULT_LEFT_TO_RIGHT, java.text.Bidi.DIRECTION_LEFT_TO_RIGHT)

    /**
     * Owner, 10 Dec 2026 (report B; review of 18a7f8cb): a web page's multi-line text box (a `textarea` or a
     * `contenteditable`), where a line may be drawn left to right whatever its first letter. Chromium gives every web
     * field the variation WEB_EDIT_TEXT and adds MULTI_LINE for these two (`ImeUtils.computeEditorInfo`), in Chrome and in
     * the Android System WebView alike, whatever the app. A one-line web field and a native field are not such boxes.
     * Firefox (GeckoView) was not checked.
     */
    /**
     * The rule by meaning (owner, 10 Dec 2026: «پرانتز در زبان‌های راست به چپ با چپ به راست فرق دارد»): the opening key
     * writes U+0028 and the phone mirrors it in right-to-left text. At the end of a line drawn left to right (a line
     * that starts with a Latin word or link, or a web page's box, [ltrBox]) the bare bracket after a Persian word is
     * drawn unmirrored, «(» against that word, until the next Persian letter (owner, 7 Dec: «بعد از اسپیس پرانتز باز
     * میذارم پرانتز بسته می‌اندازه»). True when U+200F after it is needed: the nearest letter before the cursor is right to
     * left, the line may be drawn left to right, and no right-to-left letter follows on the line ([after]).
     */
    fun opensNeedsMark(before: CharSequence, after: CharSequence, ltrBox: Boolean): Boolean {
        var line: Boolean? = null
        var near: Boolean? = null
        var end = before.length
        while (end > 0) {
            val code = Character.codePointBefore(before, end)
            if (Character.getDirectionality(code) == Character.DIRECTIONALITY_PARAGRAPH_SEPARATOR) break
            strongRtl(code)?.let { if (near == null) near = it; line = it }
            end -= Character.charCount(code)
        }
        if (near != true || (line != false && !ltrBox)) return false
        for (ch in after) {
            if (Character.getDirectionality(ch) == Character.DIRECTIONALITY_PARAGRAPH_SEPARATOR) break
            if (strongRtl(ch.code) == true) return false
        }
        return true
    }

    fun mayDrawLeftToRight(inputType: Int): Boolean =
        inputType and android.text.InputType.TYPE_MASK_CLASS == android.text.InputType.TYPE_CLASS_TEXT &&
            inputType and android.text.InputType.TYPE_MASK_VARIATION == android.text.InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT &&
            inputType and android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0

    /** What may follow a closing bracket: the line's end, a letter of either script, a full stop before either. */
    private val EVERYWHERE = listOf("", " ب", " x", ". ب", ". x")

    /**
     * [closing] (a bracket and maybe its mark) written after [line] is right before each of [EVERYWHERE]: it draws «)»,
     * at the direction of [opener] (the place of the bracket it closes, or -1: the line's direction), and [opener]
     * still draws «(».
     */
    private fun closesRight(line: String, opener: Int, closing: String, lineRtl: Boolean): Boolean =
        EVERYWHERE.all { after ->
            val text = line + closing + after
            val bidi = java.text.Bidi(text, java.text.Bidi.DIRECTION_DEFAULT_LEFT_TO_RIGHT)
            val at = line.length
            val rtl = bidi.getLevelAt(at) % 2 == 1
            // With no bracket to close, the line's own direction: its first letter's (the layout by the first letter).
            val wanted = if (opener >= 0) bidi.getLevelAt(opener) % 2 == 1 else lineRtl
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
    private fun draws(
        line: String, shown: Int, swapped: Boolean, followers: List<String>,
        flags: List<Int> = FIRST_LETTER_LAYOUT, mark: Char? = null,
    ): Boolean {
        val text = line + written(shown, swapped).toChar() + (mark?.toString() ?: "")
        return flags.all { flag ->
            followers.all { after ->
                val all = text + after
                val mirrored = java.text.Bidi(all, flag).getLevelAt(line.length) % 2 == 1
                (all[line.length].code == shown) != mirrored
            }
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
        var start = before.length
        while (start > 0 && Character.getDirectionality(before[start - 1]) != Character.DIRECTIONALITY_PARAGRAPH_SEPARATOR) start--
        val line = before.subSequence(start, before.length).toString()
        val latinPair = latinPairs(line)
        var pendingClosings = 0
        for (i in line.length - 1 downTo 0) {
            val c = line[i]
            if (latinPair[i]) continue
            if (c == closed) pendingClosings++
            if (c == opened && !opensNothing(line, i)) {
                if (pendingClosings == 0) return true
                pendingClosings--
            }
        }
        return false
    }

    /**
     * Owner, 10 Dec 2026 (fix 2): the brackets of a pair «(…)» in the order of English text with no right-to-left letter
     * inside («f(x)», «(see this)», «(12)»): typed on the English keys in a Latin stretch, or written so by the app. In a
     * right-to-left line the Persian keys write the pair as «)…(», so such a pair never holds a Persian bracket.
     */
    private fun latinPairs(line: String): BooleanArray {
        val out = BooleanArray(line.length)
        var open = -1
        for (i in line.indices) {
            when (line[i]) {
                '(' -> open = i
                ')' -> if (open >= 0) {
                    if ((open + 1 until i).none { strongRtl(line[it].code) == true }) { out[open] = true; out[i] = true }
                    open = -1
                }
            }
        }
        return out
    }

    /**
     * Owner, 10 Dec 2026 (fix 2): the bracket at [i] of [line] looks like an opening one but opens nothing: U+0029 right
     * after the number of a list item («1) », «۱)», see [listNumber]) or a smiley's eyes («:)», «;-)»), or a bracket right after a Latin letter that is not
     * followed by a right-to-left letter or mark (in a Latin stretch, «f(x», «a) b»). A Persian sentence's bracket after a
     * Latin word starts its content right after it («hello)سلام»).
     */
    private fun opensNothing(line: String, i: Int): Boolean {
        val c = line[i]
        val prev = if (i > 0) line[i - 1] else null
        if (c == ')' && prev != null) {
            if (Character.isDigit(prev) && listNumber(line, i)) return true
            if (prev in SMILEY_EYES) return true
            if (prev == '-' && i > 1 && line[i - 2] in SMILEY_EYES) return true
        }
        // Attached to a Latin letter («f(x», «a) b»); a bracket after a space opens what follows it («(a) (b»).
        val afterLatin = prev != null && Character.isLetter(prev) && strongRtl(prev.code) == false
        val next = if (i + 1 < line.length) strongRtl(line[i + 1].code) else null
        return afterLatin && next != true
    }

    private const val SMILEY_EYES = ":;="

    /**
     * The digits before the bracket at [i] number a list item («1) سلام», «۲)»): they start the line or follow a space, and
     * the bracket ends the line or a space follows it. «در ۱۴۰۳(شمسی» opens a bracket (review of 18a7f8cb).
     */
    private fun listNumber(line: String, i: Int): Boolean {
        var start = i
        while (start > 0 && Character.isDigit(line[start - 1])) start--
        val before = start == 0 || line[start - 1].isWhitespace()
        val after = i + 1 == line.length || line[i + 1].isWhitespace()
        return before && after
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
