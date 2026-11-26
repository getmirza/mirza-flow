package app.getmirza.keyboard.full

import android.content.Context

/**
 * The deterministic Persian writing rules of the persian-writing skill (`scripts/fa_lint.py` `fix_safe`, and the
 * matching rules of `scripts/persian_cleanup.py`), for text that does not go through the server cleanup: offline voice
 * text (plan WP A4, spec ب۲). Spec principle 3 decides every rule: changing a correct word is worse than leaving an
 * error, so a rule acts only on positive evidence and anything unsure stays as it is.
 *
 * Never touched (review A4-1): web addresses, e-mail addresses, any run of characters with a Latin letter, a digit,
 * «@» or Arabic vowel marks (identifiers, numbers, phone numbers, Arabic text), and text in quotes «…» "…" “…”.
 *
 * Rules, outside those spans:
 * 1. Arabic «ي ك ى» → Persian «ی ک ی».
 * 2. Half-space joins (review A4-2), each only when the joined form is a word of the keyboard's Persian word list
 *    ([Words], `assets/persian_words.tsv`) with its half-space in that place:
 *    - «می / نمی» + verb («می روم» → «می‌روم»), and the next word alone must not be much more common than the verb
 *      ([MARGIN]): then «می / نمی» may be a noun before it («نمی روی شیشه»: moisture on the glass).
 *    - plural «های / هایی», and «ها» only when a Persian word follows (at the end of a clause it is the «ها» of
 *      emphasis: «بیا ها»).
 *    - «ام ات اش ای اید اند» after a word ending in «ه», not after «به که چه نه سه آنچه اینکه گه».
 *    Without the word list nothing is joined.
 * 3. Latin «? , ;» after Persian → «؟ ، ؛»; no space between a Persian letter and «، ؛ ؟ !»; one space after «، ؛»
 *    before a Persian letter; one space where a Persian letter meets a run of spaces.
 *
 * Left out on purpose, because each can change a correct word: digits of any kind (phone numbers, identifiers),
 * «ة أ إ ؤ» mapping («تأثیر», «مؤسسه» are correct), «ه‌ی» → «هٔ» (both are correct), «تر / ترین» («تر و تازه»),
 * compound verbs («در گرفت» with the preposition), enclitics after any letter, collapsing repeated letters («ههه»),
 * missing tanvin («لطفا»: the keyboard's own words have none), and the spell checker.
 *
 * [tidy] returns the text with the original and each changed stretch ([Result.changes]), so one changed word or the
 * whole result can be restored (review A4-4; the same [MirzaOwnWords.Change] shape as the restore after «مرتب کن»).
 * Pure Kotlin apart from [Words.install]; idempotent.
 */
object PersianTidy {
    private const val ZWNJ = '‌'
    private const val FA = "[\\u0621-\\u063A\\u0641-\\u064A\\u067E\\u0686\\u0698\\u06A9\\u06AF\\u06C0\\u06CC]"
    /** A character that belongs to a word: letters, vowel marks and the half-space. */
    private const val W = "[\\p{L}\\p{M}\\u200c]"

    /** How much more common (word-list score, a log scale) the word after «می / نمی» may be than the joined verb. */
    const val MARGIN = 60

    private val LETTERS = mapOf('ي' to 'ی', 'ك' to 'ک', 'ى' to 'ی')

    /** Quoted text, kept as said. */
    private val QUOTED = Regex("«[^«»\\n]*»|\"[^\"\\n]*\"|“[^”\\n]*”")
    /** A run without spaces that holds something literal: Latin letters, any digit, «@», «://», Arabic vowel marks. */
    private val LITERAL = Regex("\\S*(?:[A-Za-z\\p{Nd}@]|://|[\\u064B-\\u065F\\u0670])\\S*")
    private const val PLACEHOLDER = '\uE000'
    private const val PLACEHOLDERS = 0x1900 // U+E000..U+F8FF, the private use area

