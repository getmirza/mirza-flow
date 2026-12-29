package app.getmirza.keyboard.full

import android.content.Context

/**
 * Persian typo fixing (work package D1; owner, 25 Nov: "where it should correct, it does not"). The engine's own
 * lookup only tries nearby keys in place of typed letters, so a missing, doubled or swapped letter never finds the
 * right word, and its auto-pick takes the most frequent word within 3 edits, which often writes another wrong word
 * («تمم» → «کمک»). [PersianTypoFixer] looks for the word one keyboard-shaped error away and lets space write it;
 * when there is none it leaves the typed word alone (spec principle 3: a changed word is worse than a missed error).
 * Words come from assets/persian_words.tsv (dictionary/tools/typofreq.py). Plugged in after the half-space rewriter.
 */
object MirzaTypoFix {
    const val ASSET = "persian_words.tsv"

    /** Real words the list lacks (D1-R2; dictionary/tools/realwords.py). Built in, not a downloadable pack. */
    const val REAL_WORDS_ASSET = "persian_realwords.tsv"

    @Volatile var fixer: PersianTypoFixer? = null
        private set

    @Volatile var realWords: PersianLexicon? = null
        private set

    /** Set by the keyboard service: only the Persian layout gets Persian typo fixes. */
    @Volatile var persianActive: Boolean = true

    @Volatile private var keys: List<PersianTypoFixer.KeyInfo> = emptyList()

    /**
     * Reads the word scores off the main thread. D1b review 1, F5: the real-word table is parsed first, so the
     * fixer is never published without it, and only once per process (1 MB; [install] runs on every keyboard start).
     */
    fun install(context: Context) {
        val app = context.applicationContext
        Thread({
            val real = loadRealWords(app)
            MirzaPacks.load(app, MirzaPackKind.DICTIONARY) { text ->
                fixer = PersianTypoFixer(PersianLexicon.parse(text)).also { it.setKeys(keys); it.realWords = real }
            }
        }, "mirza-typofix").start()
    }

    private fun loadRealWords(app: Context): PersianLexicon? = synchronized(this) {
        realWords ?: runCatching { PersianLexicon.parse(app.assets.open(REAL_WORDS_ASSET).bufferedReader().use { it.readText() }) }
            .getOrNull().also { realWords = it }
    }

    /** The keys of the current alphabet keyboard (neighbours for the near-key error). */
    fun setKeys(newKeys: List<PersianTypoFixer.KeyInfo>) {
        keys = newKeys
        fixer?.setKeys(newKeys)
    }

    fun rewrite(typed: CharSequence, list: MutableList<CharSequence>, highlighted: Int, autoCorrect: Boolean): Int {
        val f = fixer ?: return highlighted
        if (!persianActive || !app.getmirza.qalam.RemoteFlags.on(app.getmirza.qalam.RemoteFlags.TYPO_FIX)) return highlighted
        return f.rewrite(typed, list, highlighted, autoCorrect)
    }
}

/**
 * The keyboard's Persian words with their scores (10–255, a log scale of frequency; 1 = never offered), found by the
 * word without half-spaces. Kept compact: the words in one char array, offsets and one byte per word (about 1.5 MB
 * for 80,000 words instead of ~8 MB as a hash map of strings).
 */
