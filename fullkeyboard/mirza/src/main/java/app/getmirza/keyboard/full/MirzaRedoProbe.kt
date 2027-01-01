package app.getmirza.keyboard.full

/**
 * What the person wrote instead of a word they erased: was it the word the keyboard had written, one of the offered
 * words, or none of them (owner, 27 Dec 2026). Pure logic. The words live only here, in memory; what leaves the phone
 * is the pair of names in [Result] (keyboard/QUALITY_TELEMETRY.md).
 */
class MirzaRedoProbe {
    /** How the erased word got into the field. */
    enum class Origin { SWIPE, AUTO, TYPED }

    /**
     * SAME: the word the keyboard had written. OWN: the person's typed word that an auto-correction replaced.
     * FIRST / SECOND / LATER: its place among the other offered words. AFFIX: the erased word longer or shorter.
     */
    enum class Outcome { SAME, OWN, FIRST, SECOND, LATER, AFFIX, NONE }

    data class Result(val origin: Origin, val outcome: Outcome)

    private class Word(val origin: Origin, val written: String, val typed: String, var others: List<String>)

    private var last: Word? = null
    private var erased: Word? = null
    private var erasedAt = 0L

    /** The erased word the last [finished] answered for (memory only; [MirzaMisses] reads a swipe's from it). */
    var replaced: String? = null
        private set

    /**
     * A word is finished: [written] is in the field, [typed] is what the keys held, [offered] is the strip's words.
     * Returns the answer for the erased word this one replaces, or null when nothing was erased.
     */
    fun finished(origin: Origin, written: String, typed: String, offered: List<String>, now: Long): Result? {
        val word = written.trim()
        if (word.isEmpty()) return null
        // An erase long ago and a word now: the person moved on, this is not its replacement.
        val old = erased?.takeIf { now - erasedAt <= EXPIRES_MS }
        erased = null
        // A swiped word is committed once more by the key that follows it: that is not a second word.
        if (old == null && word == last?.written) return null
        last = Word(origin, word, typed, others(offered, word, typed))
        if (old == null) return null
        replaced = old.written
        val place = old.others.indexOf(word)
        val outcome = when {
            word == old.written -> Outcome.SAME
            old.origin == Origin.AUTO && word == old.typed -> Outcome.OWN
            place == 0 -> Outcome.FIRST
            place == 1 -> Outcome.SECOND
            place > 1 -> Outcome.LATER
            minOf(word.length, old.written.length) > 1 && (word.startsWith(old.written) || old.written.startsWith(word)) -> Outcome.AFFIX
            else -> Outcome.NONE
        }
        return Result(old.origin, outcome)
    }

    /** The strip changed (the model's answer arrives after the word): its words for the word just written. */
    fun reoffered(offered: List<String>) {
        val word = last ?: return
        if (offered.any { it.trim() == word.written }) word.others = others(offered, word.written, word.typed)
    }

    /**
     * Backspace. [composing] is the word still being written: an erase inside a new word is not about the last one.
     * [before] reads the text before the cursor. The word counts as erased only when the key reaches it: a key that
     * takes a space or a mark after it does not ([wholeWord]: a delete-word key takes those and the word), and a
     * cursor put elsewhere erases something else.
     */
    fun erasing(composing: String, now: Long, wholeWord: Boolean = false, before: () -> CharSequence?) {
        val word = last ?: return
        if (composing.isNotEmpty() && composing != word.written) return
        val text = before()?.toString() ?: return reset()
        if (text.endsWith(word.written) || (wholeWord && text.trimEnd { !it.isLetterOrDigit() }.endsWith(word.written))) {
            erase(now)
        } else if (!text.trimEnd { !it.isLetterOrDigit() }.endsWith(word.written)) {
            last = null
        }
    }

    /** An auto-correction undone by its backspace, which takes the separator and the word together. */
    fun reverted(now: Long) = erase(now)

    private fun erase(now: Long) {
        erased = last ?: return
        erasedAt = now
        last = null
    }

    /** The cursor moved, the field changed, or the field must not be watched. */
    fun reset() {
        last = null
        erased = null
    }

    private fun others(offered: List<String>, written: String, typed: String) =
        offered.map { it.trim() }.filter { it.isNotEmpty() && it != written && it != typed }

    private companion object {
        const val EXPIRES_MS = 60_000L
    }
}
