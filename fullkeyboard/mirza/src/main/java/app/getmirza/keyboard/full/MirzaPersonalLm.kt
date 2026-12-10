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
 * Cost per question (review of 38796346): U is computed only for the words asked about (three map reads each), from
 * running totals per history; the person's own words offered come from short best-first lists ([TOP]) per history
 * and, for the typed letters, per first letter. Nothing scans all learned words on a question.
 *
 * Nothing leaves the phone. The keyboard teaches it only with words the person typed or picked, where the model may
 * read the text (MirzaFullKeyboardService). Thread safe.
 */
class MirzaPersonalLm(private val halfLife: Double = HALF_LIFE, private val maxEntries: Int = MAX_ENTRIES) {
    /** A fading count; [rank] = ln(value) − time·ln g orders counts of one history at any later time (it never falls). */
    private class Count(var value: Double, var time: Long, var word: String, var hits: Int) { var rank = 0.0 }

    /** One history's words, the faded sum of their counts kept as it goes, and its best [TOP] words. */
    private class Node {
        val words = LinkedHashMap<String, Count>()
        var total = 0.0
        var totalTime = 0L
        val top = ArrayList<String>(TOP + 1)
    }

    private val lnG = Math.log(0.5) / halfLife
    private var t = 0L
    /** Level 0: after the last two words; 1: after the last word («<s>»: at a run's start); 2: alone (history ""). */
    private val levels = Array(3) { LinkedHashMap<String, Node>() }
    /** The best single words per first letter: the person's words for the letters typed. */
    private val byLetter = HashMap<Char, ArrayList<String>>()
    private val a = DoubleArray(BUCKETS.size) { START_WEIGHT }

    /** Changes since the start; the store is written only when this moved. */
    var version = 0L
        @Synchronized get
        private set

    /** Lines a [decode] skipped (damaged). */
    var skipped = 0
        private set

    /** Words learned since the start (or the last [clear]). */
    val words: Int @Synchronized get() = t.toInt()

    /** Counts kept, all levels. */
    val entries: Int @Synchronized get() = levels.sumOf { l -> l.values.sumOf { it.words.size } }

    /** Spellings kept (one per single word). */
    val spellings: Int @Synchronized get() = levels[2][""]?.words?.size ?: 0

    private fun value(c: Count) = c.value * Math.exp(lnG * (t - c.time))
    private fun n(node: Node) = node.total * Math.exp(lnG * (t - node.totalTime))

    private fun histories(ctx: List<String>): Array<String?> = arrayOf(
        if (ctx.size >= 2) key(ctx[ctx.size - 2]) + " " + key(ctx.last()) else null,
        if (ctx.isNotEmpty()) key(ctx.last()) else START,
        "",
    )

    private fun nodes(ctx: List<String>): Array<Node?> {
        val hs = histories(ctx)
        return Array(3) { lvl -> hs[lvl]?.let { levels[lvl][it] }?.takeIf { it.words.isNotEmpty() } }
    }

    /** U(k): Witten-Bell from the single words up ([nodes] of the context). */
    private fun u(nodes: Array<Node?>, k: String): Double {
        var p = 0.0
        for (lvl in 2 downTo 0) {
            val node = nodes[lvl] ?: continue
            val n = n(node)
            if (n <= 0) continue
            val lam = n / (n + node.words.size)
            p = (1 - lam) * p + lam * (node.words[k]?.let(::value) ?: 0.0) / n
        }
        return p
    }

    private fun nCtx(nodes: Array<Node?>) = nodes[1]?.let(::n) ?: 0.0

    /** U(·|[ctx]) over the words this person wrote (keys without the half-space), and the count after the last word. For tests. */
    @Synchronized fun prob(ctx: List<String>): Pair<Map<String, Double>, Double> {
        val ns = nodes(ctx)
        val keys = LinkedHashSet<String>()
        ns.forEach { it?.words?.keys?.let(keys::addAll) }
        return keys.associateWith { u(ns, it) } to nCtx(ns)
    }

    /** The mixing weight for a context with [nCtx] counts after its last word. */
    @Synchronized fun weight(nCtx: Double): Double = a[bucket(nCtx)]

    private fun bucket(nCtx: Double): Int = BUCKETS.indices.last { nCtx >= BUCKETS[it] }

    /** Puts [k] in its place in [top] (best first by rank, at most [TOP]); ranks only rise, so this is exact. */
    private fun place(top: ArrayList<String>, words: Map<String, Count>, k: String) {
        val r = words.getValue(k).rank
        top.remove(k)
        var i = 0
        while (i < top.size && words.getValue(top[i]).rank >= r) i++
        if (i < TOP) {
            top.add(i, k)
            if (top.size > TOP) top.removeAt(TOP)
        }
    }