class PersianLexicon private constructor(
    private val chars: CharArray,
    private val starts: IntArray,
    private val scores: ByteArray,
) {
    val size get() = scores.size

    /** Index of the key equal to buf[0, len), or -1. */
    fun find(buf: CharArray, len: Int): Int {
        var lo = 0
        var hi = scores.size - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val c = compare(mid, buf, len)
            if (c == 0) return mid
            if (c < 0) lo = mid + 1 else hi = mid - 1
        }
        return -1
    }

    fun find(word: String): Int {
        val plain = word.replace(ZWNJ.toString(), "")
        return find(plain.toCharArray(), plain.length)
    }

    fun score(index: Int): Int = scores[index].toInt() and 0xFF

    /**
     * The best-scoring word longer than buf[0, len) that starts with those letters (half-spaces skipped), looking
     * at no more than [limit] words; -1 if none. Words are sorted by their letters, so they sit together.
     */
    fun bestCompletion(buf: CharArray, len: Int, limit: Int): Int {
        var lo = 0
        var hi = scores.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (compare(mid, buf, len) < 0) lo = mid + 1 else hi = mid
        }
        var best = -1
        var i = lo
        while (i < scores.size && i < lo + limit && startsWith(i, buf, len)) {
            if (lettersLongerThan(i, len) && (best < 0 || score(i) > score(best))) best = i
            i++
        }
        return best
    }

    private fun startsWith(index: Int, buf: CharArray, len: Int): Boolean {
        var i = starts[index]
        val end = starts[index + 1]
        for (j in 0 until len) {
            while (i < end && chars[i] == ZWNJ) i++
            if (i == end || chars[i] != buf[j]) return false
            i++
        }
        return true
    }

    private fun lettersLongerThan(index: Int, len: Int): Boolean {
        var n = 0
        for (i in starts[index] until starts[index + 1]) if (chars[i] != ZWNJ) n++
        return n > len
    }

    fun spelling(index: Int): String = String(chars, starts[index], starts[index + 1] - starts[index])

    /** The stored word (half-spaces skipped) against buf[0, len). */
    private fun compare(index: Int, buf: CharArray, len: Int): Int {
        var i = starts[index]
        val end = starts[index + 1]
        var j = 0
        while (true) {
            while (i < end && chars[i] == ZWNJ) i++
            if (i == end || j == len) return (if (i == end) 0 else 1) - (if (j == len) 0 else 1)
            val d = chars[i] - buf[j]
            if (d != 0) return d
            i++
            j++
        }
    }

    companion object {
        const val ZWNJ = '‌'

        /** Lines "word<TAB>score", sorted by the word without half-spaces (typofreq.py writes them so). */
        fun parse(text: String): PersianLexicon {
            val words = StringBuilder(text.length)
            val starts = ArrayList<Int>()
            val scores = ArrayList<Byte>()
            for (line in text.lineSequence()) {
                val tab = line.indexOf('\t')
                if (tab <= 0) continue
                val score = line.substring(tab + 1).trim().toIntOrNull() ?: continue
                starts += words.length
                words.append(line, 0, tab)
                scores += score.coerceIn(0, 255).toByte()
            }
            starts += words.length
            val chars = CharArray(words.length).also { words.getChars(0, words.length, it, 0) }
            return PersianLexicon(chars, starts.toIntArray(), scores.toByteArray())
        }
    }
}

/**
 * Finds the word one typing error away from an unknown Persian word: a near key (or the same key's other layer),
 * a missing letter, an extra letter, two swapped letters, or Arabic «ي»/«ك». Pure logic, no Android.
 */
class PersianTypoFixer(private val lexicon: PersianLexicon) {
    /** A key of the layout: its main and shifted letters and its centre and size in pixels. */
    data class KeyInfo(val main: Char, val shifted: Char?, val x: Int, val y: Int, val width: Int, val height: Int)

    /** The kind of error a fix undoes. */
    enum class Edit { CERTAIN, NEAR_KEY, DOUBLED, EXTRA, MISSING, SWAP }

    /**
     * [score]: the word's score (10–255, [CERTAIN] for a certain fix); [edit]: the kind of error; [lead]: how many
     * points the fix is ahead of the next-best different word one error away ([CERTAIN] when there is none).
     */
    data class Fix(
        val word: String,
        val score: Int,
        val edit: Edit = Edit.CERTAIN,
        val lead: Int = CERTAIN,
        /** The next-best word one error away (diagnosis, bench). */
        val runnerUp: String? = null,
        /** A word reached by dropping a letter that is not a repeat ([Edit.EXTRA]), better than [word]: bar only. */
        val alt: String? = null,
    )

    /**
     * Real words the list lacks, with their corpus scores (D1-R2, [vouchedFor]); null: none. Set by [MirzaTypoFix]
     * when its table has loaded.
     */
    @Volatile var realWords: PersianLexicon? = null

    private var near: Map<Char, CharArray> = emptyMap()
    private val buf = CharArray(MAX_LEN + 2)

    fun setKeys(keys: List<KeyInfo>) {
        val map = HashMap<Char, MutableSet<Char>>()
        for (a in keys) {
            val letters = listOfNotNull(a.main, a.shifted)
            // The same key's other layer: a forgotten or extra shift («ض» for «ص», «آ» for «ا»).
            for (l in letters) map.getOrPut(l) { linkedSetOf() } += letters.filter { it != l }
            for (b in keys) {
                if (a === b) continue
                if (Math.abs(a.x - b.x) <= a.width * 6 / 5 && Math.abs(a.y - b.y) <= a.height * 6 / 5) {
                    map.getOrPut(a.main) { linkedSetOf() } += b.main
                }
            }
        }
        near = map.mapValues { (_, v) -> v.toCharArray() }
    }

