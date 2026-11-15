package app.getmirza.qalam

/**
 * How the keyboard's delete key behaves while it is held (owner, 15 Nov: like a professional keyboard).
 * The first press deletes one character at once. After the hold delay: characters at a steady pace that speeds up,
 * and once [CHAR_LIMIT] characters are gone, word by word. [next] gives the next step each time the repeat timer fires.
 */
class DeleteHold {
    enum class Unit { CHAR, WORD }
    data class Step(val unit: Unit, val delayMs: Long)

    private var chars = 0
    private var words = 0

    fun next(): Step {
        if (chars < CHAR_LIMIT) {
            chars++
            return Step(Unit.CHAR, if (chars <= SLOW_CHARS) SLOW_MS else FAST_MS)
        }
        words++
        return Step(Unit.WORD, if (words <= SLOW_WORDS) WORD_MS else FAST_WORD_MS)
    }

    companion object {
        const val FIRST_REPEAT_MS = 400L
        const val CHAR_LIMIT = 24
        private const val SLOW_CHARS = 8
        private const val SLOW_MS = 70L
        private const val FAST_MS = 40L
        private const val SLOW_WORDS = 5
        private const val WORD_MS = 200L
        private const val FAST_WORD_MS = 120L

        /**
         * How many characters to remove to delete the word before the cursor: the spaces right before the cursor,
         * then the word itself. A word is a run without spaces or line breaks (the zero-width non-joiner of Persian
         * stays inside it). 0 when there is nothing before the cursor.
         */
        fun wordLength(before: CharSequence): Int {
            var i = before.length
            while (i > 0 && before[i - 1].isWhitespace()) i--
            while (i > 0 && !before[i - 1].isWhitespace()) i--
            return before.length - i
        }
    }
}
