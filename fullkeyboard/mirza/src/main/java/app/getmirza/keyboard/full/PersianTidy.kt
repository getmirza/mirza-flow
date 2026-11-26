package app.getmirza.keyboard.full

import android.content.Context

/**
 * The few Persian writing rules that are always right, for text that does not go through the server cleanup: offline
 * voice text (plan WP A4, spec ب۲). Spec principle 3 decides: changing a correct word is worse than leaving an error,
 * so after two reviews (26 Nov) only two rules are left, and each acts on whole plain words only.
 *
 * A plain word is a run between spaces made only of Persian/Arabic letters (and half-spaces), with nothing after it
 * but sentence marks ([MARKS]). Every other run is literal and is written as said: anything with a Latin letter, a
 * digit, «@», «/», a dot or another sign between letters (web addresses, also `//مثال.ايران/كتاب`, e-mail addresses,
 * identifiers, numbers), and anything with Arabic vowel marks. Quoted text is literal too ([quoted]): «…» "…" “…” '…'
 * ‘…’ ‹…›, nested and over several lines; a quote that is not closed is literal to the end of the text, and a closing
 * mark without its opening makes everything before it literal.
 *
 * Rules, on plain words outside quotes:
 * 1. Arabic «ي» → «ی» and «ك» → «ک».
 * 2. «می / نمی» + one space + a word → joined with a half-space, only when the word list ([Words],
 *    `assets/persian_words.tsv`) has the joined form and does NOT have the second word on its own: then the second
 *    word cannot stand alone, so «می» is not the noun before it. («می ناب», «می روی میز» stay: «ناب», «روی» are words.)
 *    Without the word list nothing is joined.
 *
 * Removed by the narrowing (each could change a correct text): plural «ها / های», enclitics «ام ات اش…», every
 * punctuation and spacing rule (a «?» or «,» after a Persian word can be literal, and a mark is not a word the person
 * can restore), «ى» → «ی», digits.
 *
 * [tidy] returns the text, the original, and one [MirzaOwnWords.Change] per changed word ([Result.changes]): the
 * record shape of the word-level restore after «مرتب کن» (V2). A record never holds a mark or a second word, except
 * the two words one join made into one. Pure Kotlin apart from [Words.install]; a second pass changes nothing.
 */
object PersianTidy {
    private const val ZWNJ = '‌'
    private val LETTERS = mapOf('ي' to 'ی', 'ك' to 'ک')
    private val VERB_PREFIXES = setOf("می", "نمی")

    /** Sentence marks that may follow a plain word in its run; a mark anywhere else makes the run literal. */
    private const val MARKS = ".،؛؟!:,;?"

    /** Opening quote marks with their closing marks. The straight marks " and ' open and close themselves. */
    private val QUOTES = mapOf('«' to '»', '“' to '”', '‘' to '’', '‹' to '›', '„' to '”')
    private const val STRAIGHT = "\"'"

    /** The «می / نمی» verbs of the word list whose second part is not a word of the list on its own. */
    class Words private constructor(private val verbs: Set<String>) {
        /** [prefix] and [rest], written apart, are one verb for certain. */
        fun joins(prefix: String, rest: String): Boolean = prefix + ZWNJ + rest in verbs

        val size: Int get() = verbs.size

        companion object {
            /** Lines "word<TAB>score" (`persian_words.tsv`); a score of 1 or less means the word is never offered. */
            fun parse(text: String): Words {
                val listed = HashSet<String>()
                val verbs = ArrayList<String>()
                for (line in text.lineSequence()) {
                    val tab = line.indexOf('\t')
                    if (tab <= 0) continue
                    val word = line.substring(0, tab)
                    listed += word
                    val z = word.indexOf(ZWNJ)
                    val score = line.substring(tab + 1).trim().toIntOrNull() ?: 0
                    if (z > 0 && score > 1 && word.substring(0, z) in VERB_PREFIXES) verbs += word
                }
                return Words(verbs.filterTo(HashSet()) { it.substring(it.indexOf(ZWNJ) + 1) !in listed })
            }

            @Volatile var installed: Words? = null
                private set

            /** Reads the keyboard's word list off the main thread; until then [tidy] joins nothing. */
            fun install(context: Context) {
                if (installed != null) return
                val app = context.applicationContext
                Thread({
                    installed = runCatching { app.assets.open(MirzaTypoFix.ASSET).bufferedReader().use { parse(it.readText()) } }.getOrNull()
                }, "mirza-tidy-words").start()
            }
        }
    }

    /**
     * [text] is what is written; [original] is what the model said; each change is one changed word of [text]
     * ([MirzaOwnWords.Change.written] at [MirzaOwnWords.Change.start]) with the model's own letters ([typed]).
     */
    data class Result(val original: String, val text: String, val changes: List<MirzaOwnWords.Change>) {
        /** [text] with only [change] put back as it was said. */
        fun restore(change: MirzaOwnWords.Change): String = text.replaceRange(change.start, change.end, change.typed)
    }

    /** A run between spaces, [start] until [end]; for a plain word the letters end at [lettersEnd], else it is -1. */
    private class Run(val start: Int, val end: Int, val lettersEnd: Int)

    fun tidy(text: String, words: Words? = Words.installed): Result {
        val literal = quoted(text)
        val runs = ArrayList<Run>()
        var i = 0
        while (i < text.length) {
            if (text[i].isWhitespace()) { i++; continue }
            var end = i
            while (end < text.length && !text[end].isWhitespace()) end++
            runs += Run(i, end, lettersEnd(text, i, end, literal))
            i = end
        }
        val out = StringBuilder(text.length)
        val changes = ArrayList<MirzaOwnWords.Change>()
        fun fixed(r: Run) = buildString(r.lettersEnd - r.start) { for (x in r.start until r.lettersEnd) append(LETTERS[text[x]] ?: text[x]) }
        var copied = 0
        var k = 0
        while (k < runs.size) {
            val r = runs[k]
            k++
            if (r.lettersEnd < 0) continue
            var written = fixed(r)
            var typedEnd = r.lettersEnd
            val next = runs.getOrNull(k)
            if (words != null && written in VERB_PREFIXES && r.lettersEnd == r.end && next != null && next.lettersEnd >= 0 &&
                next.start == r.end + 1 && text[r.end] == ' '
            ) {
                val rest = fixed(next)
                if (words.joins(written, rest)) {
                    written = written + ZWNJ + rest
                    typedEnd = next.lettersEnd
                    k++
                }
            }
            val typed = text.substring(r.start, typedEnd)
            if (typed == written) continue
            out.append(text, copied, r.start)
            changes += MirzaOwnWords.Change(typed, written, out.length, tidy = true)
            out.append(written)
            copied = typedEnd
        }
        if (changes.isEmpty()) return Result(text, text, emptyList())
        out.append(text, copied, text.length)
        return Result(text, out.toString(), changes)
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
    private fun quoted(text: String): BooleanArray {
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
