package app.getmirza.keyboard.full

/**
 * An independent model of the parentheses rule (keyboard/PARENTHESES.md), written from the rule and not from the app's
 * code: it must not call anything in `app.getmirza.keyboard.full` other than test helpers. The matrix compares the
 * keyboard's committed text with what this model says it should be.
 */
object ParenModel {
    const val RLM = '\u200F'
    const val LRM = '\u200E'

    /** A letter that has a direction of its own: Latin, or Arabic-script (Persian, Arabic). Digits and marks have none. */
    fun strong(c: Char): Boolean =
        c in 'a'..'z' || c in 'A'..'Z' || c in '\u0621'..'\u064A' || c in '\u0671'..'\u06D3' || c in '\u06FA'..'\u06FF'

    fun latinLetter(c: Char): Boolean = c in 'a'..'z' || c in 'A'..'Z'

    /** The direction of the line [before] ends in: its first letter with a direction (U+200F counts as right to left). */
    fun lineRtl(before: String): Boolean? {
        for (c in before.substringAfterLast('\n')) {
            if (c == RLM) return true
            if (c == LRM || latinLetter(c)) return false
            if (strong(c)) return true
        }
        return null
    }

    /** The direction of a letter: true right to left (U+200F too), false left to right, null for anything else. */
    private fun dir(c: Char): Boolean? = when {
        c == RLM -> true
        c == LRM || latinLetter(c) -> false
        strong(c) -> true
        else -> null
    }

    /**
     * Owner, 11 Dec 2026: each key writes its label. The one exception: on right-to-left keys in ordinary text (not the
     * code page, not a text key), the key «)» at the start of a line writes the opening bracket.
     * Owner, 12 Dec 2026 (alpha15 on his phone): on those keys the glyph drawn is the glyph on the key. After a right-to-left
     * letter (the nearest letter with a direction on the line) the bracket is drawn mirrored, so the key writes the other one.
     * Owner, 22 Dec 2026: the same on a line with no letter yet (nothing, or only brackets): the two keys differ there too,
     * and each bracket is drawn as its key once the line has its Persian letter.
     */
    fun written(
        shown: Char, before: String, rtlKeys: Boolean, textField: Boolean, address: Boolean = false,
        codePage: Boolean = false, textKey: Boolean = false,
    ): Char {
        val persianKeys = rtlKeys && textField && !address && !codePage && !textKey
        val near = before.substringAfterLast('\n').lastOrNull { dir(it) != null }?.let { dir(it) }
        if (persianKeys && (near == true || bare(before))) return if (shown == '(') ')' else if (shown == ')') '(' else shown
        val lineStart = before.isEmpty() || before.last() == '\n'
        val line = before.substringAfterLast('\n')
        val noneOpen = line.count { it == '(' } <= line.count { it == ')' }
        val afterWord = line.isNotEmpty() && !line.last().isDigit() && line.last() !in ":;=-" && !(line.length <= 3 && ' ' !in line)
        // Owner, 12 Dec 2026: after a space or a word it opens too when nothing is open on the line.
        val opens = lineStart || (noneOpen && (line.last() == ' ' || afterWord))
        return if (shown == ')' && opens && rtlKeys && textField && !address && !codePage && !textKey) '(' else shown
    }

    /**
     * The key a writer presses to write [meaning] («(» opening, «)» closing): on the Persian keys in ordinary text after a
     * right-to-left letter the bracket is drawn mirrored, so the key that shows the wanted glyph is the other one (owner,
     * 12 Dec 2026, glyph rule), and so it is on a line with no letter yet (owner, 22 Dec 2026); elsewhere the key that
     * shows [meaning].
     */
    fun keyFor(
        meaning: Char, before: String, rtlKeys: Boolean, textField: Boolean, address: Boolean = false,
        codePage: Boolean = false, textKey: Boolean = false,
    ): Char {
        val persianKeys = rtlKeys && textField && !address && !codePage && !textKey
        val near = before.substringAfterLast('\n').lastOrNull { dir(it) != null }?.let { dir(it) }
        return if (persianKeys && (near == true || bare(before))) (if (meaning == '(') ')' else '(') else meaning
    }

    /** The line [before] ends in holds nothing, or only parentheses. */
    private fun bare(before: String) = before.substringAfterLast('\n').all { it == '(' || it == ')' }

    private fun letter(rtl: Boolean) = if (rtl) "ب" else "x"