    /** True when every letter is a Persian (or Arabic «ي ك») letter: Latin and digits are never touched. */
    fun isPersianWord(word: CharSequence): Boolean = word.isNotEmpty() && word.all { it in LETTERS || it == PersianLexicon.ZWNJ || it == 'ي' || it == 'ك' }

    /** The known spelling of [word] (exact, or the same letters with half-spaces), or null. */
    fun known(word: String): Boolean {
        val i = lexicon.find(word)
        return i >= 0 && lexicon.spelling(i) == word
    }

    /** Spec م۷: [word] is in the list or in the real-word table, in any half-space form (two binary searches). */
    fun listed(word: String): Boolean = lexicon.find(word) >= 0 || (realWords?.find(word) ?: -1) >= 0

    fun isOffensive(word: CharSequence): Boolean {
        val i = lexicon.find(word.toString())
        return i >= 0 && lexicon.score(i) <= OFFENSIVE_SCORE && lexicon.spelling(i) == word.toString()
    }

    /** The best word one error away from [typed], or null. [typed] must not be a known word. */
    fun best(typed: String): Fix? {
        val plain = typed.replace(PersianLexicon.ZWNJ.toString(), "")
        if (plain.length < 2 || plain.length > MAX_LEN) return null
        // Arabic letters from another keyboard: the Persian spelling is certain.
        if (plain.any { it == 'ي' || it == 'ك' }) {
            val persian = plain.replace('ي', 'ی').replace('ك', 'ک')
            val i = lexicon.find(persian.toCharArray(), persian.length)
            if (i >= 0 && lexicon.score(i) > OFFENSIVE_SCORE) return Fix(lexicon.spelling(i), CERTAIN)
            return best(persian)
        }
        val w = plain.toCharArray()
        val n = w.size
        // The same letters as a half-space word («خونهمون» → «خونه‌مون»): certain.
        lexicon.find(w, n).let { if (it >= 0 && lexicon.score(it) > OFFENSIVE_SCORE && lexicon.spelling(it) != typed) return Fix(lexicon.spelling(it), CERTAIN) }
        var bestIndex = -1
        var bestScore = Int.MIN_VALUE
        var bestEdit = Edit.NEAR_KEY
        var secondIndex = -1
        var secondScore = Int.MIN_VALUE
        // Dropping a letter that is not a repeat is kept apart: it is never written by space ([confident]), so it
        // neither becomes the fix nor makes the fix look less sure (wave 2a, D1).
        var extraIndex = -1
        var extraScore = Int.MIN_VALUE
        // Score = the word's score (a log scale, about 60 per tenfold frequency) minus a prior for the kind of
        // error: a near key or two swapped letters is the most common typing error, a dropped or added letter less so.
        fun consider(len: Int, penalty: Int, edit: Edit) {
            val i = lexicon.find(buf, len)
            if (i < 0) return
            val s = lexicon.score(i)
            if (s <= OFFENSIVE_SCORE) return
            val v = s - penalty
            if (edit == Edit.EXTRA) {
                if (v > extraScore) { extraScore = v; extraIndex = i }
                return
            }
            if (i == bestIndex) { if (v > bestScore) { bestScore = v; bestEdit = edit }; return }
            if (v > bestScore) {
                if (bestIndex >= 0 && bestScore > secondScore) { secondScore = bestScore; secondIndex = bestIndex }
                bestScore = v; bestIndex = i; bestEdit = edit
            } else if (i != secondIndex && v > secondScore) { secondScore = v; secondIndex = i }
        }
        // A near key in place of a letter (first letter included: it is the one most often hit off-centre).
        for (p in 0 until n) {
            val alts = near[w[p]] ?: continue
            w.copyInto(buf)
            for (c in alts) { buf[p] = c; consider(n, 0, Edit.NEAR_KEY) }
        }
        // An extra letter (doubled or brushed): drop one letter, never the first.
        for (p in 1 until n) {
            w.copyInto(buf, 0, 0, p)
            w.copyInto(buf, p, p + 1, n)
            if (w[p] == w[p - 1]) consider(n - 1, 0, Edit.DOUBLED) else consider(n - 1, EXTRA_LETTER_PENALTY, Edit.EXTRA)
        }
        // A missing letter: add one anywhere after the first.
        for (p in 1..n) {
            w.copyInto(buf, 0, 0, p)
            w.copyInto(buf, p + 1, p, n)
            for (c in LETTERS) { buf[p] = c; consider(n + 1, MISSING_LETTER_PENALTY, Edit.MISSING) }
        }
        // Two swapped neighbours.
        for (p in 0 until n - 1) {
            if (w[p] == w[p + 1]) continue
            w.copyInto(buf)
            buf[p] = w[p + 1]; buf[p + 1] = w[p]
            consider(n, 0, Edit.SWAP)
        }
        if (bestIndex < 0) {
            return if (extraIndex >= 0) Fix(lexicon.spelling(extraIndex), lexicon.score(extraIndex), Edit.EXTRA, CERTAIN) else null
        }
        val lead = if (secondIndex < 0) CERTAIN else bestScore - secondScore
        val alt = if (extraIndex >= 0 && extraIndex != bestIndex && extraScore > bestScore) lexicon.spelling(extraIndex) else null
        return Fix(lexicon.spelling(bestIndex), lexicon.score(bestIndex), bestEdit, lead, secondIndex.takeIf { it >= 0 }?.let(lexicon::spelling), alt)
    }

