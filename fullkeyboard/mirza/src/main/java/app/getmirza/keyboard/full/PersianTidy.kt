package app.getmirza.keyboard.full

/**
 * The one Persian writing rule that is always right, for text that does not go through the server cleanup: offline
 * voice text (plan WP A4, spec ب۲). Spec principle 3 decides: changing a correct word is worse than leaving an error,
 * so after two reviews and the orchestrator's decisions (26 Nov) one rule is left, and it acts on whole plain words only.
 *
 * A plain word is a run between spaces made only of Persian/Arabic letters (and half-spaces), with nothing after it
 * but sentence marks ([MARKS]). Every other run is literal and is written as said: anything with a Latin letter, a
 * digit, «@», «/», a dot or another sign between letters (web addresses, also `//مثال.ايران/كتاب`, e-mail addresses,
 * identifiers, numbers), and anything with Arabic vowel marks. Quoted text is literal too ([quoted]): «…» "…" “…” '…'
 * ‘…’ ‹…›, nested and over several lines; a quote that is not closed is literal to the end of the text, and a closing
 * mark without its opening makes everything before it literal.
 *
 * The rule, on plain words outside quotes: Arabic «ي» → «ی» and «ك» → «ک».
 *
 * Removed (each could change a correct text): every half-space join («می / نمی», plural «ها / های», enclitics «ام ات
 * اش…»; a join needs a reviewed list of verb stems, a later package, see keyboard/progress/A4.md), every punctuation
 * and spacing rule (a «?» or «,» after a Persian word can be literal, and a mark is not a word the person can
 * restore), «ى» → «ی», digits.
 *
 * [tidy] returns the text, the original, and one [MirzaOwnWords.Change] per changed word ([Result.changes]): the
 * record shape of the word-level restore after «مرتب کن» (V2). A record holds the letters of one word, never a mark.
 * Pure Kotlin; the text keeps its length; a second pass changes nothing.
 */
object PersianTidy {
    private const val ZWNJ = '‌'
    private val LETTERS = mapOf('ي' to 'ی', 'ك' to 'ک')

    /** Sentence marks that may follow a plain word in its run; a mark anywhere else makes the run literal. */
    private const val MARKS = ".،؛؟!:,;?"

    /** Opening quote marks with their closing marks. The straight marks " and ' open and close themselves. */
    private val QUOTES = mapOf('«' to '»', '“' to '”', '‘' to '’', '‹' to '›', '„' to '”')
    private const val STRAIGHT = "\"'"

    /**
     * [text] is what is written; [original] is what the model said; each change is one changed word of [text]
     * ([MirzaOwnWords.Change.written] at [MirzaOwnWords.Change.start]) with the model's own letters ([typed]).
     */
    data class Result(val original: String, val text: String, val changes: List<MirzaOwnWords.Change>) {
        /** [text] with only [change] put back as it was said. */
        fun restore(change: MirzaOwnWords.Change): String = text.replaceRange(change.start, change.end, change.typed)
    }

    fun tidy(text: String): Result {
        val literal = quoted(text)
        val out = StringBuilder(text)
        val changes = ArrayList<MirzaOwnWords.Change>()
        var i = 0
        while (i < text.length) {
            if (text[i].isWhitespace()) { i++; continue }
            var end = i
            while (end < text.length && !text[end].isWhitespace()) end++
            val lettersEnd = lettersEnd(text, i, end, literal)
            if (lettersEnd >= 0) {
                for (x in i until lettersEnd) LETTERS[text[x]]?.let { out.setCharAt(x, it) }
                val typed = text.substring(i, lettersEnd)
                val written = out.substring(i, lettersEnd)
                if (typed != written) changes += MirzaOwnWords.Change(typed, written, i, tidy = true)
            }
            i = end
        }
        return Result(text, if (changes.isEmpty()) text else out.toString(), changes)
    }

    private fun isLetter(c: Char) = c in '؀'..'ۿ' && Character.isLetter(c)

    /**
     * Where the letters of the plain word in [start] until [end] stop (only [MARKS] follow), or -1 when the run is
     * literal: in a quote, or anything but Persian/Arabic letters and half-spaces before the closing marks.
     */
    private fun lettersEnd(text: String, start: Int, end: Int, literal: BooleanArray): Int {
        var e = end
        while (e > start && text[e - 1] in MARKS) e--
        var letters = 0
        for (x in start until end) {
            if (literal[x]) return -1
            if (x >= e) continue
            if (isLetter(text[x])) letters++ else if (text[x] != ZWNJ) return -1
        }
        return if (letters == 0) -1 else e
    }

    /**
     * True for every character inside a quote, its marks included. Quotes nest; a mark that does not close the open
     * quote is ignored (an apostrophe); a straight mark between two letters is an apostrophe too. An open quote runs
     * to the end of the text. A closing mark with no quote open closes one opened before this text.
     */
    internal fun quoted(text: String): BooleanArray {
        val literal = BooleanArray(text.length)
        val open = ArrayList<Char>() // the closing mark each open quote waits for
        var from = -1
        for ((i, c) in text.withIndex()) {
            val apostrophe = i > 0 && i + 1 < text.length && text[i - 1].isLetterOrDigit() && text[i + 1].isLetterOrDigit()
            when {
                open.isNotEmpty() && c == open.last() && !(c in "'’" && apostrophe) -> {
                    open.removeAt(open.lastIndex)
                    if (open.isEmpty()) { literal.fill(true, from, i + 1); from = -1 }
                }
                c in QUOTES || (c in STRAIGHT && !(c == '\'' && apostrophe)) -> {
                    if (open.isEmpty()) from = i
                    open += QUOTES[c] ?: c
                }
                open.isEmpty() && c in QUOTES.values && !(c == '’' && apostrophe) -> literal.fill(true, 0, i + 1)
            }
        }
        if (from >= 0) literal.fill(true, from, text.length)
        return literal
    }
}
