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
    /** Names of the model's files: in a pack (MirzaPackKind.LANGUAGE_MODEL*), or in the assets of a test build (-PlmTest=true). */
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
    private const val GATE_EVENT = "full_lm_speed_gate"
    private const val EXHAUSTED_EVENT = "full_lm_tries_exhausted"
    private const val PREFS = "mirza_nextword_lm"

    fun interface Words {
        /** The model's words after [context] that start with the letters [prefix], best first. Runs on [worker]. */
        fun words(context: List<String>, prefix: String): List<String>
    }

    /** What the loader runs: the speed gate's runs and the word search. [MirzaLmPredictor] is the model; tests put a fake. */
    interface Engine : AutoCloseable {
        /** The run times (nanoseconds) of the speed gate, after a warm-up. */
        fun benchmark(): LongArray
        fun predict(context: List<String>, prefix: String): List<String>
    }

    /** Opens the engine from the model's bytes and pieces; tests put a fake here (no engine, no model file needed). */
    @Volatile var engine: (ByteArray, MirzaLmPieces) -> Engine = { model, pieces ->
        val env = OrtEnvironment.getEnvironment()
        env.setTelemetry(false)                                            // nothing leaves the phone
        val options = OrtSession.SessionOptions().apply { setIntraOpNumThreads(1); setInterOpNumThreads(1) }
        MirzaLmPredictor(pieces, env, env.createSession(model, options))
    }

    /** The loaded model; null: not loaded (yet), or off. Tests put their own here. */
    @Volatile var words: Words? = null

    /** Set by the app ([MirzaFullKeyboardApp]): the keyboard's tests run under another app and keep the tables alone. */
    @Volatile var allowed = false

    /** The one thread that reads the words before the cursor and runs the model: a key press never waits for it. */
    @Volatile var worker: Executor = Executor { defaultWorker.execute(it) }
    private val defaultWorker by lazy { Executors.newSingleThreadExecutor { r -> Thread(r, "mirza-nextword-lm").apply { isDaemon = true } } }
    private var started = false

    /** The speed gate's measure (nanoseconds per run, after a warm-up); tests put their own here. */
    @Volatile var gate: (Engine) -> Speed = { lm -> lm.benchmark(); speed(lm.benchmark()) }

    /** The wait before the gate, so that a busy start is not measured (tests set it to 0). */
    @Volatile var gateDelayMs = GATE_DELAY_MS

    /**
     * The loader's usage events (numbers and the kind's name only, never text): the speed gate's result and the start
     * whose count of unanswered starts ran out. Sent by [MirzaPacks.report], so a private keyboard sends none.
     */
    @Volatile var report: (Pair<String, Map<String, Any?>>) -> Unit = { MirzaPacks.report(it) }

    /** The packs kinds the model comes from (downloaded and dropped together). */
    val KINDS = setOf(MirzaPackKind.LANGUAGE_MODEL, MirzaPackKind.LANGUAGE_MODEL_PIECES)

    /** The loader's states: [Off] (no model: not loaded, or switched off), [Loading] (its start), [Ready] (its words are asked). */
    sealed interface State {
        data object Off : State
        data class Loading(val generation: Int) : State
        data class Ready(val generation: Int) : State
    }

    private val lock = Any()
    /** Counts the loads and the switch-offs; a load or an answer of an older generation is dropped. Guarded by [lock]. */
    private var generation = 0
    @Volatile var state: State = State.Off
        private set

    /** The loaded model and the generation it belongs to; null: nothing to ask. */
    fun ready(): Pair<Int, Words>? = synchronized(lock) { words?.let { generation to it } }

    /** An answer or a load of generation [gen] is still wanted: the model was not switched off or loaded again since. */
    fun isCurrent(gen: Int): Boolean = synchronized(lock) { gen == generation }

    /** Stops asking the model (a pack in use was switched off or taken back); the tables stay. A load still in its start is dropped. */
    fun unload() = synchronized(lock) {
        generation++
        state = State.Off
        words = null
    }

    /** The files the model runs from, and the key its speed gate is kept under: a pack's file, else the build's assets. */
    private class Files(val key: String, val pack: MirzaPacks.ModelFiles?, val model: ByteArray, val pieces: String)

    /** Loads the model off the main thread, once per process; the first start after a download runs the speed gate. */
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

    /** The key the counters are kept under for this build's copy in its assets (the owner's test build bundles it). */
    private fun assetKey(app: Context) = "asset:${BuildConfig.VERSION_CODE}:${app.packageManager.getPackageInfo(app.packageName, 0).lastUpdateTime}"

    private fun assetFiles(app: Context, key: String): Files? {
        val model = runCatching { app.assets.open(MODEL).use { it.readBytes() } }.getOrNull() ?: return null
        val pieces = runCatching { app.assets.open(PIECES).bufferedReader().use { it.readText() } }.getOrNull() ?: return null
        return Files(key, null, model, pieces)
    }

    internal fun load(app: Context) {
        val gen = synchronized(lock) {
            generation++
            generation.also { state = State.Loading(it) }
        }
        try {
            loadModel(app, gen)
        } finally {
            synchronized(lock) { if (state == State.Loading(gen)) state = State.Off }
        }
    }

    private fun loadModel(app: Context, gen: Int) {
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        // The pack in use (its refs only), else this build's copy. The counters are checked before any file is read.
        val refs = MirzaPacks.modelInUse()
        val key = refs?.let { "pack:${it.modelRef}" } ?: assetKey(app)
        val slow = if (prefs.getString("slow_key", null) == key) prefs.getInt("slow", 0) else 0
        if (slow >= MAX_SLOW) {
            android.util.Log.i(TAG, "off for this file: too slow $slow times (last p95 ${prefs.getFloat("p95_ms", 0f)} ms)")
            return
        }
        val tries = if (prefs.getString("tried", null) == key) prefs.getInt("tries", 0) else 0
        if (tries >= MAX_TRIES) {
            android.util.Log.w(TAG, "off for this file: $tries starts ended without an answer")
            report(EXHAUSTED_EVENT to mapOf("kind" to MirzaPackKind.LANGUAGE_MODEL.id, "tries" to tries))
            refs?.let { MirzaPacks.modelFailed(it.modelRef, "unanswered") }
            return
        }
        val files = (if (refs != null) MirzaPacks.modelFiles(refs)?.let { Files(key, it, it.model, it.pieces) } else assetFiles(app, key))
            ?: return
        prefs.edit().putString("tried", key).putInt("tries", tries + 1).commit()

        val pieces = MirzaLmPieces.parse(files.pieces)
        val lm = try {
            engine(files.model, pieces)
        } catch (t: Throwable) {
            // Out of memory is the phone's, not the file's: the pack is dropped, and may be downloaded again.
            files.pack?.let { MirzaPacks.modelFailed(it.modelRef, if (t is OutOfMemoryError) "memory" else "unreadable") }
            throw t
        }
        // The pack's files read and the engine made a session: the start counts as good (the way back is confirmed later).
        files.pack?.let { MirzaPacks.modelLoaded(it.modelRef, it.piecesRef) }
        val measured = prefs.getString("measured", null) == key && prefs.getBoolean("fast", false)
        if (!measured) {
            // Measured once the keyboard has settled, after a warm-up: a busy start is not the phone's speed.
            Thread.sleep(gateDelayMs)
            val speed = gate(lm)
            val fast = speed.p95Ms <= MAX_P95_MS
            val count = if (fast) 0 else slow + 1
            prefs.edit().putString("measured", key).putBoolean("fast", fast).putFloat("p95_ms", speed.p95Ms.toFloat())
                .putFloat("mean_ms", speed.meanMs.toFloat()).putString("slow_key", key).putInt("slow", count).putInt("tries", 0).apply()
            android.util.Log.i(TAG, "speed gate (${if (fast) "on" else "slow $count of $MAX_SLOW"}, limit p95 $MAX_P95_MS ms): $speed")
            report(GATE_EVENT to mapOf("kind" to MirzaPackKind.LANGUAGE_MODEL.id, "result" to if (fast) "on" else "slow",
                "p95_ms" to Math.round(speed.p95Ms * 100) / 100.0, "slow_count" to count))
            if (!fast) {
                lm.close()
                // The last slow answer: the downloaded model goes and is not downloaded again; the tables stay.
                if (count >= MAX_SLOW) files.pack?.let { MirzaPacks.modelFailed(it.modelRef, "slow") }
                return
            }
        }
        prefs.edit().putInt("tries", 0).apply()
        synchronized(lock) {
            // Switched off during the gate (or loaded again): this model is not used, and nothing is set.
            if (generation != gen) {
                lm.close()
                android.util.Log.i(TAG, "switched off while loading: not used")
                return
            }
            words = Words { context, prefix -> lm.predict(context, prefix) }
            state = State.Ready(gen)
        }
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
