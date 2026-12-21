package app.getmirza.keyboard.full

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.LongBuffer

/**
 * The word search of the next-word language model ([MirzaNextWordLm]): [predict] (words before, letters typed) gives
 * the model's best words. A port of the bench's Python search (lab/small-fa-bench/nextword: small_lm.py `Predictor`
 * and speed_cmp.py `Fast` with the cache): a beam of [BEAM] over sub-word pieces, at most [DEPTH] pieces a word; the
 * pieces must agree with the letters typed, and a word ends where the model's next piece starts a new word.
 *
 * The model (one graph) reads new pieces after a cache of the pieces read before: the words before are read once per
 * word, and each beam step reads one piece per beam on its parent's cache. What a letter's search read stays for the
 * next letters of the same word. Not thread safe: one thread ([MirzaNextWordLm.worker]) calls it.
 */
class MirzaLmPredictor(private val pieces: MirzaLmPieces, private val env: OrtEnvironment, private val session: OrtSession) : MirzaNextWordLm.Engine {
    private val n = pieces.size
    /** A piece's letters (without the word-start mark); a half-space may be among them. */
    private val text = Array(n) { i -> if (i > MirzaLmPieces.START) pieces.pieces[i].trimStart(MirzaLmPieces.WORD_START) else "" }
    private val start = BooleanArray(n) { pieces.pieces[it].startsWith(MirzaLmPieces.WORD_START) }
    /** The pieces that end the word before them: a word start, or the start of a new run. */
    private val ends = (0 until n).filter { start[it] || it == MirzaLmPieces.START }.toIntArray()
    private val valid = BooleanArray(n) { i ->
        text[i].isNotEmpty() && text[i].codePoints().allMatch { Character.isLetter(it) || it == ZW.code || pieces.wordMarks.indexOf(it.toChar()) >= 0 }
    }
    /** A piece's letters as typed: the half-space is not a letter of the prefix. */
    private val key = Array(n) { text[it].replace(ZW_STRING, "") }
    private val masks = HashMap<Pair<String, Boolean>, IntArray>()

    private var base = IntArray(0)
    /** The cache of [base], as the model gives it: (layers, 1, heads, base pieces, [WIDTH]); null: not read yet. */
    private var baseK: FloatArray? = null
    private var baseV: FloatArray? = null
    /** Per beam (its pieces after [base]): the next piece's log-probabilities, and its own part of the cache (layers, heads, its pieces, [WIDTH]). */
    private val rows = HashMap<List<Int>, FloatArray>()
    private val tails = HashMap<List<Int>, Pair<FloatArray, FloatArray>>()

    /** Model runs since the start (the speed gate and the tests read it). */
    var passes = 0
        private set

    private class Beam(val logp: Double, val pieces: List<Int>, val text: String)

    /** The model's words after [context] that start with the letters [prefix] (no half-space in it), best first, at most [max]. */
    override fun predict(context: List<String>, prefix: String): List<String> = predict(context, prefix, 3)

    fun predict(context: List<String>, prefix: String, max: Int = 3): List<String> = search(context, prefix).take(max).map { it.first }

    /** Starts a question after [context]: what was read of the same words before is kept. */
    private fun use(context: List<String>) {
        val ids = intArrayOf(MirzaLmPieces.START) + (if (context.isEmpty()) IntArray(0) else pieces.encode(context.joinToString(" ")))
        val now = ids.copyOfRange(maxOf(0, ids.size - CONTEXT), ids.size)
        if (!now.contentEquals(base) || baseK == null) {
            // Read again from the start even when only a word was added: the model quantizes each run's input as a
            // whole, so a read in parts gives other numbers (card 31JOTgnz: 289 of 300 golden cases instead of 298).
            base = now; baseK = null; baseV = null; rows.clear(); tails.clear()
        } else if (rows.size > KEPT_ROWS) {
            // A very long word: only what was read of the words before is kept (the same answers, read again).
            val root = rows[emptyList()]
            rows.clear(); tails.clear()
            if (root != null) rows[emptyList()] = root
        }
        if (masks.size > KEPT_MASKS) masks.clear()
    }

