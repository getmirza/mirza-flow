package app.getmirza.keyboard.full

/**
 * Word-level restore after «مرتب کن» (spec ص۴, principle 3, work package V2; owner: "every changed word restorable alone
 * with one tap, plus one button for the whole text"). Pure logic, memory only; the service never logs or sends a word
 * from here.
 *
 * [changes] compares the text before and after the server's tidy word by word and gives one [MirzaOwnWords.Change] per
 * changed stretch: the tidy words written ([MirzaOwnWords.Change.written], at their place in the tidy text) and the
 * person's words they replaced ([MirzaOwnWords.Change.typed]). The service records them as own words, so the cursor
 * on a changed word offers the person's word on the strip and one tap restores only that stretch (the A3 mechanism).
 *
 * Words are runs of [MirzaOwnWords.isWordChar] (the half-space is part of a word); every other non-space character is
 * a token of its own; spaces only separate. Tokens are compared exactly, so «علي» and «علی», «می خوام» and «می‌خوام»
 * differ; a changed stretch is then split into words that agree apart from spelling. A stretch that adds or drops words alone (a comma added, «خب» dropped) takes the word before it (or after it
 * at the start), and a stretch glued to a letter takes that word too, so each written stretch stands alone.
 */
object MirzaTidyDiff {
    private class Token(val text: String, val start: Int, val end: Int)

    /** Changed stretches with indexes into the two token lists: raw [ra, rb), tidy [ta, tb). */
    private data class Hunk(var ra: Int, var rb: Int, var ta: Int, var tb: Int)

    /**
     * The comparison is skipped when it would keep more than this many numbers (memory and time; about 500 changed
     * tokens); «برگردان» still restores the whole text. V2b: it grows with the changes, not with the text's length, so a
     * long field with few changes keeps its word records (emulator: a 3,643-character field kept none).
     */
    const val MAX_CELLS = 250_000

    /** The most tokens on one side of a pair found by spelling ([add]). */
    private const val SPLIT_MAX = 3

    /** The changes from [raw] to [tidy], [tidy] starting at field offset [offset]; empty when nothing changed or too long. */
    fun changes(raw: String, tidy: String, offset: Int = 0): List<MirzaOwnWords.Change> {
        val a = tokens(raw)
        val b = tokens(tidy)
        val hunks = expand(hunks(a, b) ?: return emptyList(), a, b, tidy)
        return hunks.mapNotNull { h ->
            if (h.ra == h.rb || h.ta == h.tb) return@mapNotNull null
            val typed = raw.substring(a[h.ra].start, a[h.rb - 1].end)
            val written = tidy.substring(b[h.ta].start, b[h.tb - 1].end)
            if (typed == written) null else MirzaOwnWords.Change(typed, written, offset + b[h.ta].start, tidy = true)
        }
    }

