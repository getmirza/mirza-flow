package app.getmirza.keyboard.full

/**
 * Owner, 12 Dec 2026 (alpha15 on his phone): on the Persian keys the glyph drawn at the cursor is the glyph on the key.
 * After a right-to-left letter a bracket is drawn mirrored, so a writer who wants to open presses the key labelled «)»
 * there and the key labelled «(» to close, and so on a line with no letter yet (nothing, or only brackets; owner,
 * 22 Dec 2026); elsewhere the key that shows the bracket's own shape. Written from the rule,
 * not from the app's code, for the tests that type a pair by its meaning.
 */
object GlyphKeys {
    /** The nearest character with a direction before [cursor] on its line is right to left (U+200F too). */
    fun rtlBefore(text: String, cursor: Int = text.length): Boolean {
        for (i in cursor - 1 downTo 0) {
            when (Character.getDirectionality(text[i])) {
                Character.DIRECTIONALITY_PARAGRAPH_SEPARATOR -> return false
                Character.DIRECTIONALITY_LEFT_TO_RIGHT -> return false
                Character.DIRECTIONALITY_RIGHT_TO_LEFT, Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> return true
            }
        }
        return false
    }

    /** The label of the Persian key a writer presses to write [meaning] («(» opening, «)» closing) at [cursor]. */
    fun labelFor(meaning: Char, text: String, cursor: Int = text.length): Char =
        if (rtlBefore(text, cursor) || bare(text, cursor)) mirror(meaning) else meaning

    /** The line before [cursor] holds nothing, or only brackets. */
    private fun bare(text: String, cursor: Int): Boolean =
        text.substring(0, cursor).substringAfterLast('\n').all { it in PAIRS }

    private const val PAIRS = "()[]{}<>\u00AB\u00BB"

    /** The other bracket of [c]'s pair. */
    fun mirror(c: Char): Char = PAIRS.indexOf(c).let { if (it < 0) c else PAIRS[it xor 1] }
}