    /** The search's words after [context] that start with [prefix], with their log-probability as whole words, best first. */
    override fun search(context: List<String>, prefix: String): List<Pair<String, Double>> {
        // The touch areas and the strip ask the same question after each letter (review of alpha72): once is enough.
        val ask = context to prefix
        if (ask == lastAsk) return lastAnswer
        val answer = searchNow(context, prefix)
        lastAsk = ask
        lastAnswer = answer
        return answer
    }

    /** The last question and its answer; the worker is the only caller, so no lock. */
    private var lastAsk: Pair<List<String>, String>? = null
    private var lastAnswer: List<Pair<String, Double>> = emptyList()

    private fun searchNow(context: List<String>, prefix: String): List<Pair<String, Double>> {
        use(context)
        var beams = listOf(Beam(0.0, emptyList(), ""))
        val done = LinkedHashMap<String, Pair<Double, String>>()
        for (depth in 0..DEPTH) {
            read(beams.map { it.pieces })
            val next = ArrayList<Beam>()
            for (beam in beams) {
                val row = rows.getValue(beam.pieces)
                val typed = beam.text.replace(ZW_STRING, "")
                if (beam.pieces.isNotEmpty() && typed.startsWith(prefix)) {
                    val end = beam.logp + logSumExp(row, ends)
                    if (end > (done[typed]?.first ?: -1e9)) done[typed] = end to beam.text
                }
                if (depth == DEPTH) continue
                val rest = if (typed.length < prefix.length) prefix.substring(typed.length) else ""
                for (id in top(row, allowed(rest, beam.pieces.isEmpty()))) next += Beam(beam.logp + row[id], beam.pieces + id, beam.text + text[id])
            }
            beams = next.sortedByDescending { it.logp }.take(BEAM)
            if (beams.isEmpty()) break
        }
        return done.values.sortedByDescending { it.first }.map { it.second to it.first }
    }

    /**
     * Each of [words] as the next whole word after [context]: its log-probability (its pieces in turn, then a word
     * end), from one model run per piece depth for all the words together. NaN: a word the pieces cannot write (a
     * Latin word, an unknown letter). Null: [deadline] ([System.nanoTime]) passed before the answer; the caller keeps
     * its own order.
     */
    override fun score(context: List<String>, words: List<String>, deadline: Long): DoubleArray? {
        use(context)
        val ids = words.map { w -> pieces.encode(w).takeIf { it.isNotEmpty() && MirzaLmPieces.UNKNOWN !in it && start[it[0]] }?.toList() }
        val longest = ids.maxOfOrNull { it?.size ?: 0 } ?: 0
        if (System.nanoTime() > deadline) return null
        read(listOf(emptyList()))
        for (d in 1..longest) {
            if (System.nanoTime() > deadline) return null
            read(ids.mapNotNull { it?.takeIf { p -> p.size >= d }?.subList(0, d) }.distinct())
        }
        if (System.nanoTime() > deadline) return null
        return DoubleArray(words.size) { i ->
            val p = ids[i] ?: return@DoubleArray Double.NaN
            var sum = 0.0
            for (j in p.indices) sum += rows.getValue(p.subList(0, j))[p[j]]
            sum + logSumExp(rows.getValue(p), ends)
        }
    }

    /** The pieces a beam may take next: [rest] are the typed letters it has not covered yet; [first]: the word's first piece. */
    private fun allowed(rest: String, first: Boolean): IntArray = masks.getOrPut(rest to first) {
        (0 until n).filter { i ->
            (start[i] == first && valid[i] && (rest.isEmpty() || (key[i].isNotEmpty() && (key[i].startsWith(rest) || rest.startsWith(key[i]))))) ||
                (!first && text[i] == ZW_STRING) // a half-space piece adds no letter
        }.toIntArray()
    }

    /** The [BEAM] best of [among] in [row], best first. */
    private fun top(row: FloatArray, among: IntArray): IntArray {
        val best = IntArray(BEAM) { -1 }
        for (id in among) {
            val v = row[id]
            var at = BEAM
            while (at > 0 && (best[at - 1] < 0 || row[best[at - 1]] < v)) at--
            if (at == BEAM) continue
            for (j in BEAM - 1 downTo at + 1) best[j] = best[j - 1]
            best[at] = id
        }
        return best.filter { it >= 0 }.toIntArray()
    }