    private fun tokens(s: String): List<Token> {
        val out = ArrayList<Token>()
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            val n = Character.charCount(cp)
            when {
                Character.isWhitespace(cp) || Character.isSpaceChar(cp) -> i += n
                MirzaOwnWords.isWordChar(cp) -> {
                    var j = i + n
                    while (j < s.length && MirzaOwnWords.isWordChar(s.codePointAt(j))) j += Character.charCount(s.codePointAt(j))
                    out += Token(s.substring(i, j), i, j)
                    i = j
                }
                else -> {
                    val j = graphemeEnd(s, i + n, cp)
                    out += Token(s.substring(i, j), i, j)
                    i = j
                }
            }
        }
        return out
    }

    /**
     * The end of the character that starts with [first] and goes on at [from] (V2 review 1, finding 5): marks, variation
     * selectors, skin tones and tags, a joiner with what it joins, a flag's second half. A change never splits one.
     */
    private fun graphemeEnd(s: String, from: Int, first: Int): Int {
        var j = from
        if (first in 0x1F1E6..0x1F1FF && j < s.length && s.codePointAt(j) in 0x1F1E6..0x1F1FF) j += 2
        while (j < s.length) {
            val cp = s.codePointAt(j)
            val extend = cp in 0xFE00..0xFE0F || cp in 0xE0100..0xE01EF || cp in 0x1F3FB..0x1F3FF || cp in 0xE0020..0xE007F ||
                when (Character.getType(cp).toByte()) {
                    Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK, Character.ENCLOSING_MARK -> true
                    else -> false
                }
            j += when {
                extend -> Character.charCount(cp)
                cp == 0x200D && j + 1 < s.length -> 1 + Character.charCount(s.codePointAt(j + 1))
                else -> return j
            }
        }
        return j
    }

    /** The stretches between the longest common token sequence; null when too long to compare. */
    private fun hunks(a: List<Token>, b: List<Token>): List<Hunk>? {
        var p = 0
        while (p < a.size && p < b.size && a[p].text == b[p].text) p++
        var s = 0
        while (s < a.size - p && s < b.size - p && a[a.size - 1 - s].text == b[b.size - 1 - s].text) s++
        val n = a.size - p - s
        val m = b.size - p - s
        if (n == 0 && m == 0) return emptyList()
        // Shortest edit script of the middle (Myers): time and memory grow with the number of changed tokens d.
        // fronts[d][k + d]: the furthest i on diagonal k = i - j after d changes.
        fun same(i: Int, j: Int) = a[p + i].text == b[p + j].text
        val fronts = ArrayList<IntArray>()
        var cells = 0L
        var d = 0
        while (true) {
            cells += 2 * d + 1
            if (cells > MAX_CELLS) return null
            val prev = fronts.lastOrNull()
            val front = IntArray(2 * d + 1)
            var done = false
            for (k in -d..d step 2) {
                var i = when {
                    d == 0 -> 0
                    k == -d || k != d && prev!![k - 1 + d - 1] < prev[k + 1 + d - 1] -> prev!![k + 1 + d - 1]
                    else -> prev!![k - 1 + d - 1] + 1
                }
                var j = i - k
                while (i < n && j < m && same(i, j)) { i++; j++ }
                front[k + d] = i
                if (i >= n && j >= m) done = true
            }
            fronts.add(front)
            if (done) break
            d++
        }
        // Back from the end: the common tokens, last first.
        val common = ArrayList<Int>() // pairs i, j
        var i = n
        var j = m
        for (e in d downTo 1) {
            val prev = fronts[e - 1]
            val k = i - j
            val down = k == -e || k != e && prev[k - 1 + e - 1] < prev[k + 1 + e - 1]
            val pk = if (down) k + 1 else k - 1
            val pi = prev[pk + e - 1]
            val pj = pi - pk
            val si = if (down) pi else pi + 1
            while (i > si && j > (if (down) pj + 1 else pj)) { i--; j--; common.add(j); common.add(i) }
            i = pi
            j = pj
        }
        while (i > 0 && j > 0) { i--; j--; common.add(j); common.add(i) }
        val out = ArrayList<Hunk>()
        var hi = 0
        var hj = 0
        for (c in common.size - 2 downTo 0 step 2) {
            val ci = common[c + 1]
            val cj = common[c]
            if (hi < ci || hj < cj) add(out, Hunk(p + hi, p + ci, p + hj, p + cj), a, b)
            hi = ci + 1
            hj = cj + 1
        }
        if (hi < n || hj < m) add(out, Hunk(p + hi, p + n, p + hj, p + m), a, b)
        return out
    }

    /**
     * Splits a changed stretch into the smallest pairs whose letters agree once spelling is set aside («علي» and «علی»,
     * «می خوام» and «می‌خوام»), so each word restores alone; what is left pairs word by word when both sides have as many
     * words («علي كتاب» → «علی کتاب»), else it stays one stretch.
     */
    private fun add(out: MutableList<Hunk>, h: Hunk, a: List<Token>, b: List<Token>) {
        var i = h.ra
        var j = h.ta
        outer@ while (i < h.rb && j < h.tb) {
            for (size in 2..2 * SPLIT_MAX) for (di in 1..minOf(SPLIT_MAX, size - 1)) {
                val dj = size - di
                if (dj > SPLIT_MAX || i + di > h.rb || j + dj > h.tb) continue
                if (key(a, i, i + di) == key(b, j, j + dj)) {
                    out += Hunk(i, i + di, j, j + dj)
                    i += di; j += dj
                    continue@outer
                }
            }
            break
        }
        // As many words on both sides: word x pairs with word x; punctuation between them stays its own stretch, which
        // [expand] joins to the word it is glued to («سلام سلام» → «سلام، سلام‌ها.»).
        val rw = (i until h.rb).filter { isWord(a[it]) }
        val tw = (j until h.tb).filter { isWord(b[it]) }
        if (rw.isEmpty() || rw.size != tw.size) {
            if (i < h.rb || j < h.tb) out += Hunk(i, h.rb, j, h.tb)
            return
        }
        var pr = i
        var pt = j
        for (x in rw.indices) {
            if (pr < rw[x] || pt < tw[x]) out += Hunk(pr, rw[x], pt, tw[x])
            out += Hunk(rw[x], rw[x] + 1, tw[x], tw[x] + 1)
            pr = rw[x] + 1
            pt = tw[x] + 1
        }
        if (pr < h.rb || pt < h.tb) out += Hunk(pr, h.rb, pt, h.tb)
    }

    private fun isWord(t: Token): Boolean = MirzaOwnWords.isWordChar(t.text.codePointAt(0))

    /** Tokens joined, without half-spaces, joiners, tatweel or vowel marks, Arabic letters and digits as Persian. */
    private fun key(t: List<Token>, from: Int, to: Int): String {
        val sb = StringBuilder()
        for (x in from until to) for (c in t[x].text) {
            when {
                c == '\u200C' || c == '\u200D' || c == '\u0640' -> {}
                Character.getType(c) == Character.NON_SPACING_MARK.toInt() -> {}
                c == '\u064A' || c == '\u0649' -> sb.append('\u06CC')
                c == '\u0643' -> sb.append('\u06A9')
                c in '\u0660'..'\u0669' -> sb.append('\u06F0' + (c - '\u0660'))
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }

    /**
     * Grows each stretch over the matched neighbour until both sides have words and the written side stands alone; the
     * neighbours before and after a stretch are matched pairs, so both sides grow together. Overlapping stretches merge.
     */
    private fun expand(list: List<Hunk>, a: List<Token>, b: List<Token>, tidy: String): List<Hunk> {
        val hunks = list.toMutableList()
        var changed = true
        while (changed) {
            changed = false
            for (h in hunks) {
                val nonEmpty = h.ta < h.tb
                val glueLeft = nonEmpty && h.ra > 0 && h.ta > 0 && MirzaOwnWords.isWordChar(tidy.codePointBefore(b[h.ta].start))
                val end = if (nonEmpty) b[h.tb - 1].end else 0
                val glueRight = nonEmpty && h.rb < a.size && h.tb < b.size && end < tidy.length &&
                    MirzaOwnWords.isWordChar(tidy.codePointAt(end))
                val empty = h.ra == h.rb || h.ta == h.tb
                when {
                    glueLeft || empty && h.ra > 0 && h.ta > 0 -> { h.ra--; h.ta--; changed = true }
                    glueRight || empty && h.rb < a.size && h.tb < b.size -> { h.rb++; h.tb++; changed = true }
                }
            }
            var k = 0
            while (k + 1 < hunks.size) {
                val x = hunks[k]
                val y = hunks[k + 1]
                if (y.ra < x.rb || y.ta < x.tb) {
                    hunks[k] = Hunk(x.ra, maxOf(x.rb, y.rb), x.ta, maxOf(x.tb, y.tb))
                    hunks.removeAt(k + 1)
                    changed = true
                } else {
                    k++
                }
            }
        }
        return hunks
    }
}

/**
 * The last «مرتب کن» in a field, for «برگردان»: the person's text [before], the text now in its place ([after]) from
 * field offset [start], and the whole field as the keyboard verified it ([field], V2 review 1, finding 1). «برگردان»
 * needs the field to be exactly [field]; a restored word ([restored]) is followed only when the field read just before
 * it was exactly [field]. Any doubt ends «برگردان».
 */
class MirzaTidyUndo(val before: String, after: String, val start: Int, field: String) {
    var after: String? = after
        private set
    var field: String? = field
        private set


    /** [now] (the whole field from its start) is exactly the text the keyboard left there. */
    fun matches(now: CharSequence): Boolean = field != null && after != null && now.toString() == field

    /** The person restored one changed stretch, checked written in a field that read [read] just before. */
    fun restored(change: MirzaOwnWords.Change, read: CharSequence) {
        val now = after
        val whole = field
        val from = change.start - start
        val to = change.end - start
        if (now != null && whole == read.toString() && from >= 0 && to <= now.length &&
            now.regionMatches(from, change.written, 0, change.written.length)
        ) {
            after = now.substring(0, from) + change.typed + now.substring(to)
            field = whole.substring(0, change.start) + change.typed + whole.substring(change.end)
        } else {
            after = null
            field = null
        }
    }
}
