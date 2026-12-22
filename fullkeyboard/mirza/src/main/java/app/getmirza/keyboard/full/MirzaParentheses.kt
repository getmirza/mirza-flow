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
    /** What stands before a smiley's mouth «)»: its eyes or its nose («:)», «;)», «=)», «:-)»). */
    private const val SMILEY_EYES = ":;=-"
    /** How far before the cursor the start of the line is looked for. */
    const val LOOK_BEHIND = 64

    /**
     * The brackets the rules cover (Ali and the owner, 11 Dec 2026: «علاوه بر پرانتز باید »« و ][ >< رو هم درست کنی»):
     * each opening one and, at the same place, its closing one.
     */
    private const val OPENING = "([{<\u00AB"
    private const val CLOSING = ")]}>\u00BB"

    fun isBracket(code: Int): Boolean = isOpening(code) || isClosing(code)
    fun isOpening(code: Int): Boolean = code in 0..0xFFFF && code.toChar() in OPENING
    fun isClosing(code: Int): Boolean = code in 0..0xFFFF && code.toChar() in CLOSING
    /**
     * A closing bracket that only ever closes: it joins the word before a space, and on the Persian keys it opens at
     * the start of a line. Not «>»: it is also "greater than", an arrow head and the Markdown quote mark.
     */
    fun onlyCloses(code: Int): Boolean = isClosing(code) && code != '>'.code
    /** The other bracket of [code]'s pair («(» for «)», «»» for «««); [code] itself when it is not a bracket. */
    fun mirrorOf(code: Int): Int = when {
        isOpening(code) -> CLOSING[OPENING.indexOf(code.toChar())].code
        isClosing(code) -> OPENING[CLOSING.indexOf(code.toChar())].code
        else -> code
    }

    /**
     * Owner, 22 Dec 2026: on a line with no letter yet (the start of a field, a new line, only brackets so far) both
     * keys of a pair wrote the opening bracket. There the Persian keys store the other bracket of the key's pair, as
     * after a Persian letter ([drawnRightToLeft]): once the line has its Persian letter each bracket is drawn as the
     * key that wrote it, and the two keys of a pair differ. Not «<» and «>» ([onlyCloses]: «>» at the start of a line
     * is the Markdown quote mark).
     */
    fun mirrorsOnBareLine(code: Int): Boolean = isBracket(code) && code != '<'.code && code != '>'.code

    /**
     * The line before the cursor ([before]) holds nothing or only brackets, or starts with a bracket and holds only
     * brackets and digits, so that the second bracket of «(۱)» still differs from the first. A number before any
     * bracket is not bare («۱)», a list marker). False when the start of the line is farther back than [LOOK_BEHIND]
     * (not known).
     */
    fun bareLine(before: CharSequence): Boolean {
        var from = before.length
        var digits = false
        while (from > 0 && Character.getDirectionality(before[from - 1]) != Character.DIRECTIONALITY_PARAGRAPH_SEPARATOR) {
            val c = before[from - 1]
            if (c.isDigit()) digits = true else if (!isBracket(c.code)) return false
            from--
        }
        if (digits && !isBracket(before[from].code)) return false
        return from > 0 || before.length < LOOK_BEHIND
    }

    /** The opening bracket of the closing bracket [closing]. */
    fun openingOf(closing: Int): Int = OPENING[CLOSING.indexOf(closing.toChar())].code

    /**
     * Owner, 11 Dec 2026 (test build alpha7: «این جا)» for an opening parenthesis): on the Persian keys the key «)»
     * looks like the Persian opening parenthesis. It opens, after a space or right after a word, unless a bracket of
     * its kind is still open on this line; then it closes (after a space it joins the word before the space).
     */
    fun opensAfterSpace(before: CharSequence, closing: Int): Boolean {
        var end = before.length
        while (end > 0 && (before[end - 1] == RLM || before[end - 1] == LRM)) end--
        val open = openingOf(closing).toChar()
        val close = closing.toChar()
        // A smiley's mouth goes on («:))», «:-)))»; review of alpha13: the second «)» was stored as an opening).
        var mouth = end
        while (mouth > 0 && before[mouth - 1] == close) mouth--
        if (mouth < end && mouth > 0 && before[mouth - 1] in SMILEY_EYES) return false
        // Right after a word the key opens too (owner, 12 Dec 2026, test build alpha9: «سلام» + the key «)» gave a closing
        // bracket). Not after a digit («1)», «۱)» of a list) nor a smiley's eyes («:)», «;)», «=)», «:-)»).
        if (end > 0) {
            val last = before[end - 1]
            if (Character.isDigit(last) || last in SMILEY_EYES) return false
            // A line that so far holds only brackets (no letter, digit or space; «(( » stays as typed): the key opens again, however many
            // are open already (owner, 21 Dec 2026: the same key twice must give two openings, «))» and not «()»).
            run {
                var from = end
                while (from > 0 && before[from - 1] != '\n' && before[from - 1] != '\r' && before[from - 1] != '\u0085' && before[from - 1] != '\u2029') from--
                if (end - from < LOOK_BEHIND && end > from && (from until end).all { isBracket(before[it].code) }) return true
            }
            // A list marker: a lone short word at the start of a line («الف)», «ب)», «a)»).
            var start = end
            while (start > 0 && before[start - 1] != '\n' && before[start - 1] != '\r' && before[start - 1] != '\u0085' && before[start - 1] != '\u2029') start--
            if (end - start <= 3 && (start until end).none { before[it] == ' ' }) return false
        }
        var unmatchedCloses = 0
        for (i in end - 1 downTo 0) {
            val c = before[i]
            if (c == '\n' || c == '\r' || c == '\u0085' || c == ' ') break
            if (c == close) unmatchedCloses++
            else if (c == open) { if (unmatchedCloses == 0) return false; unmatchedCloses-- }
        }
        return true
    }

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
     * The character a bracket key labelled [shown] («(» or «)») writes. With [swapped] (the Persian keys in ordinary
     * text; owner, 11 Dec 2026) it is the other one: a right-to-left line draws U+0029 as «(», so the shape on the key
     * is the shape on the screen, and the key drawn «)» opens. Nothing here reads the text before the cursor.
     */
    fun written(shown: Int, swapped: Boolean): Int = when {
        !swapped -> shown
        shown == '('.code -> ')'.code
        shown == ')'.code -> '('.code
        else -> shown
    }

    /**
     * Owner, 12 Dec 2026 (test build alpha15 on his phone, zoomed screenshots): a bracket typed now is drawn in a
     * right-to-left run, mirrored, when the nearest character with a direction before the cursor on its line is right
     * to left (a Persian or Arabic letter, or U+200F). Digits, spaces and punctuation are passed over. On the Persian
     * keys the key then stores the other bracket of its pair, so the glyph drawn is the glyph on the key.
     */
    fun drawnRightToLeft(before: CharSequence): Boolean {
        var end = before.length
        while (end > 0) {
            val code = Character.codePointBefore(before, end)
            if (Character.getDirectionality(code) == Character.DIRECTIONALITY_PARAGRAPH_SEPARATOR) return false
            strongRtl(code)?.let { return it }
            end -= Character.charCount(code)
        }
        return false
    }

    /** A bracket of [closing]'s kind is still open on the line before the cursor ([before]). */
    fun openOnLine(before: CharSequence, closing: Int): Boolean {
        val open = openingOf(closing).toChar()
        val close = closing.toChar()
        var unmatchedCloses = 0
        for (i in before.length - 1 downTo 0) {
            val c = before[i]
            if (Character.getDirectionality(c) == Character.DIRECTIONALITY_PARAGRAPH_SEPARATOR) break
            if (c == close) unmatchedCloses++
            else if (c == open) { if (unmatchedCloses == 0) return true; unmatchedCloses-- }
        }
        return false
    }

    /** A character's own direction: true right to left (U+200F too), false left to right, null for a neutral or weak one. */
    private fun strongRtl(code: Int): Boolean? = when (Character.getDirectionality(code)) {
        Character.DIRECTIONALITY_LEFT_TO_RIGHT -> false
        Character.DIRECTIONALITY_RIGHT_TO_LEFT,
        Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> true
        else -> null
    }

    /** What a bracket key writes after its bracket: [mark] (U+200F or none). [swapped] is always false now. */
    class Choice(val swapped: Boolean, val mark: Char?)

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
            isBracket(before[before.length - 2].code)

    /** [before] ends with a mark and its opening bracket: one backspace takes both. */
    fun endsWithMarked(before: CharSequence): Boolean =
        before.length >= 2 && isBracket(before[before.length - 1].code) && before[before.length - 2] == RLM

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
