package app.getmirza.keyboard.full

/**
 * How the keyboard wrote the last word, for the first backspace after it (spec پ۴, پ۴ب; owner, 25 Nov 2026).
 * Pure logic: the service reports what happened and asks what a backspace should do.
 *
 * - Swipe word or picked suggestion (also a next word picked from the bar): the first backspace deletes the whole
 *   word together with the space the keyboard added for it. Later backspaces delete letters.
 * - Auto-corrected word: the first backspace brings back the user's own word (the engine's revert does the edit;
 *   [typed] tells which word was restored).
 * - A word typed letter by letter: nothing is tracked, so backspace deletes letters (owner's decision, 3 Azar).
 * - Any other key, a cursor move or another field ends it ([clear], [onSelection]).
 */
class MirzaLastWord {
    enum class Origin { NONE, SWIPE, PICKED, CORRECTED }

    var origin = Origin.NONE
        private set

    /** SWIPE, PICKED: what the keyboard wrote for the word, with its automatic space, ending at the cursor. */
    var written = ""
        private set

    /** CORRECTED: the word the user typed, which the keyboard replaced. */
    var typed = ""
        private set

    /**
     * A swipe wrote [word] at the cursor. [charBefore]: the character before the cursor just before the swipe (null at
     * the field's start); [textBefore]: the text before the cursor right after it. The swipe adds a space before the
     * word when the character before it is not a space.
     */
    fun swiped(word: String, charBefore: Char?, textBefore: CharSequence) {
        val spaced = " $word"
        val spaceAdded = charBefore != null && !charBefore.isWhitespace() && textBefore.endsWith(spaced)
        set(Origin.SWIPE, if (spaceAdded) spaced else word, textBefore)
    }

    /**
     * The person picked [word] from the bar (a suggestion, a next word, or another swipe candidate) and the keyboard
     * wrote it, maybe followed by a space; [textBefore]: the text before the cursor right after it. A pick that
     * replaces a swiped word keeps the swipe's leading space with the word.
     */
    fun picked(word: String, textBefore: CharSequence) {
        val lead = if (origin == Origin.SWIPE && written.startsWith(" ")) " " else ""
        val choice = listOf("$lead$word ", "$lead$word", "$word ", word).firstOrNull { textBefore.endsWith(it) }
        set(Origin.PICKED, choice ?: "", textBefore)
    }

    /** Space or punctuation wrote [written] in place of the [typed] word. */
    fun corrected(typed: String, written: String) {
        clear()
        if (typed.isEmpty() || typed == written) return
        origin = Origin.CORRECTED
        this.typed = typed
        this.written = written
    }

    /**
     * Backspace pressed with [textBefore] before the cursor and [hasSelection] when text is selected. Returns how many
     * characters to delete at once (the whole word with its space), or 0 for the normal backspace. A whole-word delete
     * happens once; a CORRECTED word is left to the engine's revert.
     */
    fun backspace(textBefore: CharSequence, hasSelection: Boolean): Int {
        if (origin != Origin.SWIPE && origin != Origin.PICKED) return 0
        val length = if (!hasSelection && written.isNotEmpty() && textBefore.endsWith(written)) written.length else 0
        clear()
        return length
    }

    /** The cursor or selection changed. A whole-word delete stays only while the word still ends at the cursor. */
    fun onSelection(hasSelection: Boolean, textBefore: () -> CharSequence) {
        if (origin != Origin.SWIPE && origin != Origin.PICKED) return
        if (hasSelection || !textBefore().endsWith(written)) clear()
    }

    /** Characters of text before the cursor that [backspace] and [onSelection] need to see. */
    val lookBehind: Int get() = written.length

    fun clear() {
        origin = Origin.NONE
        written = ""
        typed = ""
    }

    private fun set(origin: Origin, written: String, textBefore: CharSequence) {
        clear()
        if (written.isEmpty() || !textBefore.endsWith(written)) return
        this.origin = origin
        this.written = written
    }
}

/**
 * Words the person brought back after an auto-correction (spec پ۴): a word restored twice is never auto-corrected
 * again. A small list on the phone only; it is never sent anywhere. The service does not record in password fields or
 * private mode. Holds at most [MAX] words; the oldest goes first.
 */
class MirzaRestoredWords {
    private val counts = LinkedHashMap<String, Int>()

    /** Adds the saved list ([serialize]); words already restored in this run keep their count. */
    @Synchronized
    fun load(text: String) {
        val saved = LinkedHashMap<String, Int>()
        for (line in text.lineSequence()) {
            val parts = line.split('\t')
            val count = parts.getOrNull(1)?.toIntOrNull() ?: continue
            if (parts[0].isNotEmpty() && count > 0) saved[parts[0]] = minOf(count, BLOCK_AT)
        }
        saved.putAll(counts)
        counts.clear()
        counts.putAll(saved)
        trim()
    }

    /** The person restored [word]; true when this changed the list (so it should be saved). */
    @Synchronized
    fun restored(word: String): Boolean {
        if (word.isEmpty() || word.contains('\t') || word.contains('\n')) return false
        val count = (counts.remove(word) ?: 0) + 1
        counts[word] = minOf(count, BLOCK_AT)
        trim()
        return true
    }

    /** False for a word restored [BLOCK_AT] times: space must write it as typed. */
    @Synchronized
    fun mayCorrect(word: CharSequence): Boolean = (counts[word.toString()] ?: 0) < BLOCK_AT

    @Synchronized
    fun serialize(): String = counts.entries.joinToString("\n") { "${it.key}\t${it.value}" }

    private fun trim() {
        val it = counts.keys.iterator()
        while (counts.size > MAX && it.hasNext()) { it.next(); it.remove() }
    }

    companion object {
        const val BLOCK_AT = 2
        const val MAX = 300
    }
}