    /**
     * What the key writes in all: [written], and U+200F after it in a line laid out left to right (its first letter is
     * Latin) when the nearest letter before the cursor is right to left. Not in address fields, on the code page, for
     * text keys. Whether suggestions are on does not matter (release 1.1.1, review of alpha17, finding 2).
     */
    fun typedBy(
        shown: Char, before: String, rtlKeys: Boolean, textField: Boolean, address: Boolean = false,
        codePage: Boolean = false, textKey: Boolean = false,
    ): String {
        val plain = written(shown, before, rtlKeys, textField, address, codePage, textKey)
        if (!rtlKeys || !textField || address || codePage || textKey) return plain.toString()
        val line = before.substringAfterLast('\n')
        val near = line.lastOrNull { dir(it) != null }?.let { dir(it) }
        return if (near == true && lineRtl(before) == false) "$plain$RLM" else plain.toString()
    }

    /** The closing bracket at [at] in [text] is drawn «)», on the side of the bracket it closes, which is drawn «(». */
    private fun pairRight(text: String, at: Int): Boolean {
        if (drawn(text, at) != ')') return false
        var open = -1
        var closedAfter = 0
        for (i in at - 1 downTo 0) {
            if (text[i] != '(' && text[i] != ')') continue
            if (drawn(text, i) == ')') closedAfter++ else if (closedAfter > 0) closedAfter-- else { open = i; break }
        }
        val side = level(text, at) % 2
        if (open < 0) return side == (if (java.text.Bidi(text, java.text.Bidi.DIRECTION_DEFAULT_LEFT_TO_RIGHT).baseIsLeftToRight()) 0 else 1)
        return side == level(text, open) % 2
    }

    private fun level(text: String, at: Int) =
        java.text.Bidi(text, java.text.Bidi.DIRECTION_DEFAULT_LEFT_TO_RIGHT).getLevelAt(at)

    /** The shape drawn for the bracket at [at]: mirrored at an odd (right-to-left) level. */
    fun drawn(text: String, at: Int): Char {
        val c = text[at]
        return if (level(text, at) % 2 == 0) c else when (c) { '(' -> ')'; ')' -> '('; else -> c }
    }

    private fun sameLevelAsLetterBefore(text: String, at: Int): Boolean {
        val letter = (at - 1 downTo 0).firstOrNull { dir(text[it]) != null } ?: return true
        return level(text, at) == level(text, letter)
    }

    /** Where the cursor stands when the opening parenthesis key is pressed: the text before it. */
    enum class Place(val prefix: String) {
        EMPTY(""),
        AFTER_NEWLINE("سلام\n"),
        AFTER_PERSIAN_WORD("سلام"),
        AFTER_LATIN_WORD("hello"),
        AFTER_DIGIT("5"),
        AFTER_OPEN("("),
        AFTER_SPACE("سلام "),
        AFTER_CLOSE("(سلام)"),
    }

    /** What is typed between the two brackets. */
    enum class Word(val text: String) { PERSIAN("سلام"), LATIN("hello"), SWIPED("they") }

    /**
     * Rule 3: one U+200F before an opening parenthesis typed on right-to-left (Persian, Arabic) keys, in an ordinary
     * text field with suggestions, when no letter with a direction stands before it in its line and the next
     * character typed or swiped is a Latin letter. The code page writes code (left to right) and has no suggestions.
     */
    fun marked(prefix: String, rtlKeys: Boolean, ordinaryField: Boolean, onCodePage: Boolean, next: String): Boolean {
        if (!rtlKeys || !ordinaryField || onCodePage) return false
        if (next.isEmpty() || !latinLetter(next[0])) return false
        val line = prefix.substringAfterLast('\n')
        return line.none { strong(it) }
    }

    /**
     * The text after «(» + [word] + «)» typed at [prefix]. Returns the text and where the keyboard's own mark is (or -1).
     */
    fun typed(prefix: String, marked: Boolean, word: String, open: Char = '(', close: String = ")"): Pair<String, Int> =
        (prefix + (if (marked) RLM.toString() else "") + open + word + close) to (if (marked) prefix.length else -1)

    /**
     * One press of Backspace: one character, but a parenthesis the keyboard marked goes with its mark (rule 4), and a
     * closing bracket with the mark the keyboard wrote after it (review 3; every such trailing mark here is the keyboard's).
     */
    fun backspace(text: String, markAt: Int): Pair<String, Int> =
        if (markAt >= 0 && text.length == markAt + 2 && (text.endsWith("(") || text.endsWith(")")) && text[markAt] == RLM) text.dropLast(2) to -1
        else if (text.length >= 2 && (text.last() == RLM || text.last() == LRM) && text[text.length - 2] in "()") text.dropLast(2) to markAt
        else text.dropLast(1) to markAt
}
