package app.getmirza.keyboard.full

import java.text.Bidi

/**
 * Where a space-bar slide puts the cursor (plan WP A7, spec پ۸; PERSIAN_WEAKNESSES ۷). The slide moves the cursor one
 * place per step in the finger's direction on the screen, through Persian, English and mixed text, and stops at the
 * start and end of the line: it never sends an arrow key that an app could use to move to another field (review 1,
 * finding 3). Pure logic: [text] is the line around the cursor, read once when the slide starts, and [cursor] is the
 * cursor's offset in it. The line is laid out as Android shows a paragraph whose direction is that of its first strong
 * letter (Persian: right to left). A line that wraps on the screen is taken as one line.
 */
class MirzaCursorSlide(private val text: CharSequence, cursor: Int) {
    private val n = text.length
    private val levels = ByteArray(n)
    private val visual = IntArray(n) // visual place, left to right -> offset of the character shown there
    private val place = IntArray(n) // offset -> visual place
    private var slot: Int // caret between visual places slot-1 and slot (0..n)

    /** The cursor's offset in [text] now. */
    var cursor: Int = cursor.coerceIn(0, n)
        private set

    init {
        if (n > 0) {
            val bidi = Bidi(text.toString(), Bidi.DIRECTION_DEFAULT_LEFT_TO_RIGHT)
            for (i in 0 until n) levels[i] = bidi.getLevelAt(i).toByte()
            val order = Array<Any>(n) { it }
            Bidi.reorderVisually(levels, 0, order, 0, n)
            for (v in 0 until n) {
                visual[v] = order[v] as Int
                place[visual[v]] = v
            }
        }
        slot = slotOf(this.cursor)
    }

    private fun rtl(offset: Int) = levels[offset].toInt() and 1 == 1

    /**
     * Where the caret at [offset] is drawn: beside the letter after it (its leading side), or, when the letter before it
     * belongs to a run inside the other (a higher bidi level, as «hello» inside a Persian line), beside that one.
     */
    private fun slotOf(offset: Int): Int {
        if (n == 0) return 0
        val useBefore = offset == n || (offset > 0 && levels[offset - 1] > levels[offset])
        return if (useBefore) {
            val c = offset - 1
            if (rtl(c)) place[c] else place[c] + 1
        } else {
            if (rtl(offset)) place[offset] + 1 else place[offset]
        }
    }

    /** The offset of a caret drawn at [s]: taken from the neighbour of the inner run (the higher level), else either. */
    private fun offsetOf(s: Int): Int {
        val right = if (s < n) visual[s] else -1
        val left = if (s > 0) visual[s - 1] else -1
        return if (right >= 0 && (left < 0 || levels[right] >= levels[left])) {
            if (rtl(right)) right + 1 else right // on the right letter's leading side
        } else {
            if (rtl(left)) left else left + 1 // on the left letter's trailing side
        }
    }

    /** One step to the left or right on the screen. Returns the new offset, or null at the line's edge (no move). */
    fun step(left: Boolean): Int? {
        var s = slot
        while (true) {
            s += if (left) -1 else 1
            if (s < 0 || s > n) return null
            val offset = offsetOf(s)
            if (offset != cursor) {
                slot = s
                cursor = offset
                return offset
            }
        }
    }

    companion object {
        /** How much text on each side of the cursor a slide reads, once, when it starts. */
        const val WINDOW = 1000

        /**
         * The line around the cursor from the text [before] and [after] it: cut at the line breaks. Returns the line and
         * the cursor's offset in it.
         */
        fun line(before: CharSequence, after: CharSequence): Pair<CharSequence, Int> {
            val start = before.lastIndexOf('\n') + 1
            val end = after.indexOf('\n').let { if (it < 0) after.length else it }
            val head = before.subSequence(start, before.length)
            return (head.toString() + after.subSequence(0, end)) to head.length
        }
    }
}