    private fun logSumExp(row: FloatArray, among: IntArray): Double {
        var max = Double.NEGATIVE_INFINITY
        for (id in among) if (row[id] > max) max = row[id].toDouble()
        var sum = 0.0
        // A piece more than [NEGLIGIBLE] below the most likely one adds under e^-30 each: 16,000 of them change the
        // sum by less than 1e-8, far below the model's own (8-bit) precision. Most pieces are that far below.
        val floor = max - NEGLIGIBLE
        for (id in among) { val v = row[id]; if (v > floor) sum += Math.exp(v - max) }
        return max + Math.log(sum)
    }

    /** Makes [rows] hold every beam of [beams]: the words before are read once, then one new piece per beam not read yet. */
    private fun read(beams: List<List<Int>>) {
        if (baseK == null) {
            run(LongArray(base.size) { base[it].toLong() }, 1, 0, { _, _ -> }) { row, k, v ->
                rows[emptyList()] = row.floats(0, n)
                baseK = k.floats(0, k.limit())
                baseV = v.floats(0, v.limit())
            }
        }
        val need = beams.filter { it !in rows }
        if (need.isEmpty()) return
        val t = base.size
        val d = need[0].size // the beams of one step have the same number of pieces
        val b = need.size
        val parents = need.map { if (d == 1) null else tails.getValue(it.subList(0, d - 1)) }
        run(LongArray(b) { need[it][d - 1].toLong() }, b, t + d - 1, { k, v ->
            stack(k, baseK!!, parents.map { it?.first }, t, d - 1)
            stack(v, baseV!!, parents.map { it?.second }, t, d - 1)
        }) { row, k, v ->
            for ((j, beam) in need.withIndex()) {
                rows[beam] = row.floats(j * n, n)
                tails[beam] = tail(k, j, b, t, d) to tail(v, j, b, t, d)
            }
        }
    }

    /** Writes the cache of [parents] (each: [base]'s cache then its own [own] pieces) into [out] as one model input (layers, beams, heads, t + own, [WIDTH]). */
    private fun stack(out: FloatBuffer, base: FloatArray, parents: List<FloatArray?>, t: Int, own: Int) {
        for (l in 0 until LAYERS) for (parent in parents) for (h in 0 until HEADS) {
            out.put(base, (l * HEADS + h) * t * WIDTH, t * WIDTH)
            if (parent != null) out.put(parent, (l * HEADS + h) * own * WIDTH, own * WIDTH)
        }
    }

    /** Beam [j]'s own [d] pieces of the model's new cache [k] (layers, [b], heads, [t] + [d], [WIDTH]). */
    private fun tail(k: FloatBuffer, j: Int, b: Int, t: Int, d: Int): FloatArray {
        val out = FloatArray(LAYERS * HEADS * d * WIDTH)
        for (l in 0 until LAYERS) for (h in 0 until HEADS) {
            k.position((((l * b + j) * HEADS + h) * (t + d) + t) * WIDTH)
            k.get(out, (l * HEADS + h) * d * WIDTH, d * WIDTH)
        }
        return out
    }

    /** [size] floats of this buffer from [at], as an array of their own. */
    private fun FloatBuffer.floats(at: Int, size: Int): FloatArray = FloatArray(size).also { position(at); get(it) }

    /**
     * The model's inputs (the cache) and outputs, kept from run to run in native memory and grown when a run needs
     * more: the engine reads and writes them in place, so the caches (megabytes at each step) are not copied onto
     * the heap and dropped at every run (card 31JOTgnz). Only [read]'s callers take what they keep.
     */
    private val buffers = arrayOfNulls<FloatBuffer>(5)

    private fun buffer(i: Int, size: Int): FloatBuffer {
        val old = buffers[i]
        val b = if (old != null && old.capacity() >= size) old else direct(size).also { buffers[i] = it }
        b.clear()
        b.limit(size)
        return b
    }

