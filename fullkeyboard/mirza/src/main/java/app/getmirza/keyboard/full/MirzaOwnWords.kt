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
 * - Every report of the field is checked against the text the keyboard last verified ([onReport], wave 2b reviews O-1
 *   and R1): after the keyboard's own edit, the text before the edit's place must be unchanged (later changes go);
 *   after anything else (the app's edit, its undo, a cursor move) the whole verified text must still be there,
 *   unchanged, from the field's start. An app's change can leave an identical word at a recorded place; only text
 *   compared from the start tells it apart. No answer, or any doubt: they all go. No time window decides.
 */
class MirzaOwnWords(private val max: Int = MAX) {
    /**
     * [tidy]: written by «مرتب کن» (V2), not by the typing engine: its restore teaches the engine nothing.
     * [fromKeys]: the keys typed [typed] (C2 review 1, finding 4); only then may its restore be reported.
     */
    data class Change(val typed: String, val written: String, val start: Int, val tidy: Boolean = false, val fromKeys: Boolean = false) {
        val end: Int get() = start + written.length
    }

    /**
     * One read of the field: [text] starts at field offset [offset]; the selection is in field offsets; [toFieldEnd]
     * is true when [text] reaches the end of the field.
     */
    data class Field(val text: CharSequence, val offset: Int, val selStart: Int, val selEnd: Int, val toFieldEnd: Boolean)

    private val changes = ArrayList<Change>()
    private var session = -1
    /** The field's text from its start as the keyboard last verified it (memory only); null: none. */
    private var verified: String? = null
    /** The lowest field offset the keyboard's own edits since the last report may have changed; null: none. */
    private var pending: Int? = null

    val isEmpty: Boolean get() = changes.isEmpty()

    /** The keyboard wrote [written] at field offset [start] in place of the [typed] word, in editor [session]. */
    fun record(typed: String, written: String, start: Int, session: Int, fromKeys: Boolean = false) {
        if (session != this.session) {
            changes.clear()
            this.session = session
        }
        if (typed.isEmpty() || written.isEmpty() || typed == written || start < 0) return
        val end = start + written.length
        changes.removeAll { it.start < end && start < it.end }
        changes.add(Change(typed, written, start, fromKeys = fromKeys))
        // Typing corrections and a tidy's records have their own caps (V2 review 1, finding 5).
        while (changes.count { !it.tidy } > max) changes.removeAt(changes.indexOfFirst { !it.tidy })
    }

    /**
     * «مرتب کن» wrote the text with the word changes [tidyChanges] (V2, [MirzaTidyDiff]) in editor [session]: they replace
     * every record (the whole stretch was written again). The newest [MAX_TIDY] are kept. [measured] must follow.
     */
    fun recordTidy(tidyChanges: List<Change>, session: Int) {
        changes.clear()
        this.session = session
        changes.addAll(tidyChanges.filter { it.typed.isNotEmpty() && it.written.isNotEmpty() && it.start >= 0 }.takeLast(MAX_TIDY))
    }

    /** The field was just read from its start ([text]; null: no answer) after the keyboard's own edits: it is verified. */
    fun measured(text: CharSequence?) {
        verified = text?.toString()
        pending = null
        if (verified == null) clear()
    }

    /** The keyboard is about to change the field from offset [at] on (its own edit; Int.MAX_VALUE: no text changes). */
    fun ownEdit(at: Int) {
        pending = minOf(pending ?: Int.MAX_VALUE, at.coerceAtLeast(0))
    }

    /**
     * The field reported a change; [text] is one read of it from its start (null: no answer or too long): up to the
     * cursor after the keyboard's own edits ([hasPending]), else the whole field. See the class comment: the keyboard's
     * own edits keep what lies before their place, anything else must leave the verified text as it was.
     */
    fun onReport(text: CharSequence?) {
        val own = pending
        pending = null
        if (changes.isEmpty()) { verified = null; return }
        val v = verified
        if (text == null || v == null) return clear()
        if (own != null) {
            val upTo = minOf(own, v.length)
            if (!sameStart(text, v, upTo)) return clear()
            changes.removeAll { it.end > upTo }
        } else if (!sameStart(text, v, v.length)) {
            return clear()
        }
        verified = text.toString()
        if (changes.isEmpty()) verified = null
    }

    /**
     * [text], one read of the whole field from its start, still holds the text the keyboard verified (V2 review 1,
     * finding 2): up to the place of its own edits waiting for a report, else all of it. A change the app made without
     * a report yet fails here, also when it leaves an identical word at a recorded place.
     */
    fun confirms(text: CharSequence): Boolean {
        val v = verified ?: return false
        return sameStart(text, v, pending?.let { minOf(it, v.length) } ?: v.length)
    }

    private fun sameStart(a: CharSequence, b: CharSequence, n: Int): Boolean {
        if (a.length < n || b.length < n) return false
        for (i in 0 until n) if (a[i] != b[i]) return false
        return true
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

    /**
     * The keyboard put [change]'s typed word in place of its written word: the later changes move with the text. When
     * nothing else of the keyboard was waiting for a report ([exact]), the resulting text is known exactly.
     */
    fun restored(change: Change, exact: Boolean = false) {
        if (!changes.remove(change)) return
        val v = verified
        if (exact && v != null && change.end <= v.length && v.regionMatches(change.start, change.written, 0, change.written.length)) {
            verified = v.substring(0, change.start) + change.typed + v.substring(change.end)
            pending = Int.MAX_VALUE
        } else {
            pending = minOf(pending ?: Int.MAX_VALUE, change.start)
        }
        val delta = change.typed.length - change.written.length
        if (delta == 0) return
        for (i in changes.indices) {
            val c = changes[i]
            if (c.start >= change.end) changes[i] = c.copy(start = c.start + delta)
        }
    }

    /** The backspace put the typed word of the change at [start] back (spec پ۴): that change is used up (O-2). */
    fun dropAt(start: Int) {
        changes.removeAll { it.start == start }
    }

    /** How much of the field, from its start, the keyboard verified last; 0: nothing. */
    val verifiedLength: Int get() = verified?.length ?: 0

    /** Own edits are waiting for the field's report. */
    val hasPending: Boolean get() = pending != null

    fun clear() {
        changes.clear()
        session = -1
        verified = null
        pending = null
    }

    private fun standsAlone(field: Field, change: Change): Boolean {
        val from = change.start - field.offset
        val to = change.end - field.offset
        val text = field.text
        if (from < 0 || to > text.length) return false
        // Whole code points on both sides: a letter outside the 16-bit range is a letter too (O-1).
        if (from == 0) {
            if (field.offset != 0) return false
        } else if (isWordChar(Character.codePointBefore(text, from))) {
            return false
        }
        if (to == text.length) {
            if (!field.toFieldEnd) return false
        } else if (isWordChar(Character.codePointAt(text, to))) {
            return false
        }
        return text.subSequence(from, to).toString() == change.written
    }

    companion object {
        const val MAX = 20

        /** The most word changes kept from one «مرتب کن» (memory only). */
        const val MAX_TIDY = 200

        /** Letters, digits, the half-space and joiners, and marks (Persian and Arabic vowel signs) belong to a word. */
        fun isWordChar(c: Char): Boolean = isWordChar(c.code)

        /** [isWordChar] for a whole code point; a lone surrogate counts as part of a word (unsure: not alone). */
        fun isWordChar(cp: Int): Boolean = Character.isLetterOrDigit(cp) || cp == 0x200C || cp == 0x200D ||
            Character.isSurrogate(cp.toChar()) && cp <= 0xFFFF ||
            when (Character.getType(cp).toByte()) {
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
