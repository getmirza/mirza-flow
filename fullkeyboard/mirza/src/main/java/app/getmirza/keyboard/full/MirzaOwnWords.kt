package app.getmirza.keyboard.full

/**
 * The person's own words that the keyboard changed, for the cursor on a word (spec پ۴الف; owner, 25 Nov 2026: "when I
 * type a new word and the keyboard keeps changing it, then when I put the cursor on it, show my own word as a
 * suggestion"). Pure logic, in memory only, for one text-field session; the service records nothing in password
 * fields or private mode, and never logs, saves or sends a word from here.
 *
 * Each change is the word typed, the word the keyboard wrote instead (auto-correction, typo fixer, half-space) and the
 * field offset where the written word starts. Safety (as the backspace work, wave 2a review B1/B2):
 * - [at] finds a change only from one read of the field ([Field]): no selection, the cursor inside the written word
 *   or right after it, and the text at the recorded place exactly the written word, with no letter joined to it on
 *   either side. Anything else (no reply, other text, a moved word) finds nothing.
 * - Any edit the keyboard makes at or before a written word's end drops that change ([editAt]); only the restore the
 *   keyboard itself makes moves the later changes ([restored]).
 */
class MirzaOwnWords(private val max: Int = MAX) {
    data class Change(val typed: String, val written: String, val start: Int) {
        val end: Int get() = start + written.length
    }

    /**
     * One read of the field: [text] starts at field offset [offset]; the selection is in field offsets; [toFieldEnd]
     * is true when [text] reaches the end of the field.
     */
    data class Field(val text: CharSequence, val offset: Int, val selStart: Int, val selEnd: Int, val toFieldEnd: Boolean)

    private val changes = ArrayList<Change>()
    private var session = -1

    val isEmpty: Boolean get() = changes.isEmpty()

    /** The keyboard wrote [written] at field offset [start] in place of the [typed] word, in editor [session]. */
    fun record(typed: String, written: String, start: Int, session: Int) {
        if (session != this.session) {
            changes.clear()
            this.session = session
        }
        if (typed.isEmpty() || written.isEmpty() || typed == written || start < 0) return
        val end = start + written.length
        changes.removeAll { it.start < end && start < it.end }
        changes.add(Change(typed, written, start))
        while (changes.size > max) changes.removeAt(0)
    }

    /** The change whose written word the cursor is on in [field], the newest first; null when none matches exactly. */
    fun at(field: Field?, session: Int): Change? {
        if (field == null || session != this.session || field.selStart != field.selEnd) return null
        val cursor = field.selEnd
        return changes.lastOrNull { cursor in it.start..it.end && standsAlone(field, it) }
    }

    /** The keyboard is about to edit the field at [cursor]: a written word that ends at or after it may change. */
    fun editAt(cursor: Int) {
        if (cursor < 0) changes.clear() else changes.removeAll { it.end >= cursor }
    }

    /** The keyboard put [change]'s typed word in place of its written word: the later changes move with the text. */
    fun restored(change: Change) {
        if (!changes.remove(change)) return
        val delta = change.typed.length - change.written.length
        if (delta == 0) return
        for (i in changes.indices) {
            val c = changes[i]
            if (c.start >= change.end) changes[i] = c.copy(start = c.start + delta)
        }
    }

    fun clear() {
        changes.clear()
        session = -1
    }

    private fun standsAlone(field: Field, change: Change): Boolean {
        val from = change.start - field.offset
        val to = change.end - field.offset
        val text = field.text
        if (from < 0 || to > text.length) return false
        if (from == 0) {
            if (field.offset != 0) return false
        } else if (isWordChar(text[from - 1])) {
            return false
        }
        if (to == text.length) {
            if (!field.toFieldEnd) return false
        } else if (isWordChar(text[to])) {
            return false
        }
        return text.subSequence(from, to).toString() == change.written
    }

    companion object {
        const val MAX = 20

        /** Letters, digits, the half-space and joiners, and marks (Persian and Arabic vowel signs) belong to a word. */
        fun isWordChar(c: Char): Boolean = Character.isLetterOrDigit(c) || c == '\u200C' || c == '\u200D' ||
            when (Character.getType(c).toByte()) {
                Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK, Character.ENCLOSING_MARK -> true
                else -> false
            }

        /**
         * The suggestions with the person's [typed] word second (first when the list is empty or holds only it), once.
         * The highlighted index (what space writes) keeps pointing at the same word, so space never writes [typed].
         */
        fun offer(typed: CharSequence, suggestions: List<CharSequence>, highlighted: Int): Pair<List<CharSequence>, Int> {
            val key = typed.toString()
            val highlightedWord = suggestions.getOrNull(highlighted)
            val rest = suggestions.filter { it.toString() != key }
            val at = minOf(1, rest.size)
            val list = rest.toMutableList<CharSequence>().apply { add(at, key) }
            val index = if (highlightedWord == null || highlightedWord.toString() == key) -1 else list.indexOfFirst { it === highlightedWord }
            return list to index
        }
    }
}