    /**
     * One model run: [ids] are [batch] rows of new pieces after a cache of [past] pieces per row, which [fill] writes
     * into the two (key, value) buffers it is given, each exactly that size. [take] reads the outputs (the next
     * pieces' log-probabilities, (batch, pieces), and the new cache) before they are written again.
     */
    private fun run(ids: LongArray, batch: Int, past: Int, fill: (FloatBuffer, FloatBuffer) -> Unit, take: (FloatBuffer, FloatBuffer, FloatBuffer) -> Unit) {
        passes++
        val size = LAYERS * batch * HEADS * past * WIDTH
        val kIn = buffer(0, size)
        val vIn = buffer(1, size)
        fill(kIn, vIn)
        check(kIn.position() == size && vIn.position() == size) { "cache input ${kIn.position()} of $size" }
        kIn.flip(); vIn.flip()
        val newSize = LAYERS * batch * HEADS * (past + ids.size / batch) * WIDTH
        val rowOut = buffer(2, batch * n)
        val kOut = buffer(3, newSize)
        val vOut = buffer(4, newSize)
        fun shape(pieces: Int) = longArrayOf(LAYERS.toLong(), batch.toLong(), HEADS.toLong(), pieces.toLong(), WIDTH.toLong())
        OnnxTensor.createTensor(env, LongBuffer.wrap(ids), longArrayOf(batch.toLong(), (ids.size / batch).toLong())).use { idsIn ->
            OnnxTensor.createTensor(env, kIn, shape(past)).use { k ->
                OnnxTensor.createTensor(env, vIn, shape(past)).use { v ->
                    OnnxTensor.createTensor(env, rowOut, longArrayOf(batch.toLong(), n.toLong())).use { row ->
                        OnnxTensor.createTensor(env, kOut, shape(past + ids.size / batch)).use { kNew ->
                            OnnxTensor.createTensor(env, vOut, shape(past + ids.size / batch)).use { vNew ->
                                session.run(mapOf("ids" to idsIn, "pk" to k, "pv" to v), mapOf("row" to row, "k" to kNew, "v" to vNew)).close()
                                take(rowOut, kOut, vOut)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun direct(size: Int): FloatBuffer = ByteBuffer.allocateDirect(size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()

    /**
     * The speed gate's measure, which turns the model on or off (unchanged in 1.1.0, owner 10 Dec 2026): [rounds]
     * times a read of 20 pieces, then 4 steps of 4 beams on a cache of 20 to 23 pieces, after one round that is not
     * counted. Returns each run's time in nanoseconds. The pieces are fixed numbers: no text of the person is read.
     * The whole answer's time is telemetry only ([MirzaNextWordLm.lookups]).
     */
    override fun benchmark(): LongArray = benchmark(20)

    override fun close() = session.close()

    fun benchmark(rounds: Int = 20): LongArray {
        val times = ArrayList<Long>(rounds * 5)
        val t = 20
        for (round in 0..rounds) {
            val count = round > 0
            var k = FloatArray(0)
            var v = FloatArray(0)
            var t0 = System.nanoTime()
            run(LongArray(t) { 2L + (round * 31 + it * 7) % (n - 2) }, 1, 0, { _, _ -> }) { _, kk, vv -> k = kk.floats(0, kk.limit()); v = vv.floats(0, vv.limit()) }
            if (count) times += System.nanoTime() - t0
            var own: List<Pair<FloatArray, FloatArray>?> = List(BEAM) { null }
            for (d in 1..4) {
                t0 = System.nanoTime()
                val parents = own
                run(LongArray(BEAM) { 2L + (round * 17 + d * 5 + it) % (n - 2) }, BEAM, t + d - 1, { kb, vb ->
                    stack(kb, k, parents.map { it?.first }, t, d - 1)
                    stack(vb, v, parents.map { it?.second }, t, d - 1)
                }) { _, kk, vv -> own = List(BEAM) { tail(kk, it, BEAM, t, d) to tail(vv, it, BEAM, t, d) } }
                if (count) times += System.nanoTime() - t0
            }
        }
        return times.toLongArray()
    }

    companion object {
        const val BEAM = 4
        const val DEPTH = 4
        /** The model sees 64 pieces: the last 59 of the words before, and the word's own. */
        const val CONTEXT = 59
        const val LAYERS = 6
        const val HEADS = 4
        const val WIDTH = 64
        const val ZW = '‌'
        private const val ZW_STRING = "‌"
        private const val KEPT_ROWS = 64
        private const val KEPT_MASKS = 64
        private const val NEGLIGIBLE = 30.0
    }
}