    /**
     * A known word with a personal ending («تعمیرش», «عادتت», «زینبم») or a verb prefix («بمالیم»): Persian builds
     * these freely, so the dictionary cannot list them all. Such a word is not "corrected" by space.
     */
    fun looksInflected(word: String): Boolean {
        val plain = word.replace(PersianLexicon.ZWNJ.toString(), "")
        for (suffix in SUFFIXES) {
            if (plain.length - suffix.length < 2 || !plain.endsWith(suffix)) continue
            val stem = word.substring(0, word.length - suffix.length).trimEnd(PersianLexicon.ZWNJ)
            // «ام»/«ات»/«اش» never follow «ا»/«و» (one writes «دانایم»), so «سلاام» is not «سلا» + «ام».
            if (suffix[0] == 'ا' && stem.last() in "اآو") continue
            if (commonWord(stem)) return true
        }
        for (prefix in PREFIXES) {
            if (plain.length - prefix.length >= 2 && plain.startsWith(prefix) && commonWord(plain.substring(prefix.length))) return true
        }
        return false
    }

    /**
     * Spec م۷: a word built from listed words, which no list can hold in full: a listed word with a plural,
     * comparative, «ی», personal or verb ending («معصیت‌ها», «ساکت‌ترین», «گذاردیم»), a half-space compound whose
     * parts are all listed («خوش‌محضر», «بی‌نزاکتی»), or «نا» before a listed word. Only for the spell-check
     * underline: wider than [looksInflected], which also stops space from fixing a word. A fixed number of binary
     * searches per word.
     */
    fun looksBuilt(word: String): Boolean {
        if (compound(word)) return true
        for (ending in SPELL_ENDINGS) {
            if (!word.endsWith(ending)) continue
            val stem = word.substring(0, word.length - ending.length).trimEnd(PersianLexicon.ZWNJ)
            if (stem.count { it != PersianLexicon.ZWNJ } >= 2 && (listed(stem) || compound(stem))) return true
        }
        return word.length >= 5 && word.startsWith("نا") && listed(word.substring(2))
    }

    private fun compound(word: String): Boolean {
        if (PersianLexicon.ZWNJ !in word) return false
        val parts = word.split(PersianLexicon.ZWNJ).filter { it.isNotEmpty() }
        return parts.size > 1 && parts.all { it.length >= 2 && listed(it) }
    }

    /** A known word common enough to be a real stem (rare list entries are often corpus noise: «سلا», «عزیر»). */
    private fun commonWord(word: String): Boolean {
        val i = lexicon.find(word)
        return i >= 0 && lexicon.spelling(i) == word && lexicon.score(i) >= MIN_STEM_SCORE
    }

