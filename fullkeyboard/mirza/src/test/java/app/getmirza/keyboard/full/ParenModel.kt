package app.getmirza.keyboard.full

/**
 * An independent model of the parentheses rule (keyboard/PARENTHESES.md), written from the rule and not from the app's
 * code: it must not call anything in `app.getmirza.keyboard.full` other than test helpers. The matrix compares the
 * keyboard's committed text with what this model says it should be.
 */
object ParenModel {
    const val RLM = '\u200F'

    /** A letter that has a direction of its own: Latin, or Arabic-script (Persian, Arabic). Digits and marks have none. */
    fun strong(c: Char): Boolean =
        c in 'a'..'z' || c in 'A'..'Z' || c in '\u0621'..'\u064A' || c in '\u0671'..'\u06D3' || c in '\u06FA'..'\u06FF'

    fun latinLetter(c: Char): Boolean = c in 'a'..'z' || c in 'A'..'Z'

    /** The direction of the line [before] ends in: its first letter with a direction (U+200F counts as right to left). */
    fun lineRtl(before: String): Boolean? {
        for (c in before.substringAfterLast('\n')) {
            if (c == RLM) return true
            if (latinLetter(c)) return false
            if (strong(c)) return true
        }
        return null
    }

    /** The direction of a letter: true right to left (U+200F too), false left to right, null for anything else. */
    private fun dir(c: Char): Boolean? = when {
        c == RLM -> true
        latinLetter(c) -> false
        strong(c) -> true
        else -> null
    }

    /**
     * Case 14 by the line (owner, 7 Dec 2026; by the line since 9 Dec, reports B–D; two reviews of b4cc47af): the
     * character the key that shows [shown] («(» or «)») writes, with [before] the text before the cursor. Stated by what
     * the reader sees, through java.text.Bidi (paired brackets included), not by the keyboard's steps (review 2,
     * finding 4): of U+0028 and U+0029, the one that draws the key's label
     * - for the opening key, with a letter typed on the same keys after it (its content);
     * - for the closing key, at the line's end and with a letter of the line's own script after it.
     * When both draw it, the one that stays at the level of the letter before it (it belongs to that stretch,
     * «تابع print(x) را»); when neither does, what the keys in use write in a right-to-left or left-to-right line.
     * With no letter with a direction in the line yet, an ordinary text field ([textField]) follows the keys in use and
     * an [address] or e-mail field stays left to right. The code page does not read the line: it follows the keys.
     * Password, phone, number and code fields, and the setting off: what the key shows.
     */
    fun written(
        shown: Char, before: String, rtlKeys: Boolean, textField: Boolean, address: Boolean = false,
        settingOn: Boolean = true, codePage: Boolean = false,
    ): Char {
        if (!settingOn || !(textField || address)) return shown
        val other = when (shown) { '(' -> ')'; ')' -> '('; else -> return shown }
        val keys = rtlKeys && !address
        val line = before.substringAfterLast('\n')
        val lineRtl = if (codePage) null else lineRtl(before)
        if (lineRtl == null) return if (keys) other else shown
        val at = line.length
        val after = if (shown == '(') listOf(letter(rtlKeys)) else listOf("", " " + letter(lineRtl))
        val fits = listOf(shown, other).filter { c -> after.all { drawn(line + c + it, at) == shown } }
        return when (fits.size) {
            1 -> fits[0]
            2 -> fits.firstOrNull { c -> sameLevelAsLetterBefore(line + c + after.last(), at) } ?: fits[0]
            else -> if (rtlKeys) other else shown
        }
    }

    private fun letter(rtl: Boolean) = if (rtl) "ب" else "x"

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
    fun typed(prefix: String, marked: Boolean, word: String, open: Char = '(', close: Char = ')'): Pair<String, Int> =
        (prefix + (if (marked) RLM.toString() else "") + open + word + close) to (if (marked) prefix.length else -1)

    /** One press of Backspace: one character, but a parenthesis the keyboard marked goes with its mark (rule 4). */
    fun backspace(text: String, markAt: Int): Pair<String, Int> =
        if (markAt >= 0 && text.length == markAt + 2 && (text.endsWith("(") || text.endsWith(")")) && text[markAt] == RLM) text.dropLast(2) to -1
        else text.dropLast(1) to markAt
}
