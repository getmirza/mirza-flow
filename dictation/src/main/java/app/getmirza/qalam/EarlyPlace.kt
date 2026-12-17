package app.getmirza.qalam

/**
 * Where the text the keyboard wrote at release stands in the field now, read from the text just before the cursor
 * (owner, 17 Dec 2026: a chat app put a space after the words, and the tidied text was refused though the person had
 * changed nothing). Only two differences are let through: spaces or half-spaces the app put between the words and the
 * cursor ([trailing], at most [SLACK]), and another kind or count of space where the words have a space ([normalised]).
 * Every letter, digit and sign of the words must be there, in their order, with nothing else among them. A line break
 * is no such space: an app does not add one, a person does (Enter).
 *
 * [start] is the place in the text read, -1 when the words are not found there; [length] is how long they are in the
 * field now. The other numbers are for the event of a refusal: lengths and counts, never the text.
 */
internal class EarlyPlace private constructor(
    val start: Int,
    val length: Int,
    val trailing: Int,
    val normalised: Boolean,
    private val oldLength: Int,
    private val beforeLength: Int,
    private val commonSuffix: Int,
    private val loose: Boolean,
) {
    val found: Boolean get() = start >= 0

    /** The words were found only by what is let through: said once per dictation, to learn what apps do. */
    val tolerated: Boolean get() = found && (trailing > 0 || normalised)

    /** The shape of what was read, for an event; [cursorDelta] is how far the cursor is from the end of the words written. */
    fun shape(cursorDelta: Int?): Map<String, Any?> = mapOf(
        "old_length" to oldLength,
        "before_length" to beforeLength,
        "trailing_added" to trailing,
        "normalised" to normalised,
        "common_suffix" to commonSuffix,
        "loose_match" to loose,
        "cursor_delta" to cursorDelta,
    )

    companion object {
        /** Spaces and half-spaces an app may put after the words, and the room for longer spaces among them. */
        const val SLACK = 8

        /** How much text before the cursor [find] needs for [old]. */
        fun readLength(old: String) = old.length + 2 * SLACK

        /** A space of any kind or a half-space (U+200C); never a line break. */
        fun soft(c: Char) = c == '\u200C' || (c.isWhitespace() && c !in "\n\r\u000B\u000C\u0085\u2028\u2029")

        /** [before] is the text just before the cursor ([readLength] characters of it); null when the app does not say. */
        fun find(old: String, before: String?): EarlyPlace {
            if (before != null && old.isNotEmpty()) {
                var trailing = 0
                while (true) {
                    val end = before.length - trailing
                    if (end >= old.length && before.startsWith(old, end - old.length)) {
                        return EarlyPlace(end - old.length, old.length, trailing, false, old.length, before.length, old.length, true)
                    }
                    val start = normalisedStart(old, before, end)
                    if (start >= 0) return EarlyPlace(start, end - start, trailing, true, old.length, before.length, common(old, before, end), true)
                    if (trailing == SLACK || end == 0 || !soft(before[end - 1])) break
                    trailing++
                }
            }
            // Not found: what was read is described from its end, without the spaces that end it.
            val text = before.orEmpty()
            val end = text.indexOfLast { !soft(it) } + 1
            val loose = before != null && old.isNotEmpty() && text.filterNot(::soft).endsWith(old.filterNot(::soft))
            return EarlyPlace(-1, 0, text.length - end, false, old.length, before?.length ?: -1, common(old, text, end), loose)
        }

        /**
         * Where [old] starts in [before] when it ends at [end] and only its spaces differ: each run of spaces and
         * half-spaces of [old] stands for a run of them in the field, of any length and kind. -1 when anything else
         * differs. Words that start or end with a space are not matched this way: the run would reach into the app's
         * own spaces around them.
         */
        private fun normalisedStart(old: String, before: String, end: Int): Int {
            if (soft(old.first()) || soft(old.last())) return -1
            var i = old.length
            var j = end
            while (i > 0) {
                if (soft(old[i - 1])) {
                    if (j == 0 || !soft(before[j - 1])) return -1
                    while (soft(old[i - 1])) i-- // ends at a letter: the first character is none
                    while (j > 0 && soft(before[j - 1])) j--
                } else {
                    if (j == 0 || before[j - 1] != old[i - 1]) return -1
                    i--
                    j--
                }
            }
            return j
        }

        /** How many characters [old] and [before] cut at [end] share at their ends. */
        private fun common(old: String, before: String, end: Int): Int {
            var n = 0
            while (n < old.length && n < end && old[old.length - 1 - n] == before[end - 1 - n]) n++
            return n
        }
    }
}