    /**
     * The most common longer word that starts with the typed letters, half-spaces ignored: the engine cannot
     * complete «میخو» to «می‌خوام» because its words keep the half-space (weakness ۶). Null for under 3 letters.
     */
    fun completion(typed: String): Fix? {
        val plain = typed.replace(PersianLexicon.ZWNJ.toString(), "")
        if (plain.length < 3 || plain.length > MAX_LEN) return null
        plain.toCharArray().copyInto(buf)
        val i = lexicon.bestCompletion(buf, plain.length, COMPLETION_SCAN)
        return if (i >= 0 && lexicon.score(i) > OFFENSIVE_SCORE) Fix(lexicon.spelling(i), lexicon.score(i)) else null
    }

    /**
     * Suggests splitting two run-together Persian words with a space («یهبخش» → «یه بخش»), and if no exact split
     * exists, also allows one near-key or swapped-letter typo in one half («یهبحش» → «یه بخش»). Pure suggestion:
     * never auto-replaces on space.
     */
    fun bestSplit(typed: String): String? {
        val plain = typed.replace(PersianLexicon.ZWNJ.toString(), "").replace('ي', 'ی').replace('ك', 'ک')
        val n = plain.length
        if (n < 4 || n > MAX_LEN) return null

        var bestLi = -1
        var bestRi = -1
        var bestRank = Int.MIN_VALUE
        fun considerPair(li: Int, ri: Int) {
            val ls = lexicon.score(li)
            val rs = lexicon.score(ri)
            val rank = minOf(ls, rs) * 2 + maxOf(ls, rs)
            if (rank > bestRank) {
                bestRank = rank
                bestLi = li
                bestRi = ri
            }
        }

        // Pass 1: exact split into two common Persian words.
        for (k in 2..(n - 2)) {
            val li = lexicon.find(plain.substring(0, k))
            if (li < 0 || lexicon.score(li) < MIN_SPLIT_PART_SCORE) continue
            val ri = lexicon.find(plain.substring(k))
            if (ri < 0 || lexicon.score(ri) < MIN_SPLIT_PART_SCORE) continue
            considerPair(li, ri)
        }
        if (bestLi >= 0) return "${lexicon.spelling(bestLi)} ${lexicon.spelling(bestRi)}"

        // Pass 2: one common half + one half with a single near-key or adjacent-swap typo.
        for (k in 2..(n - 2)) {
            val left = plain.substring(0, k)
            val right = plain.substring(k)
            if (right.length >= 3) {
                val li = lexicon.find(left)
                if (li >= 0 && lexicon.score(li) >= MIN_SPLIT_EXACT_SCORE) {
                    val ri = bestNearKeyOrSwap(right, MIN_SPLIT_TYPO_SCORE)
                    if (ri >= 0) considerPair(li, ri)
                }
            }
            if (left.length >= 3) {
                val ri = lexicon.find(right)
                if (ri >= 0 && lexicon.score(ri) >= MIN_SPLIT_EXACT_SCORE) {
                    val li = bestNearKeyOrSwap(left, MIN_SPLIT_TYPO_SCORE)
                    if (li >= 0) considerPair(li, ri)
                }
            }
        }
        return if (bestLi >= 0) "${lexicon.spelling(bestLi)} ${lexicon.spelling(bestRi)}" else null
    }

    private fun bestNearKeyOrSwap(part: String, minScore: Int): Int {
        val w = part.toCharArray()
        val n = w.size
        val local = CharArray(n)
        var best = -1
        var bestScore = minScore - 1
        fun check() {
            val i = lexicon.find(local, n)
            if (i >= 0) {
                val s = lexicon.score(i)
                if (s > bestScore) { bestScore = s; best = i }
            }
        }
        for (p in 0 until n) {
            val alts = near[w[p]] ?: continue
            w.copyInto(local)
            for (c in alts) { local[p] = c; check() }
        }
        for (p in 0 until n - 1) {
            if (w[p] == w[p + 1]) continue
            w.copyInto(local)
            local[p] = w[p + 1]; local[p + 1] = w[p]
            check()
        }
        return best
    }

