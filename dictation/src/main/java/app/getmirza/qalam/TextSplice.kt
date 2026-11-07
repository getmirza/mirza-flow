package app.getmirza.qalam

/** Field text after dictation, the new cursor, and the piece that was added. */
data class Splice(val text: String, val cursor: Int, val inserted: String)

/**
 * Puts dictated [insert] into [existing] in place of the selection
 * [selStart, selEnd). An unknown (-1) or out-of-range cursor appends at the end,
 * because accessibility nodes often report no selection.
 *
 * One space separates the dictation from neighbouring words, so repeated
 * dictations read as one sentence. No space is added next to whitespace,
 * after a ZWNJ, or before punctuation.
 */
fun spliceDictation(existing: String, selStart: Int, selEnd: Int, insert: String): Splice {
    val valid = selStart in 0..existing.length && selEnd in 0..existing.length
    val start = if (valid) minOf(selStart, selEnd) else existing.length
    val end = if (valid) maxOf(selStart, selEnd) else existing.length
    val core = insert.trim()
    if (core.isEmpty()) return Splice(existing, start, "")

    val before = existing.substring(0, start)
    val after = existing.substring(end)
    val lead = if (before.isNotEmpty() && joinsWithSpace(before.last()) && !core.first().isPunctuation()) " " else ""
    val trail = if (after.isNotEmpty() && joinsWithSpace(after.first()) && !after.first().isPunctuation()) " " else ""
    val inserted = lead + core + trail
    return Splice(before + inserted + after, start + lead.length + core.length, inserted)
}

private const val ZWNJ = '‌'

private fun joinsWithSpace(c: Char) = !c.isWhitespace() && c != ZWNJ

private fun Char.isPunctuation() = this in ".,;:!?،؛؟»)]}…" || Character.getType(this).let {
    it == Character.OTHER_PUNCTUATION.toInt() || it == Character.END_PUNCTUATION.toInt()
}
