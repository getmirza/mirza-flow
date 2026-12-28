package app.getmirza.qalam

import android.text.InputType
import android.view.inputmethod.EditorInfo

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

/**
 * Owner, 11 Dec 2026: a name dictated into a contact search got a full stop and nothing was found. A field that says it
 * is for searching or for a name (the search action in [imeOptions], or a filter or person-name [inputType]) takes the
 * dictated [text] without its last full stop. A question mark, an ellipsis and every other field stay as they are.
 */
fun forSearchField(text: String, inputType: Int, imeOptions: Int): String {
    val core = text.trimEnd()
    if (!core.endsWith('.') || core.endsWith("..")) return text
    val search = imeOptions and EditorInfo.IME_MASK_ACTION == EditorInfo.IME_ACTION_SEARCH
    val variation = inputType and InputType.TYPE_MASK_VARIATION
    val nameOrFilter = inputType and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_TEXT &&
        (variation == InputType.TYPE_TEXT_VARIATION_FILTER || variation == InputType.TYPE_TEXT_VARIATION_PERSON_NAME)
    return if (search || nameOrFilter) core.dropLast(1) else text
}