    /**
     * The keyboard's hook (after the half-space rewriter): drops offensive words the user did not type, and for an
     * unknown Persian word puts the fix right after the typed word; space writes it when [autoCorrect] is on and
     * the word is long enough. Without a fix, space writes the typed word: the engine's own pick (a frequent word
     * up to 3 edits away) is dropped. Returns the index space writes.
     */
    fun rewrite(typed: CharSequence, list: MutableList<CharSequence>, highlighted: Int, autoCorrect: Boolean): Int {
        val t = typed.toString()
        val picked = list.getOrNull(highlighted)?.toString()
        list.removeAll { it.toString() != t && isOffensive(it) }
        fun indexOf(word: String?) = if (word == null) -1 else list.indexOfFirst { it.toString() == word }
        if (!isPersianWord(t)) return indexOf(picked)
        val typedFirst = list.isNotEmpty() && list[0].toString() == t
        // Known to the engine (main or user dictionary): it highlights the typed word itself.
        if ((autoCorrect && highlighted == 0 && typedFirst) || known(t)) return indexOf(picked)
        val fix = best(t)
        val more = completion(t)?.takeIf { it.word != fix?.word }
        val split = if ((fix == null || !confident(fix)) && !looksInflected(t)) bestSplit(t)?.takeIf { it != fix?.word && it != more?.word } else null
        // Unfinished, not misspelt: the letters begin a word at least as common as the fix («میخو» is the start of
        // «می‌خوام», not a typo of «مینو»). That word comes first and space writes the typed letters.
        val unfinished = fix != null && more != null && more.score >= fix.score
        val at = if (typedFirst) 1 else 0
        // The completion is added only when the engine cannot find it (a half-space word) or it must go first.
        val order = if (unfinished) listOfNotNull(more.word, fix.word, split)
        else listOfNotNull(fix?.word, fix?.alt, split, more?.word?.takeIf { PersianLexicon.ZWNJ in it })
        list.removeAll { w -> order.any { it == w.toString() } }
        order.asReversed().forEach { list.add(minOf(at, list.size), it) }
        if (fix == null) return if (KEEP_ENGINE_PICK) indexOf(picked) else -1
        val longEnough = t.replace(PersianLexicon.ZWNJ.toString(), "").length >= MIN_LEN_TO_WRITE
        return if (autoCorrect && longEnough && confident(fix) && !looksInflected(t) && !unfinished && !vouchedFor(t, fix)) list.indexOfFirst { it.toString() == fix.word } else -1
    }

    /**
     * D1 second review, D1-R2: [typed] is a real word the list lacks («مسته», the name «رافق»), seen often enough in
     * the corpora ([realWords]) and not far rarer than [fix]. A typo of a common word is in the corpora too, but
     * hundreds of times rarer than its word («کناب» against «کتاب»), so it is still fixed. A certain fix (Arabic
     * letters, the same letters with a half-space) is always written.
     */
    fun vouchedFor(typed: String, fix: Fix): Boolean {
        if (fix.edit == Edit.CERTAIN) return false
        val real = realWords ?: return false
        val i = real.find(typed)
        if (i < 0 || real.spelling(i) != typed) return false
        // D1b review 1, F1: hand-reviewed real words («باهش», «مدراس») are kept however common the fix is.
        if (real.score(i) == ALWAYS_KEEP) return true
        return fix.score - (real.score(i) - REAL_WORD_OFFSET) <= MAX_REAL_WORD_GAP
    }

    /**
     * Space writes a fix only when it is likely (wave 2a review, D1: «گذاردیم» → «گذاریم», «بمالیم» → «بالیم»):
     * a certain fix, or a common enough word ([MIN_SCORE_TO_WRITE]) clearly ahead of every other word one error
     * away ([MIN_LEAD_TO_WRITE]). Dropping a letter that is not a repeat makes a real but unlisted word into another
     * word too often, so that fix is only offered in the bar. Otherwise the fix stays in the bar and space writes
     * what was typed.
     */
    fun confident(fix: Fix): Boolean {
        if (fix.edit == Edit.CERTAIN) return true
        if (fix.edit == Edit.EXTRA) return false
        // A letter typed twice is the clearest sign of a typo: its fix needs no minimum score or lead (bench: 82.7%
        // corrected with it, 79.6% without, wrong words 3.4% against 3.0%).
        if (fix.edit == Edit.DOUBLED) return true
        return fix.score >= MIN_SCORE_TO_WRITE && fix.lead >= MIN_LEAD_TO_WRITE
    }

