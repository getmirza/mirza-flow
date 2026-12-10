package app.getmirza.keyboard.full

/**
 * The personal layer of the next-word model (card 133dcxZR, ن۳۳; owner, 10 Dec 2026): the words this person writes
 * after the last two words, the last word and alone, counted on the phone only, mixed with the model as
 * P = a·U + (1−a)·M. A port of the bench's reference (lab/small-fa-bench/nextword/personal.py, class User):
 * - U: Witten-Bell from the single words up to the last two words; each count fades with a half-life of [halfLife] words.
 * - a: one weight per amount of history after the last word ([BUCKETS]), 0.2 at first, moved by one EM step of 0.02 after
 *   each learned word, kept between 0.02 and 0.95.
 * Words are keyed without the half-space, as the model's letters are typed; a word keeps the spelling it was written in.
 *
 * Nothing leaves the phone. The keyboard asks (and so teaches) it only where the model may read the text: not in
 * private mode, incognito or a sensitive field (MirzaFullKeyboardService.lmAllowedHere). Thread safe.
 */
class MirzaPersonalLm(private val halfLife: Double = HALF_LIFE, private val maxEntries: Int = MAX_ENTRIES) {
    private class Count(var value: Double, var time: Long, var word: String)

    private val g = Math.pow(0.5, 1 / halfLife)
    private var t = 0L
    /** Level 0: after the last two words; 1: after the last word («<s>»: at a run's start); 2: alone (history ""). */
    private val levels = Array(3) { LinkedHashMap<String, LinkedHashMap<String, Count>>() }
    private val a = DoubleArray(BUCKETS.size) { START_WEIGHT }

    /** Words learned since the start (or the last [clear]). */
    val words: Int @Synchronized get() = t.toInt()

    /** Counts kept, all levels. */
    val entries: Int @Synchronized get() = levels.sumOf { l -> l.values.sumOf { it.size } }

    private fun value(c: Count) = c.value * Math.pow(g, (t - c.time).toDouble())

    private fun histories(ctx: List<String>): List<String?> = listOf(
        if (ctx.size >= 2) ctx.takeLast(2).joinToString(" ") { key(it) } else null,
        if (ctx.isNotEmpty()) key(ctx.last()) else START,
        "",
    )

    private var cacheKey: Pair<List<String>, Long>? = null
    private var cache: Pair<Map<String, Double>, Double> = emptyMap<String, Double>() to 0.0
    private val spelling = HashMap<String, String>()

    /** U(·|[ctx]) over the words this person wrote (keys without the half-space), and the count after the last word. */
    @Synchronized fun prob(ctx: List<String>): Pair<Map<String, Double>, Double> {
        val k = ctx.takeLast(2) to t
        if (k == cacheKey) return cache
        var p = HashMap<String, Double>()
        var nCtx = 0.0
        val hs = histories(ctx)
        for (lvl in intArrayOf(2, 1, 0)) {
            val h = hs[lvl] ?: continue
            val f = levels[lvl][h]
            if (f.isNullOrEmpty()) continue
            var n = 0.0
            val cnt = HashMap<String, Double>(f.size * 2)
            for ((w, c) in f) { val v = value(c); cnt[w] = v; n += v; spelling[w] = c.word }
            if (lvl == 1) nCtx = n
            val lam = n / (n + f.size)
            val next = HashMap<String, Double>(p.size + cnt.size)
            if (p.isNotEmpty()) for ((w, v) in p) next[w] = (1 - lam) * v
            for ((w, v) in cnt) next[w] = (next[w] ?: 0.0) + lam * v / n
            p = next
        }
        cacheKey = k
        cache = p to nCtx
        return cache
    }

    /** The mixing weight for a context with [nCtx] counts after its last word. */
    @Synchronized fun weight(nCtx: Double): Double = a[bucket(nCtx)]

    private fun bucket(nCtx: Double): Int = BUCKETS.indices.last { nCtx >= BUCKETS[it] }

    /**
     * [word] was written after [ctx]. [pm]: the model's probability of it there (null: not known, the weight stays).
     */
    @Synchronized fun learn(ctx: List<String>, word: String, pm: Double?) {
        val (pAll, nCtx) = prob(ctx)
        val k = key(word)
        if (k.isEmpty()) return
        val pu = pAll[k] ?: 0.0
        if (pm != null && pu + pm > 0) {
            val i = bucket(nCtx)
            val post = a[i] * pu / (a[i] * pu + (1 - a[i]) * pm)
            a[i] = (a[i] + STEP * (post - a[i])).coerceIn(MIN_WEIGHT, MAX_WEIGHT)
        }
        t++
        for ((lvl, h) in histories(ctx).withIndex()) {
            if (h == null) continue
            val f = levels[lvl].getOrPut(h) { LinkedHashMap() }
            val c = f[k]
            if (c == null) f[k] = Count(1.0, t, word) else { c.value = value(c) + 1; c.time = t; c.word = word }
        }
        spelling[k] = word
        cacheKey = null
    }

    /**
     * [model]: the model's words for [ctx] and [prefix] with their log-probabilities. Returns the model's words and the
     * person's words that start with [prefix], best first by P = a·U + (1−a)·M, as log P. With nothing learned the
     * model's order is kept.
     */
    @Synchronized fun mix(ctx: List<String>, prefix: String, model: List<Pair<String, Double>>): List<Pair<String, Double>> {
        val (u, nCtx) = prob(ctx)
        val w = a[bucket(nCtx)]
        val out = LinkedHashMap<String, Pair<String, Double>>()
        for ((word, lp) in model) {
            val k = key(word)
            if (k in out) continue
            out[k] = word to (1 - w) * Math.exp(lp) + w * (u[k] ?: 0.0)
        }
        for ((k, pu) in u) if (k !in out && k.startsWith(prefix) && pu > 0) out[k] = (spelling[k] ?: k) to w * pu
        return out.values.filter { it.second > 0 }.sortedByDescending { it.second }.map { it.first to Math.log(it.second) }
    }

