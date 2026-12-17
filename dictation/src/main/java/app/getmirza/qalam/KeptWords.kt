package app.getmirza.qalam

import kotlin.math.ceil

/**
 * Whether a cleanup or rewrite answer still holds the person's text (owner, 27 Nov 2026: a long dictation came back
 * from cleanup with almost nothing left). An answer that fails here is never written by itself: the server's answer
 * was cut, it summarised, or it left a part out.
 *
 * - Blank: never enough.
 * - Unmodified text under [SHORT_MIN_WORDS] words: not judged further; a self-correction may rightly halve a sentence.
 * - Dropped spoken delete commands («این جمله رو پاک کن», «حذفش کن», «ولش کن», «بیخیال», etc.) and the adjacent
 *   stretch they deleted (bounded backward/forward) are exempted before checking the remaining words.
 * - Remaining words under [MIN_WORDS]: at least [SHORT_SHARE] of remaining words matched AND written.
 * - Remaining words from [MIN_WORDS]: at least [MIN_SHARE] written words, [PART_SHARE] of each of [PARTS] equal parts
 *   of remaining words, and [TAIL_KEPT] of its last [TAIL] words at the end of the answer.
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
    /** [sane]: under this share of the person's words in the answer, it is not their text. */
    const val SANE_SHARE = 0.15
    private const val DELETE_REACH_BACK = 50
    private const val DELETE_REACH_FORWARD = 4

    // A half-space separates like a space, so joining «می خوام» into «می‌خوام» does not count as a lost word.
    private val gap = Regex("[\\s\\u200c]+")
    private val whitespace = Regex("\\s+")

    /** Sounds a cleanup rightly removes: not counted among the person's last words. */
    private val fillers = setOf("ا", "اه", "ام", "اوم", "خب", "یعنی", "چیز")

    /**
     * Spoken structure commands and self-correction cues (owner, 6 Dec 2026: a dictation full of them was refused
     * although the cleanup was right). The cleanup turns the commands into line breaks and numbered lists and drops
     * the cues, so these words, when they stand in the RAW text, are not counted as lost.
     */
    private val commandPhrases = listOf(
        "اینتر", "خط بعد", "خط بعدی", "برو خط بعدی", "پاراگراف بعد", "پاراگراف بعدی", "برو پاراگراف بعدی",
        "پاراگراف جدید", "این پاراگراف بعدیه", "فهرست",
        "دوباره می گم", "دوباره میگم", "اینو دوباره", "از اول", "نه صبر کن", "ببخشید", "منظورم",
    ).map { it.split(' ') }

    /**
     * Spoken delete commands (owner, 7 Dec 2026: when the user asks us to delete, we must delete rather than handing
     * back the raw text with «پاک کن» in it). Multi-word phrases preserve normalized ZWNJ-split words like «بی خیال».
     */
    private val deletePhrases = listOf(
        "پاک کن", "پاک کنید", "پاکش کن", "پاکش کنید", "پاکشون کن",
        "حذف کن", "حذف کنید", "حذفش کن", "حذفش کنید", "حذفشون کن",
        "ولش کن", "بیخیال", "بی خیال", "delete that", "scratch that",
    ).map { it.split(' ') }

    /** Words right before «پاک کن» that mark it as the noun (an eraser), not a delete command. */
    private val eraserBefore = setOf("مداد", "یه", "یک", "تخته", "شیشه", "تا")

    /** «تاپیک اول», «موضوع دوم», «پاراگراف سوم»: a list or paragraph word and its ordinal, with what may follow. */
    private val listHeads = setOf("تاپیک", "موضوع", "پاراگراف")
    private val ordinals = setOf("اول", "دوم", "سوم", "چهارم", "پنجم", "ششم", "هفتم", "هشتم", "نهم", "دهم")
    private val ordinalTails = setOf("بنویس", "که", "بذار", "هم")

    /** A bare ordinal that counts only directly before a list or paragraph word («یک پاراگراف سوم»). */
    private val bareOrdinals = ordinals + setOf("یک", "دو", "سه", "چهار", "پنج")

    private class TokenList(val words: List<String>, val joinedBefore: BooleanArray)

    private fun normalizePart(part: CharSequence): String = buildString {
        for (c in part) when {
            c == 'ي' -> append('ی')
            c == 'ك' -> append('ک')
            c.isDigit() -> append('0' + Character.digit(c, 10))
            c.isLetter() -> append(c.lowercaseChar())
        }
    }

    /** Extract normalized words and mark each sub-word joined by ZWNJ to the preceding sub-word («پاک‌کن»). */
    private fun wordsWithZwnj(text: String): TokenList {
        val out = ArrayList<String>()
        val joined = ArrayList<Boolean>()
        for (token in text.split(whitespace)) {
            if (token.isEmpty()) continue
            var firstInToken = true
            for (sub in token.split('\u200c')) {
                val norm = normalizePart(sub)
                if (norm.isNotEmpty()) {
                    out += norm
                    joined += !firstInToken
                    firstInToken = false
                }
            }
        }
        return TokenList(out, joined.toBooleanArray())
    }

    /** Strip spoken layout/structure commands while keeping ZWNJ boundary metadata aligned with each word. */
    private fun withoutCommands(tokens: TokenList): TokenList {
        val said = tokens.words
        val out = ArrayList<String>(said.size)
        val joined = ArrayList<Boolean>(said.size)
        var i = 0
        while (i < said.size) {
            val phrase = commandPhrases
                .filter { p -> p.indices.all { i + it < said.size && said[i + it] == p[it] } }
                .maxByOrNull { it.size }
            when {
                phrase != null -> i += phrase.size
                said[i] in listHeads && i + 1 < said.size && said[i + 1] in ordinals -> {
                    i += 2
                    while (i < said.size && said[i] in ordinalTails) i++
                }
                said[i] in bareOrdinals && i + 1 < said.size && said[i + 1] in listHeads -> i++
                else -> {
                    out += said[i]
                    joined += tokens.joinedBefore[i]
                    i++
                }
            }
        }
        return TokenList(out, joined.toBooleanArray())
    }

    fun count(text: String): Int = text.split(gap).count { it.isNotEmpty() }

    /** The words as compared: letters and digits only, one form for «ي/ی», «ك/ک» and every kind of digit. */
    private fun words(text: String): List<String> = text.split(gap).map(::normalizePart).filter { it.isNotEmpty() }

    /**
     * Find words in [said] exempted by dropped spoken delete commands: the dropped command occurrence itself, up to
     * [DELETE_REACH_BACK] dropped words before it (stopping at two matched words within a three-word window), and up to
     * [DELETE_REACH_FORWARD] contiguous dropped words immediately after it. Matched words (`at[k] >= 0`) are never
     * exempted.
     */
    private fun deleteExemptMask(tokens: TokenList, at: IntArray): BooleanArray {
        val said = tokens.words
        val joinedBefore = tokens.joinedBefore
        val exempt = BooleanArray(said.size)
        for (i in said.indices) {
            val phrase = deletePhrases
                .filter { p -> i + p.size <= said.size && p.indices.all { k -> said[i + k] == p[k] } }
                .maxByOrNull { it.size }
                ?: continue
            val before = said.getOrNull(i - 1)
            if (phrase[0] == "پاک" && (before in eraserBefore || (phrase.size > 1 && joinedBefore[i + 1]))) continue
            val cmdEnd = i + phrase.size
            // The command itself was executed only when all of its tokens were dropped from the answer.
            if (!(i until cmdEnd).all { at[it] == -1 }) continue

            for (k in i until cmdEnd) exempt[k] = true

            var k = i - 1
            val backStop = maxOf(0, i - DELETE_REACH_BACK)
            while (k >= backStop && at[k] == -1) {
                exempt[k] = true
                k--
            }

            var f = cmdEnd
            val fwdStop = minOf(said.size, cmdEnd + DELETE_REACH_FORWARD)
            while (f < fwdStop && at[f] == -1) {
                exempt[f] = true
                f++
            }
        }
        return exempt
    }

    fun enough(original: String, answer: String): Boolean {
        if (answer.isBlank()) return original.isBlank()
        // SHORT_MIN_WORDS applies only to unmodified raw inputs (short self-corrections), never to post-delete leftovers.
        if (count(original) < SHORT_MIN_WORDS) return true
        val spoken = wordsWithZwnj(original)
        val tokens = withoutCommands(spoken)
        val said = tokens.words
        // Only commands were said: there is nothing to compare, so no answer can show that the text was kept.
        if (said.isEmpty() && spoken.words.isNotEmpty()) return false
        val written = words(answer)
        val at = keptAt(said, written)
        val exempt = deleteExemptMask(tokens, at)
        val rem = said.indices.filter { !exempt[it] }
        if (rem.isEmpty()) return false

        if (rem.size < MIN_WORDS) {
            val remKept = rem.count { at[it] >= 0 }
            val needed = ceil(SHORT_SHARE * rem.size).toInt()
            return remKept >= needed && written.size >= SHORT_SHARE * rem.size
        }

        if (written.size < MIN_SHARE * rem.size) return false
        for (part in 0 until PARTS) {
            val from = rem.size * part / PARTS
            val to = rem.size * (part + 1) / PARTS
            if ((from until to).count { at[rem[it]] >= 0 } < PART_SHARE * (to - from)) return false
        }
        // The last words of remaining content: each once, fillers aside, looked for no further back than 2 × TAIL words.
        return endKept(said, rem, at, written.size)
    }

    /**
     * Whether the server's answer for a dictation may be written (owner, 17 Dec 2026: «substantial semantic and
     * structural rewrites are possible»; the strict [enough] refused «به محمد بگو بیاد» for a change of mind, 4 of 14
     * words). The server judges its own rewrite now; this is only the net under it, for an answer that is clearly
     * broken:
     *
     * - Blank: never.
     * - A text under [SHORT_MIN_WORDS] words: any answer that is not blank.
     * - Else, of the person's words (spoken commands, and what a spoken delete command took out, aside): at least
     *   [SANE_SHARE] of them are in the answer in their order (another language, an answer about something else, a
     *   summary), and [TAIL_KEPT] of the last [TAIL] at its end (an answer cut short), as in [enough].
     *
     * A dropped or rewritten beginning or middle is the server's to judge. A wrong "no" is safe: the raw text is written.
     */
    fun sane(original: String, answer: String): Boolean {
        if (answer.isBlank()) return original.isBlank()
        if (count(original) < SHORT_MIN_WORDS) return true
        val spoken = wordsWithZwnj(original)
        val tokens = withoutCommands(spoken)
        val said = tokens.words
        if (said.isEmpty()) return false
        val written = words(answer)
        val at = keptAt(said, written)
        val exempt = deleteExemptMask(tokens, at)
        val rem = said.indices.filter { !exempt[it] }
        if (rem.isEmpty()) return false
        if (rem.count { at[it] >= 0 } < ceil(SANE_SHARE * rem.size).toInt()) return false
        return endKept(said, rem, at, written.size)
    }

    /** The last words of [rem], the person's words that count: each once, fillers aside, looked for at the end of the answer. */
    private fun endKept(said: List<String>, rem: List<Int>, at: IntArray, writtenSize: Int): Boolean {
        val last = rem.asReversed().take(2 * TAIL).filter { said[it] !in fillers }.distinctBy { said[it] }.take(TAIL)
        val end = writtenSize - maxOf(2 * TAIL, (TAIL_REACH * writtenSize).toInt())
        // A word that is not in the answer (-1) is never at its end, also when the answer is shorter than the reach.
        return last.count { at[it] >= maxOf(end, 0) } >= minOf(TAIL_KEPT, last.size)
    }

    /**
     * For each word of [said], its place in [written] or -1: the longest run of words both have in the same order,
     * each matched as early as it can be (so the end of a cut answer is never taken for the end of the text).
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
