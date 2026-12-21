package app.getmirza.keyboard.full

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import app.getmirza.keyboard.BuildConfig
import app.getmirza.qalam.DirectBoot
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * Persian next words and completions from Mirza's small language model, shipped in every build (MIRZA_FORK.md);
 * since 21 Dec 2026 also English ones, from a second model of its own pack ([MirzaLmLanguage], [Model], [english]).
 * After a word and space, and while a word is typed, the strip shows the tables' words at once
 * ([MirzaNextWords], the person's own next words); the model's words for the same text come from [worker] a few
 * milliseconds later and take the first places. The model only adds words to the strip: what space writes is the
 * engine's choice as before, and nothing is learned from the model's words. It reads the words before the cursor on
 * the phone and sends nothing anywhere.
 *
 * The model (assets [MODEL], [PIECES], in git and checked by the build) is loaded on [worker] when the keyboard
 * starts. A phone without the engine (32-bit: the build leaves it out), or one that fails the speed gate
 * ([MAX_P95_MS]), keeps the tables alone.
 */
object MirzaNextWordLm {
    /** Names of the model's files: in every build's assets (owner, 1 Dec 2026), or in a newer pack (MirzaPackKind.LANGUAGE_MODEL*). */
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
    private const val NO_ENGINE_EVENT = "full_lm_no_engine"
    private const val SPEED_EVENT = "full_lm_speed"

    /** The model's real answers on this phone that are timed once per start and reported as one [SPEED_EVENT]. */
    const val SPEED_RUNS = 100

    fun interface Words {
        /** The model's words after [context] that start with the letters [prefix], best first. Runs on [worker]. */
        fun words(context: List<String>, prefix: String): List<String>

        /** [Engine.score]: log-probabilities of [words] as the next word after [context]; null: none (past [deadline]). Runs on [worker]. */
        fun score(context: List<String>, words: List<String>, deadline: Long): DoubleArray? = null

        /** [Engine.search]: the model's words after [context] starting with [prefix], with their log-probabilities. Runs on [worker]. */
        fun completions(context: List<String>, prefix: String): List<Pair<String, Double>> = emptyList()

        /** The person typed or picked [word] after [context] (the personal layer learns it). Runs on [worker]. */
        fun wrote(context: List<String>, word: String) {}
    }

    /** What the loader runs: the speed gate's runs and the word search. [MirzaLmPredictor] is the model; tests put a fake. */
    interface Engine : AutoCloseable {
        /** The run times (nanoseconds) of the speed gate, after a warm-up: single model runs (it turns the model on or off). */
        fun benchmark(): LongArray
        fun predict(context: List<String>, prefix: String): List<String>

        /** Log-probabilities of [words] as the next whole word after [context] (NaN: not scored); null: past [deadline] (nanoTime). */
        fun score(context: List<String>, words: List<String>, deadline: Long): DoubleArray? = null

        /** The search's words after [context] starting with [prefix], with their whole-word log-probabilities, best first. */
        fun search(context: List<String>, prefix: String): List<Pair<String, Double>> = emptyList()
    }

    /**
     * Opens the engine from the model (a memory-mapped file or asset, so its 13 MB are not copied onto the heap) and
     * its pieces; tests put a fake here (no engine, no model file needed).
     */
    @Volatile var engine: (ByteBuffer, MirzaLmPieces) -> Engine = { model, pieces ->
        val env = OrtEnvironment.getEnvironment()
        env.setTelemetry(false)                                            // nothing leaves the phone
        val options = OrtSession.SessionOptions().apply { setIntraOpNumThreads(1); setInterOpNumThreads(1) }
        MirzaLmPredictor(pieces, env, env.createSession(model, options))
    }

    /**
     * The engine's native library is on this phone. The build leaves it out for 32-bit phones; there no model file is
     * read at all. Tests put their own here.
     */
    @Volatile var hasEngine: (Context) -> Boolean = { app ->
        File(app.applicationInfo.nativeLibraryDir ?: "", "libonnxruntime.so").isFile
    }

    /** The loaded Persian model; null: not loaded (yet), or off ([Model.words]). Tests put their own here. */
    var words: Words?
        get() = persian.words
        set(value) { persian.words = value }

    /**
     * The personal layer ([MirzaPersonalLm], card 133dcxZR): mixed into every answer of the model (the strip, the swipe's
     * ranking, the touch areas), on with the model, kept in this app's own files only. Taught only by the strip's
     * questions, which are asked only where the model may read the text. Tests put their own here.
     */
    @Volatile var personal: MirzaPersonalLm? = null

    /** The last strip answer's words that the personal layer brought in (not in the model's own first three). On [worker]. */
    @Volatile var personalWords: Set<String> = emptySet()
    private const val PERSONAL_FILE = "mirza_personal_lm.txt"
    /** The layer the write records below are for (another one, as tests put: never written yet). On [worker] only. */
    private var personalFor: MirzaPersonalLm? = null
    /** The layer's [MirzaPersonalLm.version] last written, its words then and the time (on [worker] only). */
    private var personalSaved = -1L
    private var personalSavedWords = 0
    private var personalSavedAt = 0L
    /** The store on the phone could not be read in this process: it is kept as it is, never written over (re-review F1). */
    private var personalBlocked = false
    private var personalReadFailures = 0

    /** The store is written at a close after this many new words, or after [SAVE_GAP_MS] since the last write (re-review F3). */
    const val SAVE_WORDS = 100
    const val SAVE_GAP_MS = 5 * 60_000L

    /** Reads the store, line by line; null: not this format. Tests put their own here. */
    @Volatile internal var readPersonal: (File) -> MirzaPersonalLm? = { f -> f.bufferedReader(Charsets.UTF_8).use { MirzaPersonalLm.read(it) } }

    /** The clock of the writes (ms); tests put their own here. */
    @Volatile internal var clock: () -> Long = { android.os.SystemClock.elapsedRealtime() }

    /** Kept out of backups (review of 38796346): the person's writing stays on this phone. */
    fun personalFile(app: Context) = File(app.applicationContext.noBackupFilesDir, PERSONAL_FILE)
    private fun personalTmp(app: Context) = File(personalFile(app).path + ".tmp")
    /** The branch's version 1 store (filesDir, backed up; never released): deleted, not read. */
    private fun oldPersonalFile(app: Context) = File(app.applicationContext.filesDir, PERSONAL_FILE)

    private fun personalBad(app: Context) = File(personalFile(app).path + ".bad")

    /** The read of the store threw in this process (out of memory, a read error): read again at a later close. */
    private var personalRetry = false

    /**
     * Reads the store: the layer, or null when there is no store. A store with an unknown first line is put aside as
     * «.bad» (once: it replaces an older one) and a new layer starts. A read that throws keeps the store as it is: it
     * is not written over, and is read again at a later close ([savePersonal]).
     */
    private fun readStore(dir: Context): MirzaPersonalLm? {
        val file = personalFile(dir)
        if (!file.isFile) return null
        val read = try {
            readPersonal(file)
        } catch (t: Throwable) {
            personalBlocked = true
            personalRetry = true
            android.util.Log.w(TAG, "personal layer: the store could not be read (${++personalReadFailures} in this process, ${t.javaClass.simpleName}); kept, read again later")
            return null
        }
        personalRetry = false
        if (read == null) {
            personalBad(dir).delete()
            val aside = file.renameTo(personalBad(dir))
            android.util.Log.w(TAG, "personal layer: unknown store format, ${if (aside) "put aside as .bad" else "could not be put aside"}; a new one starts")
            personalBlocked = !aside
            return null
        }
        personalBlocked = false
        if (read.skipped > 0) android.util.Log.w(TAG, "personal layer: ${read.skipped} damaged lines skipped")
        return read
    }

    /** The write records for [layer], as read from the store ([read]) or new. */
    private fun adopt(layer: MirzaPersonalLm, read: Boolean) {
        personalSaved = if (read) layer.version else -1L
        personalSavedWords = layer.words
        personalSavedAt = clock()
        personalFor = layer
        personal = layer
    }

    /**
     * Reads the layer from the phone ([readStore]; missing or put aside: a new one; damaged lines are skipped). Load,
     * save and clear all run on [worker], one after another, so any order of them is safe.
     */
    internal fun loadPersonal(app: Context) {
        val dir = app.applicationContext
        worker.execute {
            if (personal != null) return@execute
            forget(oldPersonalFile(dir))
            personalBlocked = false
            personalRetry = false
            val read = readStore(dir)
            adopt(read ?: MirzaPersonalLm(), read != null)
        }
    }

    /**
     * Keeps the layer on the phone, on [worker] (the keyboard closed): pruned to its cap first; written when it learned
     * something, after [SAVE_WORDS] new words or [SAVE_GAP_MS] since the last write. Written as it goes to a file beside
     * it, synced, then renamed over it. A store whose read threw is read again here; once read it is the layer (what
     * was learned meanwhile in this process is dropped), and until then it is not written over.
     */
    fun savePersonal(app: Context) {
        val dir = app.applicationContext
        worker.execute {
            var p = personal ?: return@execute
            p.prune()
            if (p !== personalFor) {
                personalFor = p
                personalBlocked = false
                personalRetry = false
                personalSaved = -1L
                personalSavedWords = 0
                personalSavedAt = clock()
            }
            if (personalBlocked && personalRetry) {
                val read = readStore(dir)
                if (personalBlocked) return@execute
                if (read != null) { adopt(read, true); p = read }
            }
            if (personalBlocked || p.words == 0 || p.version == personalSaved) return@execute
            if (p.words - personalSavedWords < SAVE_WORDS && clock() - personalSavedAt < SAVE_GAP_MS) return@execute
            val tmp = personalTmp(dir)
            runCatching {
                tmp.parentFile?.mkdirs()
                java.io.FileOutputStream(tmp).use { out ->
                    val w = out.bufferedWriter(Charsets.UTF_8)
                    p.write(w)
                    w.flush()
                    out.fd.sync()
                }
                if (!tmp.renameTo(personalFile(dir))) { tmp.delete(); return@runCatching }
                personalSaved = p.version
                personalSavedWords = p.words
                personalSavedAt = clock()
            }.onFailure {
                tmp.delete()
                android.util.Log.w(TAG, "personal layer not saved: ${it.javaClass.simpleName}")
            }
        }
    }

    /** Deletes [file]; one that cannot be deleted is written over with an empty store (nothing learned is left in it). */
    private fun forget(file: File) {
        if (!file.exists() || file.delete()) return
        android.util.Log.w(TAG, "personal layer: ${file.name} could not be deleted; written over with an empty store")
        runCatching { file.bufferedWriter(Charsets.UTF_8).use { MirzaPersonalLm().write(it) } }
            .onFailure { android.util.Log.w(TAG, "personal layer: ${file.name} could not be written over: ${it.javaClass.simpleName}") }
    }

    private fun forgetFiles(dir: Context) {
        forget(personalFile(dir))
        forget(personalTmp(dir))
        forget(oldPersonalFile(dir))
    }

    /**
     * «پاک کردن یادگیری»: the files go at once, on the calling thread, before «پاک شد» shows; the layer in memory is
     * cleared on [worker], after whatever waits there (and its files once more, in case a save that waited wrote one).
     */
    fun clearPersonal(app: Context) {
        val dir = app.applicationContext
        forgetFiles(dir)
        worker.execute {
            personal?.clear()
            personalWords = emptySet()
            personalBlocked = false
            personalRetry = false
            personalSaved = personal?.version ?: -1L
            personalSavedWords = 0
            personalSavedAt = clock()
            forgetFiles(dir)
        }
    }

    /** Set by the app ([MirzaFullKeyboardApp]): the keyboard's tests run under another app and keep the tables alone. */
    @Volatile var allowed = false

    /** The one thread that reads the words before the cursor and runs the model: a key press never waits for it. */
    @Volatile var worker: Executor = Executor { defaultWorker.execute(it) }
    private val defaultWorker by lazy { Executors.newSingleThreadExecutor { r -> Thread(r, "mirza-nextword-lm").apply { isDaemon = true } } }

    /** The speed gate's measure (nanoseconds per run, after a warm-up); tests put their own here. */
    @Volatile var gate: (Engine) -> Speed = { lm -> lm.benchmark(); speed(lm.benchmark()) }

    /** The gate's decision: the model stays on when the slowest 5% of single runs take at most [MAX_P95_MS]. */
    fun on(speed: Speed) = speed.p95Ms <= MAX_P95_MS

    /**
     * Telemetry only (owner, 10 Dec 2026): the keyboard's whole answer timed at the gate ([replay]), sent beside the
     * real answers' times in [SPEED_EVENT]. It does not turn the model on or off. Tests put their own here.
     */
    @Volatile var lookups: (Engine) -> Speed = { lm -> speed(replay(lm)) }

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

    /**
     * One language's model in this process: its loader's state and its words. The Persian one ([persian]) is what the
     * object's own [words], [state], [ready], [start] and [load] speak of, as before there was a second language; the
     * English one ([english], owner 21 Dec 2026) is loaded when the English keys first come up, from its own pack, and
     * runs without the personal layer. Both run on the one [worker].
     */
    class Model internal constructor(val language: MirzaLmLanguage) {
        private val lock = Any()
        /** Counts the loads and the switch-offs; a load or an answer of an older generation is dropped. Guarded by [lock]. */
        private var generation = 0
        @Volatile var state: State = State.Off
            private set

        /** The loaded model; null: not loaded (yet), or off. Tests put their own here. */
        @Volatile var words: Words? = null
        private var started = false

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

        /** A model pack came into use in this process ([MirzaPacks.activateFirstModel]): it is loaded now. */
        fun reload(context: Context) {
            if (!allowed) return
            started = true
            val app = context.applicationContext
            worker.execute { runCatching { load(app) }.onFailure { android.util.Log.w(TAG, "not loaded, the tables stay: ${it.javaClass.simpleName}: ${it.message}") } }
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
            val prefs = app.getSharedPreferences(language.prefs, Context.MODE_PRIVATE)
            if (!hasEngine(app)) {
                android.util.Log.i(TAG, "no engine on this phone: the tables stay")
                reportOnce(prefs, NO_ENGINE_EVENT, "install", mapOf("abi" to abi()))
                return
            }
            // The pack in use (its refs only), else this build's copy. The counters are checked before any file is read.
            val refs = MirzaPacks.modelInUse(language)
            // No pack yet and no built-in copy (the release, owner 15 Dec 2026): the tables until the pack comes. Not a try.
            if (refs == null && !(language == MirzaLmLanguage.PERSIAN && hasAsset(app))) {
                android.util.Log.i(TAG, "no model yet: the tables stay until the pack is downloaded")
                return
            }
            val key = refs?.let { "pack:${it.modelRef}" } ?: assetKey(app)
            val slow = if (prefs.getString("slow_key", null) == key) prefs.getInt("slow", 0) else 0
            if (slow >= MAX_SLOW) {
                android.util.Log.i(TAG, "off for this file: too slow $slow times (last p95 ${prefs.getFloat("p95_ms", 0f)} ms)")
                return
            }
            val tries = if (prefs.getString("tried", null) == key) prefs.getInt("tries", 0) else 0
            if (tries >= MAX_TRIES) {
                android.util.Log.w(TAG, "off for this file: $tries starts ended without an answer")
                reportOnce(prefs, EXHAUSTED_EVENT, key, mapOf("kind" to language.model.id, "tries" to tries))
                refs?.let { MirzaPacks.modelFailed(it.modelRef, "unanswered", language) }
                return
            }
            val pack = if (refs != null) MirzaPacks.modelFiles(refs, language) ?: return else null
            prefs.edit().putString("tried", key).putInt("tries", tries + 1).commit()
            val lm = try {
                // The model's buffer and the pieces' text are this call's only: nothing keeps them once the session is made.
                openEngine(app, pack, key, language) ?: return
            } catch (t: Throwable) {
                // The start ended with an answer (an error), not a dead process: it is not an unanswered start.
                prefs.edit().putInt("tries", 0).commit()
                // Out of memory is the phone's, not the file's: the pack is dropped, and may be downloaded again.
                pack?.let { MirzaPacks.modelFailed(it.modelRef, if (t is OutOfMemoryError) "memory" else "unreadable", language) }
                throw t
            }
            // The pack's files read and the engine made a session: the start counts as good (the way back is confirmed later).
            pack?.let { MirzaPacks.modelLoaded(it.modelRef, it.piecesRef, language) }
            val measured = prefs.getString("measured", null) == key && prefs.getBoolean("fast", false)
            if (!measured) {
                // Measured once the keyboard has settled, after a warm-up: a busy start is not the phone's speed.
                Thread.sleep(gateDelayMs)
                val speed = gate(lm)
                val fast = on(speed)
                val count = if (fast) 0 else slow + 1
                prefs.edit().putString("measured", key).putBoolean("fast", fast).putFloat("p95_ms", speed.p95Ms.toFloat())
                    .putFloat("mean_ms", speed.meanMs.toFloat()).putString("slow_key", key).putInt("slow", count).putInt("tries", 0).apply()
                android.util.Log.i(TAG, "speed gate (${if (fast) "on" else "slow $count of $MAX_SLOW"}, limit p95 $MAX_P95_MS ms): $speed")
                report(GATE_EVENT to mapOf("kind" to language.model.id, "result" to if (fast) "on" else "slow",
                    "p50_ms" to round2(speed.p50Ms), "p95_ms" to round2(speed.p95Ms), "max_ms" to round2(speed.maxMs),
                    "slow_count" to count, "abi" to abi()))
                if (fast) runCatching { if (language == MirzaLmLanguage.PERSIAN) lookups(lm) else speed(replay(lm, language = language)) }.getOrNull()?.let { l ->
                    prefs.edit().putFloat("lookup_p50_ms", l.p50Ms.toFloat()).putFloat("lookup_p95_ms", l.p95Ms.toFloat()).putFloat("lookup_max_ms", l.maxMs.toFloat()).apply()
                    android.util.Log.i(TAG, "whole answers at the gate (telemetry only): $l")
                }
                if (!fast) {
                    lm.close()
                    // The last slow answer: the downloaded model goes and is not downloaded again; the tables stay.
                    if (count >= MAX_SLOW) pack?.let { MirzaPacks.modelFailed(it.modelRef, "slow", language) }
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
                val lookup = if (prefs.contains("lookup_p95_ms")) mapOf("gate_lookup_p50_ms" to round2(prefs.getFloat("lookup_p50_ms", 0f).toDouble()),
                    "gate_lookup_p95_ms" to round2(prefs.getFloat("lookup_p95_ms", 0f).toDouble()), "gate_lookup_max_ms" to round2(prefs.getFloat("lookup_max_ms", 0f).toDouble())) else emptyMap()
                // The personal layer is the Persian model's: the English one answers alone (its report names its kind).
                if (language == MirzaLmLanguage.PERSIAN) loadPersonal(app)
                words = if (language == MirzaLmLanguage.PERSIAN) wrap(lm, lookup) else wrap(lm, lookup + ("kind" to language.model.id), layer = false)
                state = State.Ready(gen)
            }
            android.util.Log.i(TAG, "ready")
        }
    }

    val persian = Model(MirzaLmLanguage.PERSIAN)
    val english = Model(MirzaLmLanguage.ENGLISH)

    /** The model of [language] in this process. */
    fun of(language: MirzaLmLanguage): Model = if (language == MirzaLmLanguage.ENGLISH) english else persian

    val state: State get() = persian.state

    /** The loaded Persian model and the generation it belongs to; null: nothing to ask. */
    fun ready(): Pair<Int, Words>? = persian.ready()

    /** [Model.isCurrent] of the Persian model. */
    fun isCurrent(gen: Int): Boolean = persian.isCurrent(gen)

    /** [Model.unload] of the Persian model. */
    fun unload() = persian.unload()

    /** [Model.start] of the Persian model: with the keyboard service. */
    fun start(context: Context) = persian.start(context)

    /** [Model.reload] of the Persian model. */
    fun reload(context: Context) = persian.reload(context)

    internal fun load(app: Context) = persian.load(app)

    /** The files the model runs from, and the key its speed gate is kept under: a pack's file, else the build's assets. */
    private class Files(val key: String, val pack: MirzaPacks.ModelFiles?, val model: ByteBuffer, val pieces: String)

    /** The key the counters are kept under for this build's copy in its assets (every build ships one). */
    private fun assetKey(app: Context) = "asset:${BuildConfig.VERSION_CODE}:${app.packageManager.getPackageInfo(app.packageName, 0).lastUpdateTime}"

    private fun hasAsset(app: Context) = runCatching { app.assets.list("")?.contains(MODEL) == true }.getOrDefault(false)

    private fun assetFiles(app: Context, key: String): Files? {
        val model = runCatching { mapAsset(app) }.getOrNull() ?: return null
        val pieces = runCatching { app.assets.open(PIECES).bufferedReader().use { it.readText() } }.getOrNull() ?: return null
        return Files(key, null, model, pieces)
    }

    /**
     * The model asset memory-mapped from the APK (stored uncompressed: build.gradle `noCompress`). Where the asset has
     * no file descriptor (a compressed copy, the desktop test runner) it is read once into native memory, off the heap.
     */
    private fun mapAsset(app: Context): ByteBuffer = runCatching {
        app.assets.openFd(MODEL).use { fd ->
            FileInputStream(fd.fileDescriptor).use { it.channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.length) }
        }
    }.getOrElse { app.assets.open(MODEL).use { readDirect(it) } }

    /** [input] read into one direct (native) buffer, in chunks: no heap array of the whole file. */
    internal fun readDirect(input: java.io.InputStream): ByteBuffer {
        var buffer = ByteBuffer.allocateDirect(maxOf(input.available(), 1 shl 20))
        val chunk = ByteArray(64 shl 10)
        while (true) {
            val n = input.read(chunk)
            if (n < 0) break
            if (buffer.remaining() < n) {
                buffer.flip()
                buffer = ByteBuffer.allocateDirect(maxOf(buffer.capacity() * 2, buffer.limit() + n)).put(buffer)
            }
            buffer.put(chunk, 0, n)
        }
        buffer.flip()
        return buffer
    }

    /** Reports [event] once on this install for [key] (not at every start that finds the same state). */
    private fun reportOnce(prefs: android.content.SharedPreferences, event: String, key: String, props: Map<String, Any?>) {
        if (prefs.getString("reported_$event", null) == key) return
        prefs.edit().putString("reported_$event", key).apply()
        report(event to props)
    }

    private fun openEngine(app: Context, pack: MirzaPacks.ModelFiles?, key: String, language: MirzaLmLanguage): Engine? {
        val files = (if (pack != null) Files(key, pack, pack.model, pack.pieces) else assetFiles(app, key)) ?: return null
        return engine(files.model, MirzaLmPieces.parse(files.pieces, language.wordMarks))
    }

    private fun abi() = android.os.Build.SUPPORTED_ABIS.firstOrNull().orEmpty()
    private fun round2(ms: Double) = Math.round(ms * 100) / 100.0

    /**
     * The model's words (with the [personal] layer mixed in), with the first [SPEED_RUNS] answers of this start timed and reported once as [SPEED_EVENT]
     * (numbers and the phone's ABI only): the real per-key time on users' phones, which the release gate on the
     * emulator cannot measure (keyboard/SPEED.md). Runs on [worker] only, so the counter needs no lock.
     */
    internal fun wrap(lm: Engine, lookup: Map<String, Any?> = emptyMap(), layer: Boolean = true): Words {
        val times = LongArray(SPEED_RUNS)
        var n = 0
        // Without the layer (the English model): the model's own answers.
        fun mine() = if (layer) personal else null
        return object : Words {
            override fun words(context: List<String>, prefix: String): List<String> {
                val t0 = System.nanoTime()
                val p = mine()
                val out = if (p == null) lm.predict(context, prefix) else mixed(lm, p, context, prefix)
                if (n < SPEED_RUNS) {
                    times[n++] = System.nanoTime() - t0
                    if (n == SPEED_RUNS) {
                        val s = speed(times)
                        report(SPEED_EVENT to mapOf("runs" to SPEED_RUNS, "p50_ms" to round2(s.p50Ms), "p95_ms" to round2(s.p95Ms),
                            "max_ms" to round2(s.maxMs), "abi" to abi()) + lookup)
                    }
                }
                return out
            }

            override fun score(context: List<String>, words: List<String>, deadline: Long): DoubleArray? {
                val s = lm.score(context, words, deadline)
                // Past the deadline the model's answer goes as it is: the layer adds nothing late.
                if (s == null || System.nanoTime() >= deadline) return s
                return mine()?.mixScores(context, words, s) ?: s
            }

            override fun wrote(context: List<String>, word: String) { mine()?.wrote(context, word) }

            override fun completions(context: List<String>, prefix: String): List<Pair<String, Double>> {
                val s = lm.search(context, prefix)
                return mine()?.mix(context, prefix, s) ?: s
            }
        }
    }

    /**
     * The strip's words with the personal layer: the model's words ranked with the person's (P = a·U + (1−a)·M); the
     * answers are kept for the EM step when the word is written ([MirzaPersonalLm.seen]).
     */
    private fun mixed(lm: Engine, p: MirzaPersonalLm, context: List<String>, prefix: String): List<String> {
        val model = lm.search(context, prefix)
        if (model.isEmpty()) return lm.predict(context, prefix).also { personalWords = emptySet() }
        p.seen(context, model)
        val out = p.mix(context, prefix, model).take(3).map { it.first }
        val own = model.take(3).mapTo(HashSet()) { it.first }
        personalWords = out.filterTo(HashSet()) { it !in own }
        return out
    }

    /**
     * The whole-answer measure's text: everyday Persian written for the gate (no person's text), typed letter by letter. Long
     * enough for [SPEED_RUNS] questions, so the words before grow from none to as many as the keyboard reads.
     */
    internal const val GATE_TEXT = "سلام وقت بخیر امروز صبح با دوستم به کتابخانه رفتیم و چند کتاب خوب پیدا کردیم " +
        "فردا اگر وقت داشتی با هم برویم بیرون و یک چای بخوریم ممنون که همیشه به من کمک می‌کنی " +
        "راستی شماره تلفن جدید خودت را هم برایم بفرست تا بعدا با هم صحبت کنیم"

    /**
     * The whole-answer measure ([lookups], telemetry only; keyboard/SPEED.md): [GATE_TEXT] typed letter by letter,
     * and after each letter and each space the question the keyboard asks there ([Engine.predict] with the words
     * before the cursor and the letters typed, read as the service reads them: [context], [prefix]). This is the
     * call that [SPEED_EVENT] times on real typing. Returns the first [runs] times (ns). Another [language]: its own text.
     */
    fun replay(lm: Engine, runs: Int = SPEED_RUNS, language: MirzaLmLanguage = MirzaLmLanguage.PERSIAN): LongArray {
        val times = LongArray(runs)
        var n = 0
        val text = StringBuilder()
        while (n < runs) {
            for (word in language.gateText.split(' ')) {
                for (k in 0..word.length) {
                    if (k > 0) text.append(word[k - 1])
                    val typed = word.substring(0, k)
                    val asked = LOOK_BEHIND + typed.length
                    val before = text.substring(maxOf(0, text.length - asked))
                    val context = language.context(before, typed, cut = before.length >= asked) ?: continue
                    val letters = language.prefix(typed) ?: continue
                    val t0 = System.nanoTime()
                    lm.predict(context, letters)
                    times[n++] = System.nanoTime() - t0
                    if (n == runs) return times
                }
                text.append(' ')
            }
        }
        return times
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
    // Each language's own ([MirzaLmLanguage]); these are the Persian ones, as before there was a second language.

    /** [text] with the letter forms the model was trained on (Persian yeh and kaf, no vowel marks). */
    fun clean(text: CharSequence): String = MirzaLmLanguage.PERSIAN.clean(text)

    /** The letters typed of a word, as the model takes them (no half-space); null: not a Persian word, the model is not asked. */
    fun prefix(typed: CharSequence): String? = MirzaLmLanguage.PERSIAN.prefix(typed)

    /** [MirzaLmLanguage.written] in Persian. */
    fun written(before: CharSequence, typed: CharSequence, cut: Boolean): List<String>? = MirzaLmLanguage.PERSIAN.written(before, typed, cut)

    /** [MirzaLmLanguage.context] in Persian. */
    fun context(before: CharSequence, typed: CharSequence, cut: Boolean): List<String>? = MirzaLmLanguage.PERSIAN.context(before, typed, cut)

    /** The tables' completions of the word being typed that the model ranks, at most this many (MirzaCompletion, owner 3 Dec 2026). */
    const val COMPLETIONS = 6

    /**
     * The words the model ranks for the strip: its own [own] words, then the tables' completions of [typed] in [list]
     * (at most [COMPLETIONS]; not the typed word, not the word space writes at [highlighted], only words that start
     * with the letters typed). After a finished word ([typed] empty): the model's own words only. English: a word the
     * tables write with other capitals than the model's own is the same word.
     */
    fun toRank(list: List<CharSequence>, highlighted: Int, typed: CharSequence, own: List<String>, language: MirzaLmLanguage = MirzaLmLanguage.PERSIAN): List<String> {
        val letters = language.prefix(typed)
        if (typed.isEmpty() || letters == null) return own
        val caseless = language == MirzaLmLanguage.ENGLISH
        val tables = list.asSequence().withIndex()
            .filter { (i, w) -> i != highlighted && w.toString() != typed.toString() && language.prefix(w)?.let { it.length > letters.length && it.startsWith(letters) } == true }
            .map { it.value.toString() }.filter { w -> own.none { it.equals(w, ignoreCase = caseless) } }.distinct().take(COMPLETIONS).toList()
        return own + tables
    }

    /**
     * [words] best first by the model's [scores] (log-probabilities; NaN: not scored, after the scored ones; ties keep
     * their order). Without scores (no answer in time) the model's own first [own] words only, as before the ranking.
     */
    fun ranked(words: List<String>, scores: DoubleArray?, own: Int = words.size): List<String> {
        if (scores == null || scores.size != words.size) return words.take(own)
        return words.indices.sortedByDescending { i -> scores[i].takeIf { !it.isNaN() } ?: Double.NEGATIVE_INFINITY }.map { words[it] }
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
