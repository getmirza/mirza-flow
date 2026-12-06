package app.getmirza.qalam

/**
 * Whether a cleanup or rewrite answer still holds the person's text (owner, 27 Nov 2026: a long dictation came back
 * from cleanup with almost nothing left). An answer that fails here is never written by itself: the server's answer
 * was cut, it summarised, or it left a part out.
 *
 * - Blank: never enough.
 * - Under [SHORT_MIN_WORDS] words: not judged further; a self-correction may rightly halve one sentence.
 * - Under [MIN_WORDS] words: at least [SHORT_SHARE] of the count of words.
 * - From [MIN_WORDS] words: at least [MIN_SHARE] of the count of words, and (P0 review 1: the server's token limit
 *   cuts the end, and a count lets a cut at 61% or a dropped paragraph through) the person's own words, in their
 *   order, are still there: [PART_SHARE] of each of [PARTS] equal parts of the text, and [TAIL_KEPT] of its last
 *   [TAIL] words at the end of the answer.
 *
 * A wrong "not enough" is safe: the raw text is written and the person is told.
 */
object KeptWords {
    const val MIN_WORDS = 20
    const val MIN_SHARE = 0.6
    const val SHORT_MIN_WORDS = 8
    const val SHORT_SHARE = 0.5
    const val PARTS = 5
    const val PART_SHARE = 0.4
    const val TAIL = 6
    const val TAIL_KEPT = 3
    /** The end of the answer, where the person's last words must be: this share of its words, at least 2 × [TAIL]. */
    const val TAIL_REACH = 0.15

    // A half-space separates like a space, so joining «می خوام» into «می‌خوام» does not count as a lost word.
    private val gap = Regex("[\\s\\u200c]+")

    /** Sounds a cleanup rightly removes: not counted among the person's last words. */
    private val fillers = setOf("ا", "اه", "ام", "اوم", "خب", "یعنی", "چیز")

    /**
     * Spoken structure commands and self-correction cues (owner, 6 Dec 2026: a dictation full of them was refused
     * although the cleanup was right). The cleanup turns the commands into line breaks and numbered lists and drops
     * the cues, so these words, when they stand in the RAW text, are not counted as lost. What a person struck out
     * after a cue is not modelled. Each phrase is written as the words are compared (letters only, half-space = gap).
     */
    private val commandPhrases = listOf(
        "اینتر", "خط بعد", "خط بعدی", "برو خط بعدی", "پاراگراف بعد", "پاراگراف بعدی", "برو پاراگراف بعدی",
        "پاراگراف جدید", "این پاراگراف بعدیه", "فهرست",
        "دوباره می گم", "دوباره میگم", "اینو دوباره", "از اول", "نه صبر کن", "ببخشید", "منظورم",
    ).map { it.split(' ') }

    /** «تاپیک اول», «موضوع دوم», «پاراگراف سوم»: a list or paragraph word and its ordinal, with what may follow. */
    private val listHeads = setOf("تاپیک", "موضوع", "پاراگراف")
    private val ordinals = setOf("اول", "دوم", "سوم", "چهارم", "پنجم", "ششم", "هفتم", "هشتم", "نهم", "دهم")
    private val ordinalTails = setOf("بنویس", "که", "بذار", "هم")

    /** A bare ordinal that counts only directly before a list or paragraph word («یک پاراگراف سوم»). */
    private val bareOrdinals = ordinals + setOf("یک", "دو", "سه", "چهار", "پنج")

    /** The compared words of the raw text without the command words above (one place, like [fillers]). */
    private fun withoutCommands(said: List<String>): List<String> {
        val out = ArrayList<String>(said.size)
        var i = 0
        while (i < said.size) {
            val phrase = commandPhrases.filter { p -> p.indices.all { i + it < said.size && said[i + it] == p[it] } }.maxByOrNull { it.size }
            when {
                phrase != null -> i += phrase.size
                said[i] in listHeads && i + 1 < said.size && said[i + 1] in ordinals -> {
                    i += 2
                    while (i < said.size && said[i] in ordinalTails) i++
                }
                said[i] in bareOrdinals && i + 1 < said.size && said[i + 1] in listHeads -> i++
                else -> out += said[i++]
            }
        }
        return out
    }

    fun count(text: String): Int = text.split(gap).count { it.isNotEmpty() }

    /** The words as compared: letters and digits only, one form for «ي/ی», «ك/ک» and every kind of digit. */
    private fun words(text: String): List<String> = text.split(gap).map { word ->
        buildString {
            for (c in word) when {
                c == 'ي' -> append('ی')
                c == 'ك' -> append('ک')
                c.isDigit() -> append('0' + Character.digit(c, 10))
                c.isLetter() -> append(c.lowercaseChar())
            }
        }
    }.filter { it.isNotEmpty() }

    fun enough(original: String, answer: String): Boolean {
        if (answer.isBlank()) return original.isBlank()
        val count = count(original)
        if (count < SHORT_MIN_WORDS) return true
        val spoken = words(original)
        val said = withoutCommands(spoken)
        // Only commands were said: there is nothing to compare, so no answer can show that the text was kept.
        if (said.isEmpty() && spoken.isNotEmpty()) return false
        // The path is chosen by the raw count; the share is of the words that are not commands.
        val own = count - (spoken.size - said.size)
        if (count < MIN_WORDS) return count(answer) >= SHORT_SHARE * own
        if (count(answer) < MIN_SHARE * own) return false
        val written = words(answer)
        val at = keptAt(said, written)
        for (part in 0 until PARTS) {
            val from = said.size * part / PARTS
            val to = said.size * (part + 1) / PARTS
            if ((from until to).count { at[it] >= 0 } < PART_SHARE * (to - from)) return false
        }
        // The last words: each once, fillers aside, looked for no further back than 2 × TAIL words (a text that
        // ends on one word said many times has one last word, not words from its start).
        val last = said.indices.reversed().take(2 * TAIL).filter { said[it] !in fillers }.distinctBy { said[it] }.take(TAIL)
        val end = written.size - maxOf(2 * TAIL, (TAIL_REACH * written.size).toInt())
        return last.count { at[it] >= end } >= minOf(TAIL_KEPT, last.size)
    }

    /**
     * For each word of [said], its place in [written] or -1: the longest run of words both have in the same order,
     * each matched as early as it can be (so the end of a cut answer is never taken for the end of the text). Runs
     * once per answer, off the typing path; 1,500 words by 1,500 take a few milliseconds.
     */
    private fun keptAt(said: List<String>, written: List<String>): IntArray {
        val common = Array(said.size + 1) { ShortArray(written.size + 1) }
        for (i in said.indices.reversed()) for (j in written.indices.reversed()) {
            common[i][j] = if (said[i] == written[j]) (common[i + 1][j + 1] + 1).toShort() else maxOf(common[i + 1][j], common[i][j + 1])
        }
        val at = IntArray(said.size) { -1 }
        var i = 0
        var j = 0
        while (i < said.size && j < written.size) when {
            said[i] == written[j] -> at[i++] = j++
            common[i + 1][j] >= common[i][j + 1] -> i++
            else -> j++
        }
        return at
    }
}
