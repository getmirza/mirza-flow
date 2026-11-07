package app.getmirza.qalam

/**
 * The text of one file with the user's own additions placed where they happened: section titles
 * before the sentence they start, marks and voice notes after the sentence being spoken.
 *
 * Sentence times are estimates (see [TranscriptSync.starts]), so a marker can be a sentence off.
 * That is the same accuracy the play-along highlight already has.
 */
object FileText {
    enum class Kind { SECTION, MARK, NOTE, SENTENCE }

    /**
     * One piece of the page. [ref] is the id of the mark, section or note (empty for a sentence);
     * [index] is the sentence number (-1 for the others).
     */
    data class Block(val kind: Kind, val text: String, val atMs: Long, val ref: String = "", val index: Int = -1)

    fun blocks(sentences: List<String>, starts: LongArray, review: Review): List<Block> {
        val extras = ArrayList<Pair<Int, Block>>()
        // A section starts at its time, so it goes before the first sentence that is not earlier.
        fun slotForSection(atMs: Long) = (0 until sentences.size).firstOrNull { starts[it] >= atMs } ?: sentences.size
        // A mark flags something just said, so it goes after the sentence being spoken at that time.
        fun slotAfterSpoken(atMs: Long) = (0 until sentences.size).firstOrNull { starts[it] > atMs } ?: sentences.size

        review.sections.forEach { extras += slotForSection(it.atMs) to Block(Kind.SECTION, it.title, it.atMs, it.id) }
        review.marks.forEach { extras += slotAfterSpoken(it.atMs) to Block(Kind.MARK, it.note, it.atMs, it.id) }
        review.notes.forEach { extras += slotAfterSpoken(it.atMs) to Block(Kind.NOTE, "", it.atMs, it.id) }

        val result = ArrayList<Block>()
        for (slot in 0..sentences.size) {
            extras.filter { it.first == slot }
                .map { it.second }
                .sortedWith(compareBy<Block> { it.atMs }.thenBy { it.kind.ordinal })
                .forEach { result += it }
            if (slot < sentences.size) result += Block(Kind.SENTENCE, sentences[slot], starts[slot], index = slot)
        }
        return result
    }
}