    companion object {
        /** The Persian letters of the layout (main and shifted layers). */
        const val LETTERS = "ابپتثجچحخدذرزژسشصضطظعغفقکگلمنوهیآئءۀؤأإة"
        const val MAX_LEN = 30
        const val OFFENSIVE_SCORE = 1
        const val CERTAIN = 1000

        /** Words looked at for a completion (the sorted range of a 3-letter start is rarely longer). */
        const val COMPLETION_SCAN = 3000

        /** Personal endings and verb prefixes written joined to a known word ([looksInflected]). */
        val SUFFIXES = listOf("مان", "تان", "شان", "ام", "ات", "اش", "م", "ت", "ش")
        val PREFIXES = listOf("ب", "ن")

        /** Endings a listed word may carry without the spell-check underline ([looksBuilt], spec م۷). */
        val SPELL_ENDINGS = listOf(
            "ها", "های", "هایی", "هایش", "هایم", "هایت", "هایمان", "هایتان", "هایشان",
            "هاش", "هام", "هات", "هامون", "هاتون", "هاشون",
            "تر", "ترین", "تری", "ی", "ای", "یی", "ان", "ات",
            "م", "ت", "ش", "مان", "تان", "شان", "ام", "اش", "مون", "تون", "شون",
            "یم", "ید", "ند", "اند", "ایم", "اید",
        )

        /** A stem must score at least this (about the 25,000 most common words). */
        const val MIN_STEM_SCORE = 50

        /** Minimum lexicon scores for suggesting a missing space between two run-together Persian words. */
        const val MIN_SPLIT_PART_SCORE = 90
        const val MIN_SPLIT_EXACT_SCORE = 110
        const val MIN_SPLIT_TYPO_SCORE = 110

        /** Priors (in score points) for a dropped letter that is not a repeat, and for an added letter. */
        @JvmField var EXTRA_LETTER_PENALTY = 15
        @JvmField var MISSING_LETTER_PENALTY = 10

        /** Space writes a fix only for typed words of at least this many letters. */
        @JvmField var MIN_LEN_TO_WRITE = 3

        /** ... and only a word with at least this score (10–255) ... */
        @JvmField var MIN_SCORE_TO_WRITE = 40

        /** ... at least this many points ahead of the next word one error away. */
        @JvmField var MIN_LEAD_TO_WRITE = 10

        /** The real-word table stores scores on this file's scale plus this offset (realwords.py OFFSET). */
        const val REAL_WORD_OFFSET = 100

        /**
         * D1b review 1, F1: the real-word table's mark for a hand-reviewed real word (realwords.py ALWAYS_KEEP,
         * dictionary/tools/realwords_keep.tsv): space never replaces it; the fix stays in the bar. Corpus scores in
         * the table stay below 200.
         */
        const val ALWAYS_KEEP = 255

        /**
         * Space keeps a real word unless its fix scores more than this above it (about 45 points per tenfold
         * frequency, so 120 is about 500 times more common). Reviewer's examples: «مسته» 105 below «پسته», «رافق» 74
         * below «بافق». Bench typos that are in the table sit 79–150 below their word: 150 cost 0.8 points of typo
         * fixes, 120 about 0.3 (keyboard/TYPING_BENCH.md, D1b). Common-word typos are 200+ below («خیلیی», «قفط»).
         * The gap is on the scale of the shipped persian_words.tsv: a downloaded dictionary pack with another score
         * scale shifts it (fullkeyboard/MIRZA_FORK.md). Words near the gap were hand-reviewed (realwords_drop.tsv).
         */
        @JvmField var MAX_REAL_WORD_GAP = 120

        /** Without a fix of our own, keep the engine's pick (true) or write the typed word (false). */
        @JvmField var KEEP_ENGINE_PICK = false
    }
}

/** The letter keys of an engine keyboard, for the near-key error. */
object MirzaTypoFixKeys {
    fun of(keyboard: com.anysoftkeyboard.keyboards.Keyboard): List<PersianTypoFixer.KeyInfo> =
        keyboard.keys.mapNotNull { key ->
            if (key.getCodesCount() == 0) return@mapNotNull null
            val main = key.getCodeAtIndex(0, false)
            if (main <= 0 || !Character.isLetter(main)) return@mapNotNull null
            val shifted = key.getCodeAtIndex(0, true).takeIf { it > 0 && it != main && Character.isLetter(it) }?.toChar()
            PersianTypoFixer.KeyInfo(
                main.toChar(), shifted,
                com.anysoftkeyboard.keyboards.Keyboard.Key.getCenterX(key), com.anysoftkeyboard.keyboards.Keyboard.Key.getCenterY(key),
                key.width, key.height,
            )
        }
}
