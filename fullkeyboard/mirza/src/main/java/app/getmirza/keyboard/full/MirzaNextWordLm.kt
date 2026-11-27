package app.getmirza.keyboard.full

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import app.getmirza.keyboard.BuildConfig
import app.getmirza.qalam.DirectBoot
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * Persian next words and completions from Mirza's small language model (a TEST model in a test build: MIRZA_FORK.md).
 * After a word and space, and while a word is typed, the strip shows the tables' words at once
 * ([MirzaNextWords], the person's own next words); the model's words for the same text come from [worker] a few
 * milliseconds later and take the first places. The model only adds words to the strip: what space writes is the
 * engine's choice as before, and nothing is learned from the model's words. It reads the words before the cursor on
 * the phone and sends nothing anywhere.
 *
 * The model (assets [MODEL], [PIECES]; put there by scripts/nextword_lm_assets.sh) is loaded on [worker] when the
 * keyboard starts. A build without the files, a phone the engine does not run on, or a phone that fails the speed
 * gate ([MAX_P95_MS]) keeps the tables alone.
 */
object MirzaNextWordLm {
    const val MODEL = "nextword_lm.int8.onnx"
    const val PIECES = "nextword_lm_pieces.tsv"

    /** The speed gate: with the slowest 5% of model runs above this, the model stays off for this install. */
    const val MAX_P95_MS = 20.0

    /** How much text before the cursor is read for the words before (the model sees 59 pieces of them at most). */
    const val LOOK_BEHIND = 300

    /** Starts of the model that may end without an answer (the process died while it loaded) before it stays off. */
    private const val MAX_TRIES = 2

    /** Slow speed gates (each at a later keyboard start) before the model stays off for this install. */
    private const val MAX_SLOW = 3
    private const val GATE_DELAY_MS = 5_000L
    private const val TAG = "MirzaNextWordLm"
    private const val PREFS = "mirza_nextword_lm"

    fun interface Words {
        /** The model's words after [context] that start with the letters [prefix], best first. Runs on [worker]. */
        fun words(context: List<String>, prefix: String): List<String>
    }

    /** The loaded model; null: not loaded (yet), or off. Tests put their own here. */
    @Volatile var words: Words? = null

    /** Set by the app ([MirzaFullKeyboardApp]): the keyboard's tests run under another app and keep the tables alone. */
    @Volatile var allowed = false

    /** The one thread that reads the words before the cursor and runs the model: a key press never waits for it. */
    @Volatile var worker: Executor = Executor { defaultWorker.execute(it) }
    private val defaultWorker by lazy { Executors.newSingleThreadExecutor { r -> Thread(r, "mirza-nextword-lm").apply { isDaemon = true } } }
    private var started = false

    /** Loads the model off the main thread, once per process; the first start after an install runs the speed gate. */
    fun start(context: Context) {
        if (!allowed || started) return
        started = true
        val app = context.applicationContext
        // Its settings are in storage that opens with the phone's first unlock.
        DirectBoot.whenUnlocked(app) {
            worker.execute {
                runCatching { load(app) }.onFailure { android.util.Log.w(TAG, "not loaded, the tables stay: ${it.javaClass.simpleName}: ${it.message}") }
            }
        }
    }

    private fun load(app: Context) {
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val install = "${BuildConfig.VERSION_CODE}:${app.packageManager.getPackageInfo(app.packageName, 0).lastUpdateTime}"
        val measured = prefs.getString("measured", null) == install && prefs.getBoolean("fast", false)
        val slow = if (prefs.getString("slow_install", null) == install) prefs.getInt("slow", 0) else 0
        if (slow >= MAX_SLOW) {
            android.util.Log.i(TAG, "off for this install: too slow $slow times (last p95 ${prefs.getFloat("p95_ms", 0f)} ms)")
            return
        }
        val tries = if (prefs.getString("tried", null) == install) prefs.getInt("tries", 0) else 0
        if (tries >= MAX_TRIES) {
            android.util.Log.w(TAG, "off for this install: $tries starts ended without an answer")
            return
        }
        prefs.edit().putString("tried", install).putInt("tries", tries + 1).commit()

        val pieces = MirzaLmPieces.parse(app.assets.open(PIECES).bufferedReader().use { it.readText() })
        val env = OrtEnvironment.getEnvironment()
        env.setTelemetry(false)                                            // nothing leaves the phone
        val options = OrtSession.SessionOptions().apply { setIntraOpNumThreads(1); setInterOpNumThreads(1) }
        val session = env.createSession(app.assets.open(MODEL).use { it.readBytes() }, options)
        val lm = MirzaLmPredictor(pieces, env, session)
        if (!measured) {
            // Measured once the keyboard has settled, after one run to warm up: a busy start is not the phone's speed.
            Thread.sleep(GATE_DELAY_MS)
            lm.benchmark()
            val speed = speed(lm.benchmark())
            val fast = speed.p95Ms <= MAX_P95_MS
            prefs.edit().putString("measured", install).putBoolean("fast", fast).putFloat("p95_ms", speed.p95Ms.toFloat())
                .putFloat("mean_ms", speed.meanMs.toFloat()).putString("slow_install", install).putInt("slow", if (fast) 0 else slow + 1).apply()
            android.util.Log.i(TAG, "speed gate (${if (fast) "on" else "slow ${slow + 1} of $MAX_SLOW"}, limit p95 $MAX_P95_MS ms): $speed")
            if (!fast) return session.close()
        }
        prefs.edit().putInt("tries", 0).apply()
        words = Words { context, prefix -> lm.predict(context, prefix) }
        android.util.Log.i(TAG, "ready")
    }

    data class Speed(val runs: Int, val meanMs: Double, val p50Ms: Double, val p95Ms: Double, val maxMs: Double) {
        override fun toString() = "runs=$runs mean=%.2f ms p50=%.2f ms p95=%.2f ms max=%.2f ms".format(java.util.Locale.ROOT, meanMs, p50Ms, p95Ms, maxMs)
    }

    /** The speed gate's numbers from the run times (nanoseconds) of [MirzaLmPredictor.benchmark]. */
    fun speed(nanos: LongArray): Speed {
        val ms = nanos.map { it / 1e6 }.sorted()
        fun at(share: Double) = ms[(Math.ceil(share * ms.size).toInt() - 1).coerceIn(0, ms.size - 1)]
        return Speed(ms.size, ms.average(), at(0.5), at(0.95), ms.last())
    }

    // ---- The text the model is asked about (the bench's ngram.runs: the same cleaning the model was trained with) ----

    private const val ZW = '\u200c'
    private const val PUNCTUATION = ".!?\u061f\u061b:\n\u00ab\u00bb()\"\u060c,"

    private fun isArabicBlock(c: Char) = c in '\u0600'..'\u06ff' || c == ZW

    /** Arabic-block punctuation and digits: a "word" with one of them ends the run. */
    private fun notWord(c: Char) = c in '\u0600'..'\u061f' || c in '\u0660'..'\u0669' || c in '\u06f0'..'\u06f9' || c == '\u06d4'

    private fun clean(text: CharSequence): String {
        val out = StringBuilder(text.length)
        for (c in text) {
            when (c) {
                'ي', 'ى' -> out.append('ی')
                'ك' -> out.append('ک')
                'ۀ', 'ة' -> out.append('ه')
                '\u200d', '\u200e', '\u200f', '\u0670', '\u0640', '\u0654' -> {}
                in '\u064b'..'\u0652' -> {}
                else -> out.append(c)
            }
        }
        return out.toString()
    }

    /** The letters typed of a word, as the model takes them (no half-space); null: not a Persian word, the model is not asked. */
    fun prefix(typed: CharSequence): String? =
        clean(typed).replace(ZW.toString(), "").takeIf { p -> p.all { it in '\u0600'..'\u06ff' && !notWord(it) } }

    /**
     * The run of Persian words that ends at the word being typed: [before] is the text before the cursor, which ends
     * with [typed] (the word being typed, or nothing after a finished word). Punctuation, a line end and a Persian
     * digit end a run; other characters (Latin letters) are skipped, as in the model's training text. [cut]: [before]
     * may start inside a word. Null: the field does not show this state (another key came since), nobody is asked.
     */
    fun context(before: CharSequence, typed: CharSequence, cut: Boolean): List<String>? {
        if (!before.endsWith(typed)) return null
        var text = before.subSequence(0, before.length - typed.length)
        // Letters glued to the cursor are a word of their own that the engine is not typing: no next word there.
        if (text.lastOrNull()?.let { it.isLetterOrDigit() || it == ZW } == true) return null
        if (cut) text = text.indexOfFirst { it.isWhitespace() }.let { if (it < 0) "" else text.subSequence(it + 1, text.length) }
        val s = clean(text)
        val run = ArrayList<String>()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (isArabicBlock(c)) {
                var j = i
                while (j < s.length && isArabicBlock(s[j])) j++
                val word = s.substring(i, j).trim(ZW)
                if (word.isEmpty() || word.any(::notWord)) run.clear() else run += word
                i = j
                continue
            }
            if (c in PUNCTUATION) run.clear()
            i++
        }
        return run
    }

    /**
     * The strip with the model's [words]: after a finished word ([typed] empty) they take the first places; while a
     * word is typed they come after the typed word and the word space writes ([highlighted]), which keep their
     * places. The tables' words follow; a word is shown once.
     */
    fun merge(list: List<CharSequence>, highlighted: Int, typed: CharSequence, words: List<String>): List<CharSequence> {
        if (words.isEmpty() || (typed.isNotEmpty() && list.isEmpty())) return list
        val at = if (typed.isEmpty()) 0 else minOf(list.size, maxOf(highlighted, 0) + 1)
        val head = list.subList(0, at)
        val mine = words.filter { word -> head.none { it.toString() == word } }
        return head + mine + list.subList(at, list.size).filter { it.toString() !in mine }
    }
}