    /**
     * [word] was written after [ctx]. [pm]: the model's probability of it there (null: not known, the weight stays).
     */
    @Synchronized fun learn(ctx: List<String>, word: String, pm: Double?) {
        val k = key(word)
        if (k.isEmpty()) return
        val ns = nodes(ctx)
        val pu = u(ns, k)
        if (pm != null && pu + pm > 0) {
            val i = bucket(nCtx(ns))
            val post = a[i] * pu / (a[i] * pu + (1 - a[i]) * pm)
            a[i] = (a[i] + STEP * (post - a[i])).coerceIn(MIN_WEIGHT, MAX_WEIGHT)
        }
        t++
        for ((lvl, h) in histories(ctx).withIndex()) {
            if (h == null) continue
            val node = levels[lvl].getOrPut(h) { Node() }
            node.total = n(node) + 1
            node.totalTime = t
            val c = node.words[k]
            if (c == null) node.words[k] = Count(1.0, t, word, 1).also { it.rank = -lnG * t }
            else { c.value = value(c) + 1; c.time = t; c.word = word; c.hits++; c.rank = Math.log(c.value) - lnG * t }
            place(node.top, node.words, k)
            if (lvl == 2) place(byLetter.getOrPut(k[0]) { ArrayList(TOP + 1) }, node.words, k)
        }
        version++
    }

    /**
     * [model]: the model's words for [ctx] and [prefix] with their log-probabilities. Returns the model's words and the
     * person's best words that start with [prefix] (written at least [MIN_HITS] times), best first by P = a·U + (1−a)·M,
     * as log P. With nothing learned the model's order is kept.
     */
    @Synchronized fun mix(ctx: List<String>, prefix: String, model: List<Pair<String, Double>>): List<Pair<String, Double>> {
        val ns = nodes(ctx)
        val w = a[bucket(nCtx(ns))]
        val out = LinkedHashMap<String, Pair<String, Double>>()
        for ((word, lp) in model) {
            val k = key(word)
            if (k in out) continue
            out[k] = word to (1 - w) * Math.exp(lp) + w * u(ns, k)
        }
        val single = levels[2][""]?.words
        if (single != null) {
            val p = key(prefix)
            val lists = listOfNotNull(ns[0]?.top, ns[1]?.top, if (p.isEmpty()) ns[2]?.top else byLetter[p[0]])
            for (list in lists) for (k in list) {
                if (k in out || !k.startsWith(p)) continue
                val c = single[k] ?: continue
                if (c.hits < MIN_HITS) continue
                val pu = u(ns, k)
                if (pu > 0) out[k] = c.word to w * pu
            }
        }
        return out.values.filter { it.second > 0 }.sortedByDescending { it.second }.map { it.first to Math.log(it.second) }
    }

    /** [logp] (the model's log-probabilities of [words], NaN: none) mixed with the person's: log P; null stays null. */
    @Synchronized fun mixScores(ctx: List<String>, words: List<String>, logp: DoubleArray?): DoubleArray? {
        if (logp == null) return null
        val ns = nodes(ctx)
        val w = a[bucket(nCtx(ns))]
        return DoubleArray(words.size) { i ->
            val pu = u(ns, key(words[i]))
            val pm = logp.getOrNull(i)?.takeIf { !it.isNaN() }?.let { Math.exp(it) } ?: 0.0
            if (pu <= 0 && pm <= 0) Double.NaN else Math.log(w * pu + (1 - w) * pm)
        }
    }

    // ---- What the keyboard asks and what the person writes --------------------------------------------------------

    private var seenFor: List<String>? = null
    private val seen = HashMap<String, Double>()

    /** The model's answers for [ctx] (whole-word log-probabilities): the model's side of the EM step when a word is written there. */
    @Synchronized fun seen(ctx: List<String>, answers: List<Pair<String, Double>>) {
        val last2 = ctx.takeLast(2)
        if (seenFor != last2) { seenFor = last2; seen.clear() }
        for ((w, lp) in answers) { val k = key(w); if (lp > (seen[k] ?: Double.NEGATIVE_INFINITY)) seen[k] = lp }
    }

    /**
     * The person wrote [word] after [ctx] (typed or picked). The model's probability is from the answers [seen] for
     * these words before; a word outside them gets [PM_FLOOR] (the reference scores M for every word: it is small, not
     * none); with no answers seen there the weight is left alone.
     */
    @Synchronized fun wrote(ctx: List<String>, word: String) {
        val pm = if (seenFor == ctx.takeLast(2) && seen.isNotEmpty()) seen[key(word)]?.let { Math.exp(it) } ?: PM_FLOOR else null
        learn(ctx, word, pm)
    }

    /** Forgets everything learned («پاک کردن یادگیری»). */
    @Synchronized fun clear() {
        t = 0
        levels.forEach { it.clear() }
        byLetter.clear()
        a.fill(START_WEIGHT)
        seenFor = null
        seen.clear()
        version++
    }