    /** [logp] (the model's log-probabilities of [words], NaN: none) mixed with the person's: log P; null stays null. */
    @Synchronized fun mixScores(ctx: List<String>, words: List<String>, logp: DoubleArray?): DoubleArray? {
        if (logp == null) return null
        val (u, nCtx) = prob(ctx)
        val w = a[bucket(nCtx)]
        return DoubleArray(words.size) { i ->
            val pu = u[key(words[i])] ?: 0.0
            val pm = logp.getOrNull(i)?.takeIf { !it.isNaN() }?.let { Math.exp(it) } ?: 0.0
            if (pu <= 0 && pm <= 0) Double.NaN else Math.log(w * pu + (1 - w) * pm)
        }
    }

    // ---- What the keyboard asks: the words before the cursor of each question -------------------------------------

    private var last: List<String>? = null
    private var seenFor: List<String>? = null
    private val seen = HashMap<String, Double>()

    /**
     * A question after [ctx]: when it is the last question's words and one more (the person wrote a word), that word
     * is learned, with the model's probability from the answers [seen] for the last question's words. A repeated
     * question, or one elsewhere in the text, learns nothing.
     */
    @Synchronized fun observe(ctx: List<String>) {
        val before = last
        last = ctx
        if (before == null || ctx.isEmpty()) return
        val prev = ctx.subList(0, ctx.size - 1)
        if (prev.takeLast(2) != before.takeLast(2) || prev.size < minOf(before.size, 2)) return
        val word = ctx.last()
        val pm = if (seenFor?.takeLast(2) == before.takeLast(2)) seen[key(word)]?.let { Math.exp(it) } else null
        learn(prev, word, pm)
    }

    /** The model's answers for [ctx] (whole-word log-probabilities): the model's side of the next [observe]'s step. */
    @Synchronized fun seen(ctx: List<String>, answers: List<Pair<String, Double>>) {
        if (seenFor != ctx) { seenFor = ctx; seen.clear() }
        for ((w, lp) in answers) { val k = key(w); if (lp > (seen[k] ?: Double.NEGATIVE_INFINITY)) seen[k] = lp }
    }

    /** Forgets everything learned («پاک کردن یادگیری»). */
    @Synchronized fun clear() {
        t = 0
        levels.forEach { it.clear() }
        a.fill(START_WEIGHT)
        spelling.clear()
        last = null
        seenFor = null
        seen.clear()
        cacheKey = null
    }

    /** Keeps at most [maxEntries] counts per level, the largest after fading. */
    @Synchronized fun prune() {
        for (level in levels) {
            val all = level.entries.flatMap { (h, f) -> f.entries.map { Triple(h, it.key, value(it.value)) } }
            if (all.size <= maxEntries) continue
            val drop = all.sortedByDescending { it.third }.drop(maxEntries)
            for ((h, w, _) in drop) {
                val f = level[h] ?: continue
                f.remove(w)
                if (f.isEmpty()) level.remove(h)
            }
        }
        cacheKey = null
    }

    /** The layer as text for the phone's own storage: counts and weights, never sent anywhere. */
    @Synchronized fun encode(): String = buildString {
        append(HEADER).append('\n')
        append("h\t").append(halfLife).append('\n')
        append("t\t").append(t).append('\n')
        append("a\t").append(a.joinToString(",")).append('\n')
        for ((lvl, level) in levels.withIndex()) for ((h, f) in level) for ((k, c) in f)
            append(lvl).append('\t').append(h).append('\t').append(k).append('\t').append(c.word).append('\t').append(c.value).append('\t').append(c.time).append('\n')
    }

    companion object {
        const val HALF_LIFE = 20_000.0
        const val MAX_ENTRIES = 60_000
        val BUCKETS = doubleArrayOf(0.0, 1.0, 3.0, 10.0, 50.0)
        const val START_WEIGHT = 0.2
        const val STEP = 0.02
        const val MIN_WEIGHT = 0.02
        const val MAX_WEIGHT = 0.95
        private const val START = "<s>"
        private const val HEADER = "mirza-personal-lm 1"

        /** A word as the model's letters are typed: no half-space. */
        fun key(word: String) = word.replace("‌", "")

        /** The layer from [encode]'s text; null: not this format (a damaged file is not read). */
        fun decode(text: String, halfLife: Double = HALF_LIFE, maxEntries: Int = MAX_ENTRIES): MirzaPersonalLm? = runCatching {
            val lines = text.split('\n')
            require(lines.firstOrNull() == HEADER)
            val h = lines.firstOrNull { it.startsWith("h\t") }?.substringAfter('\t')?.toDouble() ?: halfLife
            val u = MirzaPersonalLm(h, maxEntries)
            for (line in lines.drop(1)) {
                if (line.isEmpty()) continue
                val f = line.split('\t')
                when (f[0]) {
                    "h" -> {}
                    "t" -> u.t = f[1].toLong()
                    "a" -> f[1].split(',').map { it.toDouble() }.also { require(it.size == u.a.size) }.forEachIndexed { i, v -> u.a[i] = v }
                    else -> {
                        require(f.size == 6)
                        val c = Count(f[4].toDouble(), f[5].toLong(), f[3])
                        u.levels[f[0].toInt()].getOrPut(f[1]) { LinkedHashMap() }[f[2]] = c
                        u.spelling[f[2]] = f[3]
                    }
                }
            }
            u
        }.getOrNull()
    }
}