    private val PERSIAN_WORD = Regex("$FA(?:$FA|$ZWNJ)*")
    private val VERB_PREFIXES = setOf("می", "نمی")
    private val PLURALS = setOf("ها", "های", "هایی")
    private val ENCLITICS = setOf("ام", "ات", "اش", "ای", "اید", "اند")
    private val ENCLITIC_SKIP = setOf("به", "که", "چه", "نه", "سه", "آنچه", "اینکه", "گه")

    private val QUESTION = Regex("(?<=$FA|$ZWNJ) *\\?")
    private val COMMA = Regex("(?<=$FA) *, *(?=$FA)")
    private val SEMICOLON = Regex("(?<=$FA) *; *(?=$FA)")
    private val SPACE_BEFORE = Regex("(?<=$FA) +([،؛؟!])")
    private val SPACE_AFTER = Regex("([،؛])(?=$FA)")
    private val DOUBLE_SPACE = Regex("(?<=$FA)  +(?=\\S)|(?<=\\S)  +(?=$FA)")

    /** The words with a half-space and the words that may follow «می / نمی», with their word-list scores. */
    class Words private constructor(private val scores: Map<String, Int>) {
        fun score(word: String): Int = scores[word] ?: 0

        companion object {
            /** Lines "word<TAB>score" (`persian_words.tsv`); a score of 1 or less means the word is never offered. */
            fun parse(text: String): Words {
                val all = HashMap<String, Int>()
                for (line in text.lineSequence()) {
                    val tab = line.indexOf('\t')
                    if (tab <= 0) continue
                    val score = line.substring(tab + 1).trim().toIntOrNull() ?: continue
                    if (score > 1) all[line.substring(0, tab)] = score
                }
                val kept = HashMap<String, Int>()
                for ((word, score) in all) {
                    val z = word.indexOf(ZWNJ)
                    if (z < 0) continue
                    kept[word] = score
                    if (word.substring(0, z) in VERB_PREFIXES) {
                        val rest = word.substring(z + 1)
                        all[rest]?.let { kept[rest] = it }
                    }
                }
                return Words(kept)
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
     * [text] is what is written; [original] is what the model said; each change holds the original words ([typed]) of
     * one changed stretch of [text] ([written] at [MirzaOwnWords.Change.start] in [text]).
     */
    data class Result(val original: String, val text: String, val changes: List<MirzaOwnWords.Change>) {
        /** [text] with only [change] put back as it was said. */
        fun restore(change: MirzaOwnWords.Change): String = text.replaceRange(change.start, change.end, change.typed)
    }

    fun tidy(text: String, words: Words? = Words.installed): Result {
        val out = rewrite(text, words)
        return Result(text, out, if (out == text) emptyList() else changes(text, out))
    }

    private fun rewrite(text: String, words: Words?): String {
        if (text.isEmpty() || text.any { it in '\uE000'..'\uF8FF' }) return text
        // Literal spans become one placeholder character each, so no rule sees into them.
        val kept = ArrayList<String>()
        fun hide(s: String, r: Regex) = r.replace(s) { m ->
            if (kept.size == PLACEHOLDERS) m.value else { kept += m.value; (PLACEHOLDER + kept.size - 1).toString() }
        }
        var t = hide(hide(text, QUOTED), LITERAL)
        if (kept.size == PLACEHOLDERS) return text
        t = buildString(t.length) { t.forEach { append(LETTERS[it] ?: it) } }
        t = QUESTION.replace(t, "؟")
        t = COMMA.replace(t, "، ")
        t = SEMICOLON.replace(t, "؛ ")
        t = SPACE_BEFORE.replace(t, "$1")
        t = SPACE_AFTER.replace(t, "$1 ")
        t = DOUBLE_SPACE.replace(t, " ")
        // Joins last: the spacing rules above can only ever make a gap a single space once, so a second pass joins
        // nothing new (idempotent).
        if (words != null) t = join(t, words)
        // A literal span may hold a quote's placeholder ("…"@example.com), so put spans back inside out.
        fun show(s: String): String = buildString(s.length) {
            s.forEach { c -> if (c in '\uE000'..'\uF8FF') append(show(kept[c - PLACEHOLDER])) else append(c) }
        }
        return show(t)
    }

    /** Words split by single spaces; a pair joins with a half-space when [joins] says so, until no pair joins. */
    private fun join(t: String, words: Words): String {
        // parts alternate: text before the first word, a word, the gap after it, the next word, ...
        val parts = ArrayList<String>()
        var last = 0
        val all = Regex(W + "+").findAll(t).toList()
        for (m in all) { parts += t.substring(last, m.range.first); parts += m.value; last = m.range.last + 1 }
        parts += t.substring(last)
        var i = 1
        while (i + 2 < parts.size) {
            val a = parts[i]
            val b = parts[i + 2]
            val next = if (i + 4 < parts.size && parts[i + 3] == " ") parts[i + 4] else null
            if (parts[i + 1] == " " && joins(a, b, next, words)) {
                parts[i] = a + ZWNJ + b
                parts.removeAt(i + 1)
                parts.removeAt(i + 1)
                if (i > 1) i -= 2 // the longer word may now join the word before it
            } else {
                i += 2
            }
        }
        return parts.joinToString("")
    }

    private fun joins(a: String, b: String, next: String?, words: Words): Boolean {
        if (!PERSIAN_WORD.matches(a) || !PERSIAN_WORD.matches(b)) return false
        val joined = words.score(a + ZWNJ + b)
        if (joined <= 1) return false
        return when {
            a in VERB_PREFIXES -> joined + MARGIN >= words.score(b)
            b in PLURALS -> b != "ها" || (next != null && PERSIAN_WORD.matches(next))
            b in ENCLITICS -> a.endsWith('ه') && a !in ENCLITIC_SKIP
            else -> false
        }
    }

    /** Characters the rules swap one for one. */
    private fun swapped(from: Char, to: Char) = LETTERS[from] == to || (from == ' ' && to == ZWNJ) ||
        (from == '?' && to == '؟') || (from == ',' && to == '،') || (from == ';' && to == '؛')

    /**
     * The changed stretches of [out] against [text]. The rules only swap characters ([swapped]) and add or drop
     * spaces, so one walk lines the two up; each change grows to the whole words around it. If the walk ever fails,
     * the whole text is one change.
     */
    private fun changes(text: String, out: String): List<MirzaOwnWords.Change> {
        val from = IntArray(out.length + 1) { -1 } // the index in text where each index of out was first reached
        val edits = ArrayList<IntRange>() // ranges of out (start..end exclusive as first..last+1)
        var i = 0
        var j = 0
        while (i < text.length || j < out.length) {
            if (from[j] < 0) from[j] = i
            when {
                i < text.length && j < out.length && text[i] == out[j] -> { i++; j++ }
                i < text.length && j < out.length && swapped(text[i], out[j]) -> { edits += j..j + 1; i++; j++ }
                i < text.length && text[i] == ' ' -> { edits += j..j; i++ }
                j < out.length && out[j] == ' ' -> { edits += j..j + 1; j++ }
                else -> return listOf(MirzaOwnWords.Change(text, out, 0))
            }
        }
        if (from[out.length] < 0) from[out.length] = text.length
        val spans = ArrayList<IntArray>()
        for (e in edits) {
            var s = e.first
            while (s > 0 && !out[s - 1].isWhitespace()) s--
            var end = e.last
            while (end < out.length && !out[end].isWhitespace()) end++
            val prev = spans.lastOrNull()
            if (prev != null && s <= prev[1]) prev[1] = maxOf(prev[1], end) else spans += intArrayOf(s, end)
        }
        return spans.map { (s, e) -> MirzaOwnWords.Change(text.substring(from[s], from[e]), out.substring(s, e), s) }
    }
}