    /** Keeps at most [maxEntries] counts per level, the largest after fading; the dropped words' spellings go with them. */
    @Synchronized fun prune() {
        var dropped = false
        for ((lvl, level) in levels.withIndex()) {
            val size = level.values.sumOf { it.words.size }
            if (size <= maxEntries) continue
            val all = ArrayList<Triple<Node, String, Double>>(size)
            for (node in level.values) for ((k, c) in node.words) all += Triple(node, k, value(c))
            all.sortByDescending { it.third }
            val touched = HashSet<Node>()
            for ((node, k, _) in all.subList(maxEntries, all.size)) { node.words.remove(k); touched += node }
            level.values.removeAll { it.words.isEmpty() }
            touched.forEach(::rebuild)
            if (lvl == 2) rebuildLetters()
            dropped = true
        }
        if (dropped) version++
    }

    /** A node's sum and best list again from its counts (after a prune or a load). */
    private fun rebuild(node: Node) {
        node.total = node.words.values.sumOf(::value)
        node.totalTime = t
        node.top.clear()
        node.words.entries.sortedByDescending { it.value.rank }.take(TOP).mapTo(node.top) { it.key }
    }

    private fun rebuildLetters() {
        byLetter.clear()
        val single = levels[2][""]?.words ?: return
        for ((k, _) in single.entries.sortedByDescending { it.value.rank }) {
            val list = byLetter.getOrPut(k[0]) { ArrayList(TOP + 1) }
            if (list.size < TOP) list += k
        }
    }

    /** The layer as text for the phone's own storage: counts and weights, never sent anywhere. */
    @Synchronized fun encode(): String = buildString {
        append(HEADER).append('\n')
        append("h\t").append(halfLife).append('\n')
        append("t\t").append(t).append('\n')
        append("a\t").append(a.joinToString(",")).append('\n')
        for ((lvl, level) in levels.withIndex()) for ((h, node) in level) for ((k, c) in node.words)
            append(lvl).append('\t').append(h).append('\t').append(k).append('\t').append(c.word).append('\t')
                .append(c.value).append('\t').append(c.time).append('\t').append(c.hits).append('\n')
    }

    companion object {
        const val HALF_LIFE = 20_000.0
        /** Counts kept per level (three levels). The layer's added time per question at this size: keyboard/TYPING_BENCH.md. */
        const val MAX_ENTRIES = 60_000
        val BUCKETS = doubleArrayOf(0.0, 1.0, 3.0, 10.0, 50.0)
        const val START_WEIGHT = 0.2
        const val STEP = 0.02
        const val MIN_WEIGHT = 0.02
        const val MAX_WEIGHT = 0.95
        /** M for a written word outside the model's answers in the EM step (the answers' last is often near 1e-3). */
        const val PM_FLOOR = 1e-4
        /** A word only the person knows is offered from this many times written. */
        const val MIN_HITS = 2
        /** The best words kept per history and per first letter for the strip. */
        const val TOP = 8
        private const val START = "<s>"
        private const val HEADER = "mirza-personal-lm 2"

        /** A word as the model's letters are typed: no half-space. */
        fun key(word: String) = word.replace("‌", "")

        /**
         * The layer from [encode]'s text; null: not this format. A damaged line is skipped and counted ([skipped]);
         * values out of range are clamped (weights) or the count is dropped (a count that is not a positive number).
         */
        fun decode(text: String, halfLife: Double = HALF_LIFE, maxEntries: Int = MAX_ENTRIES): MirzaPersonalLm? {
            val lines = text.split('\n')
            if (lines.firstOrNull() != HEADER) return null
            val h = lines.firstOrNull { it.startsWith("h\t") }?.substringAfter('\t')?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 } ?: halfLife
            val u = MirzaPersonalLm(h, maxEntries)
            u.t = lines.firstOrNull { it.startsWith("t\t") }?.substringAfter('\t')?.toLongOrNull()?.coerceAtLeast(0) ?: 0
            var bad = 0
            for (line in lines.drop(1)) {
                if (line.isEmpty()) continue
                val f = line.split('\t')
                val ok = runCatching {
                    when (f[0]) {
                        "h", "t" -> true
                        "a" -> {
                            val v = f[1].split(',').map { it.toDouble() }
                            if (v.size != u.a.size) false
                            else { v.forEachIndexed { i, x -> u.a[i] = if (x.isNaN()) START_WEIGHT else x.coerceIn(MIN_WEIGHT, MAX_WEIGHT) }; true }
                        }
                        else -> {
                            val lvl = f[0].toInt()
                            val value = f[4].toDouble()
                            if (f.size != 7 || lvl !in 0..2 || f[2].isEmpty() || !value.isFinite() || value <= 0) false
                            else {
                                val c = Count(value, f[5].toLong().coerceIn(0, u.t), f[3], f[6].toInt().coerceAtLeast(1))
                                c.rank = Math.log(c.value) - u.lnG * c.time
                                u.levels[lvl].getOrPut(f[1]) { Node() }.words[f[2]] = c
                                true
                            }
                        }
                    }
                }.getOrDefault(false)
                if (!ok) bad++
            }
            u.levels.forEach { level -> level.values.forEach(u::rebuild) }
            u.rebuildLetters()
            u.skipped = bad
            return u
        }
    }
}
