package app.getmirza.qalam

import android.content.Context
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/** Turns 16 kHz speech into a voice print (any length; the gate normalises it). Empty: the piece was too short for the model. */
fun interface VoiceEmbedder {
    fun embed(samples: FloatArray): FloatArray
}

/** Asked by an offline session when a phrase closes: true means the phrase is clearly not the phone owner's, and its text is dropped. */
fun interface VoiceGate {
    fun isSomeoneElse(phrase: ShortArray): Boolean
}

/** A gate that fails says "keep": a missed word of the owner is worse than a TV word written (owner, 4 Dec). */
internal fun VoiceGate?.drops(phrase: ShortArray?): Boolean =
    this != null && phrase != null && runCatching { isSomeoneElse(phrase) }.getOrDefault(false)

/**
 * «صدای من» (owner, 4–5 Dec): offline dictation writes only the phone owner's voice, not a TV or another person. The
 * keyboard learns the owner's voice once ([enroll]); after that each closed phrase is compared with it ([score]) and
 * dropped only when it is clearly someone else's. The measure and the numbers are from our run on 11 Persian speakers
 * (scratch/spkver, 4 Dec; 3 s pieces against a 12 s enrollment). Pure, so it is tested on the JVM.
 */
object OwnVoice {
    /**
     * A phrase is dropped only when its best 3 s piece is less like the owner than this (cosine). Soft on purpose: the
     * point where both mistakes are equal is 0.437, but there 1 of 7 owner phrases over a TV would be lost, and a
     * missed word of the owner is worse than a TV word written (owner, 4 Dec). At 0.30 none of the owner's 264 pieces
     * was dropped (the lowest scored 0.38) and 88 % of other voices were; over a TV 5 dB quieter 6 % of the owner's
     * pieces fall under it, which taking the best piece of a phrase makes rarer still.
     */
    const val DROP_BELOW = 0.30f

    private const val RATE = MicRecorder.SAMPLE_RATE

    /** The piece the model was measured on. */
    const val WINDOW = 3 * RATE

    /** A shorter phrase is kept unscored: the model is not sure enough on so little speech. */
    const val MIN_PHRASE = RATE * 3 / 2

    /** Speech needed to learn a voice: four pieces, 12 s, as in the run. */
    const val ENROLL_SAMPLES = 4 * WINDOW

    /**
     * The most pieces of one phrase the model is asked about (review, 5 Dec): a minute of a TV was 39 calls in a row
     * on the session's worker, and the live text stood still meanwhile. The price: in a phrase longer than 13.5 s the
     * pieces no longer overlap, so a few seconds of the owner between two of them can go unheard.
     */
    private const val MAX_WINDOWS = 8

    /**
     * Each of the four enrollment pieces must be at least this like their mean, else the recording is refused (review,
     * 5 Dec: with a TV on, or a second person, the print is not the owner's and the owner's own phrases would vanish).
     * From the same 11 speakers, 48 enrollments each way: clean ones never went under 0.66; with one piece from another
     * person 98 % are refused here, with a TV as loud as the speaker 46 %, with a TV 5 dB quieter 4 %.
     */
    const val ENROLL_AGREE = 0.6f

    /**
     * How like the enrolled voice [phrase] is, -1..1: the best of its 3 s pieces (half a piece apart, at most
     * [MAX_WINDOWS] spread evenly from the phrase's start to its end), so a phrase with the owner's voice in any part
     * of it scores as the owner's. It stops at the first piece that is enough to keep the phrase. Null: too short, or
     * the model gave nothing.
     */
    fun score(embedder: VoiceEmbedder, enrolled: FloatArray, phrase: ShortArray): Float? {
        if (phrase.size < MIN_PHRASE) return null
        val room = phrase.size - WINDOW
        val count = if (room <= 0) 1 else minOf(MAX_WINDOWS, (room + WINDOW / 2 - 1) / (WINDOW / 2) + 1)
        val starts = List(count) { if (count == 1) 0 else (it.toLong() * room / (count - 1)).toInt() }
        var best: Float? = null
        for (start in starts) {
            val print = unit(embedder.embed(floats(phrase, start, minOf(start + WINDOW, phrase.size)))) ?: continue
            if (print.size != enrolled.size) return null
            var like = 0f
            for (i in print.indices) like += print[i] * enrolled[i]
            if (best == null || like > best) best = like
            if (like >= DROP_BELOW) break
        }
        return best
    }

    /**
     * The owner's voice print from [speech] (at least [ENROLL_SAMPLES] of it): the mean of four 3 s pieces. Null: not
     * enough speech, or the pieces are not clearly one voice ([ENROLL_AGREE]).
     */
    fun enroll(embedder: VoiceEmbedder, speech: ShortArray): FloatArray? {
        if (speech.size < ENROLL_SAMPLES) return null
        val prints = (0 until ENROLL_SAMPLES step WINDOW).map { unit(embedder.embed(floats(speech, it, it + WINDOW))) ?: return null }
        val mean = unit(FloatArray(prints[0].size) { i -> prints.sumOf { it[i].toDouble() }.toFloat() }) ?: return null
        return mean.takeIf { prints.all { print -> print.indices.sumOf { (print[it] * mean[it]).toDouble() } >= ENROLL_AGREE } }
    }

    /** How an enrollment ended; each has its own words for the user. */
    enum class Enrolled { OK, NOT_ONE_VOICE, MODEL_FAILED, NOT_SAVED }

    /** [enroll], then [save]. A model that is missing or fails is told apart from a recording that is not good enough. */
    fun enrollAndSave(embedder: VoiceEmbedder?, speech: ShortArray, save: (FloatArray) -> Unit): Enrolled {
        val print = try {
            enroll(embedder ?: return Enrolled.MODEL_FAILED, speech) ?: return Enrolled.NOT_ONE_VOICE
        } catch (e: Throwable) {
            return Enrolled.MODEL_FAILED
        }
        return if (runCatching { save(print) }.isSuccess) Enrolled.OK else Enrolled.NOT_SAVED
    }

    /**
     * The gate of a dictation, or null (nothing is gated) without an enrollment or without the model. [onScore] hears
     * every answer (the score, the phrase's length in ms, dropped or not) for the log.
     */
    fun gate(enrolled: FloatArray?, embedder: VoiceEmbedder?, onScore: (Float?, Int, Boolean) -> Unit = { _, _, _ -> }): VoiceGate? {
        if (enrolled == null || embedder == null) return null
        return VoiceGate { phrase ->
            val score = score(embedder, enrolled, phrase)
            (score != null && score < DROP_BELOW).also { onScore(score, phrase.size * 1000 / RATE, it) }
        }
    }

    /** A waiting recording on disk: 16-bit little-endian samples. */
    fun pcmBytes(pcm: ShortArray): ByteArray =
        java.nio.ByteBuffer.allocate(pcm.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN).also { b -> pcm.forEach { b.putShort(it) } }.array()

    fun pcmOf(raw: ByteArray): ShortArray =
        java.nio.ByteBuffer.wrap(raw).order(java.nio.ByteOrder.LITTLE_ENDIAN).let { b -> ShortArray(raw.size / 2) { b.getShort() } }

    fun toBytes(print: FloatArray): ByteArray =
        ByteBuffer.allocate(print.size * 4).order(ByteOrder.LITTLE_ENDIAN).apply { asFloatBuffer().put(print) }.array()

    fun fromBytes(bytes: ByteArray): FloatArray? {
        if (bytes.isEmpty() || bytes.size % 4 != 0) return null
        return FloatArray(bytes.size / 4).also { ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(it) }
    }

    private fun floats(pcm: ShortArray, from: Int, to: Int) = FloatArray(to - from) { pcm[from + it] / 32768f }

    private fun unit(v: FloatArray): FloatArray? {
        val norm = sqrt(v.sumOf { it.toDouble() * it }).toFloat()
        return if (norm > 0f) FloatArray(v.size) { v[it] / norm } else null
    }
}

/**
 * The voice model's file and its loaded copy. Free of Android types, so it is tested on the JVM (review, 5 Dec).
 *
 * The model is native code's input inside the keyboard's process, so two things guard the keyboard:
 * - the file counts only after its size and pinned SHA-256 were checked once, after the download ([accept]);
 * - a mark is written before the engine loads the model and removed after the model's first answer. A mark still
 *   there at the next start means the process ended meanwhile. Android also ends a keyboard for its own reasons, so
 *   once is only noted; twice in a row, with no good load between, is taken for a crash inside the engine, and the
 *   model is dropped (the gate is off until it is downloaded again) instead of taking the keyboard down at every
 *   dictation.
 *
 * [onProblem] hears `own_voice_load_crashed` and `own_voice_load_failed`.
 */
class VoiceModel(
    private val dir: File,
    private val spec: ModelFile,
    private val onProblem: (String, Throwable?) -> Unit = { _, _ -> },
    private val load: (File) -> VoiceEmbedder,
) {
    val file: File get() = File(dir, spec.name)
    private val checked get() = File(dir, "checked")
    private val mark get() = File(dir, "loading")
    private val strike get() = File(dir, "strike")

    /** Known after the first [isReady] of the process; later calls read no file. */
    @Volatile private var ready: Boolean? = null
    private val startLock = Any()
    private var loaded: VoiceEmbedder? = null
    /** The model gave its first answer in this process: the mark is gone. */
    private var proven = false
    /** The model did not load: say so once and do not load it again for every phrase, until its file is new ([accept]). */
    private var broken = false

    /**
     * Whether the model can be used. The first call of the process looks at the files, and for a mark the last
     * process left; this process's own mark comes only after it, so a load in progress is never taken for a crash.
     */
    fun isReady(): Boolean = ready ?: synchronized(startLock) {
        ready ?: run {
            if (mark.exists()) {
                if (strike.exists()) {
                    onProblem("own_voice_load_crashed", null)
                    dir.deleteRecursively()
                } else {
                    strike.writeText("")
                    mark.delete()
                }
            }
            (checked.isFile && file.length() == spec.bytes).also { ready = it }
        }
    }

    /** After a download: checks the file's size and hash, once. True: it is ready. False: it was removed. */
    fun accept(): Boolean {
        release()
        val good = file.length() == spec.bytes && EnginePackFiles.sha256(file).equals(spec.sha256, ignoreCase = true)
        if (good) {
            // A new file starts with a clean record.
            mark.delete()
            strike.delete()
            checked.writeText(spec.sha256)
            ready = true
        } else {
            delete()
        }
        return good
    }

    /** Loads the model at the first call (on the caller's thread: a session's worker, or the enrollment's) and keeps it. */
    @Synchronized
    fun embed(samples: FloatArray): FloatArray {
        check(!broken) { "the voice model did not load" }
        if (proven) return loaded!!.embed(samples)
        try {
            mark.writeText("")
            val model = loaded ?: load(file).also { loaded = it }
            return model.embed(samples).also {
                proven = true
                strike.delete()
            }
        } catch (e: Throwable) {
            broken = true
            // Reflection wraps the real cause; the report should show it.
            val real = (e as? java.lang.reflect.InvocationTargetException)?.targetException ?: e
            onProblem("own_voice_load_failed", real)
            throw real
        } finally {
            // Reached only when the engine came back, with an answer or an error: not a crash.
            mark.delete()
        }
    }

    /**
     * Loads the model now, off the main thread, so the first phrase does not wait for it (owner, 14 Dec: fast model
     * loading). Guarded like [embed]: the mark covers the load, and a failed load is reported once.
     */
    @Synchronized
    fun warm() {
        if (broken || loaded != null) return
        try {
            mark.writeText("")
            loaded = load(file)
        } catch (e: Throwable) {
            broken = true
            val real = (e as? java.lang.reflect.InvocationTargetException)?.targetException ?: e
            onProblem("own_voice_load_failed", real)
        } finally {
            mark.delete()
        }
    }

    @Synchronized
    fun release() {
        runCatching { (loaded as? AutoCloseable)?.close() }
        loaded = null
        proven = false
        broken = false
    }

    fun delete() {
        release()
        dir.deleteRecursively()
        ready = false
    }
}

/**
 * The owner's voice print in its file. Read once and kept in memory, so opening a dictation reads no file (review,
 * 5 Dec); written whole or not at all (a temporary file, then a rename).
 */
class VoicePrint(private val file: File) {
    @Volatile private var known = false
    @Volatile private var print: FloatArray? = null

    fun get(): FloatArray? {
        if (!known) {
            print = runCatching { OwnVoice.fromBytes(file.readBytes()) }.getOrNull()
            known = true
        }
        return print
    }

    fun save(print: FloatArray) {
        val tmp = File(file.path + ".tmp")
        tmp.writeBytes(OwnVoice.toBytes(print))
        if (!tmp.renameTo(file)) {
            tmp.delete()
            throw IOException("the voice print was not saved")
        }
        this.print = print
        known = true
    }

    fun forget() {
        file.delete()
        print = null
        known = true
    }
}

/**
 * What «صدای من» keeps on the phone: the voice model (an optional download beside the speech models, run by the
 * engine pack) and the owner's voice print. Only the print is kept, in storage that is never backed up; no audio is
 * kept or sent anywhere (owner, 4 Dec).
 */
object OwnVoiceStore {
    private const val ID = "speaker-campplus-zh-en"

    /**
     * 3D-Speaker CAM++ (zh+en, "common advanced"), Apache-2.0, as published by sherpa-onnx; the best of the five we
     * measured on Persian. Our own copy first, then the publisher's (the same bytes, checked 5 Dec).
     */
    val MODEL = ModelFile(
        OfflineModel.MODEL_ONNX, 28_281_165L, "53cab20ba8f2eb2f6e2d89ecc18e88ef3222169b61b4419cbc13666744a4574b",
        listOf(
            "${EnginePack.BASE_URL}/models/$ID/${OfflineModel.MODEL_ONNX}",
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-recongition-models/3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx",
        ),
    )

    /** The engine pack is the smaller part of the download, when it is missing (a phone with only Rizeh has none). */
    private const val PACK_SHARE = 0.25f

    @Volatile private var theModel: VoiceModel? = null
    @Volatile private var thePrint: VoicePrint? = null

    /** In the app's own storage, where no other app can change it (review, 5 Dec). */
    private fun model(context: Context): VoiceModel = theModel ?: synchronized(this) {
        theModel ?: context.applicationContext.let { app ->
            VoiceModel(
                File(app.filesDir, "models/$ID"), MODEL,
                onProblem = { kind, error ->
                    AppLog.w("own-voice", kind, error)
                    // A crash has no error to report: an event, with nothing of the user's in it.
                    if (error == null) Monitoring.event(kind) else Report.problem(kind, error.message ?: error::class.java.simpleName, error)
                },
            ) { file -> SherpaSpeakerBridge(EnginePack.classLoader(app), file.absolutePath) }.also { theModel = it }
        }
    }

    // The print is only good with the model that made it, so the model is in its file's name.
    private fun print(context: Context): VoicePrint = thePrint ?: synchronized(this) {
        thePrint ?: VoicePrint(File(context.applicationContext.noBackupFilesDir, "own-voice-$ID.f32")).also { thePrint = it }
    }

    fun isModelReady(context: Context): Boolean = EnginePack.isInstalled(context) && model(context).isReady()

    /** Megabytes still to download (decimal MB, rounded), with the engine pack when it is missing. */
    fun downloadMb(context: Context): Int =
        (((if (model(context).isReady()) 0L else MODEL.bytes) + (if (EnginePack.isInstalled(context)) 0L else OfflineModels.PACK_BYTES) + 500_000) / 1_000_000).toInt()

    /** Blocking; run off the main thread. Downloads the engine pack when it is missing, then the model. [onProgress] gets 0..1, or -1. */
    fun download(context: Context, isCancelled: () -> Boolean = { false }, onProgress: (Float) -> Unit) {
        val packMissing = !EnginePack.isInstalled(context)
        OfflineSetup.ensurePack(context, isCancelled) { p -> onProgress(if (p < 0) -1f else p * PACK_SHARE) }
        val share = if (packMissing) PACK_SHARE else 0f
        val model = model(context)
        if (!model.isReady()) {
            model.file.parentFile?.mkdirs()
            OfflineModel.downloadVerified(MODEL.urls, model.file, MODEL.sha256, isCancelled = isCancelled) { p ->
                onProgress(if (p < 0) -1f else share + (1 - share) * p)
            }
            if (!model.accept()) throw ModelDownloadException(tr("فایل دانلودشده سالم نیست؛ دوباره امتحان کنید.", "The downloaded file is damaged; try again."))
        }
        onProgress(1f)
    }

    /** With all the offline files ([OfflineSetup.delete]). The voice print stays: it is the user's, with its own delete. */
    fun deleteModel(context: Context) = model(context).delete()

    /** The owner's voice print, or null. Before the first unlock its storage is closed: null, and nothing is remembered. */
    fun enrolled(context: Context): FloatArray? = if (DirectBoot.locked(context)) null else runCatching { print(context).get() }.getOrNull()

    fun isEnrolled(context: Context): Boolean = enrolled(context) != null

    fun save(context: Context, print: FloatArray) = print(context).save(print)

    fun forget(context: Context) = print(context).forget()

    // A recording made before the model was on the phone (owner, 15 Dec 2026: the download goes on in the
    // background and only the recording is asked for). It waits here, in storage never backed up, until the model is
    // downloaded; then the print is made from it and it is deleted ([finishPending]).
    private fun pendingFile(context: Context) = File(context.applicationContext.noBackupFilesDir, "own-voice-pending.pcm")

    fun hasPending(context: Context): Boolean = pendingFile(context).exists()

    fun savePending(context: Context, pcm: ShortArray) {
        val file = pendingFile(context)
        val tmp = File(file.path + ".tmp")
        tmp.writeBytes(OwnVoice.pcmBytes(pcm))
        if (!tmp.renameTo(file)) { tmp.delete(); throw IOException("the recording was not saved") }
    }

    fun dropPending(context: Context) { pendingFile(context).delete() }

    /**
     * Blocking; off the main thread. A waiting recording and the model on the phone: the print is made and the
     * recording deleted (kept only when the model failed, for the next download). Null when nothing was done.
     */
    @Synchronized
    fun finishPending(context: Context): OwnVoice.Enrolled? {
        if (!hasPending(context) || !isModelReady(context)) return null
        val raw = runCatching { pendingFile(context).readBytes() }.getOrNull() ?: return null.also { dropPending(context) }
        val pcm = OwnVoice.pcmOf(raw)
        val result = OwnVoice.enrollAndSave(embedder(context), pcm) { save(context, it) }
        if (result == OwnVoice.Enrolled.MODEL_FAILED) deleteModel(context) else dropPending(context)
        Monitoring.event("own_voice_enrolled", mapOf("ok" to (result == OwnVoice.Enrolled.OK), "result" to result.name.lowercase(), "waited" to true))
        return result
    }

    /** The model as an embedder, or null when it is not on the phone. */
    fun embedder(context: Context): VoiceEmbedder? = model(context).takeIf { isModelReady(context) }?.let { model -> VoiceEmbedder { model.embed(it) } }

    /** Blocking; off the main thread. Loads the voice model ahead of the next offline dictation, when it will be used. */
    fun prepare(context: Context) {
        if (enrolled(context) != null && isModelReady(context)) model(context).warm()
    }

    /** The gate for an offline dictation: null (nothing changes) unless the model and an enrollment are on the phone. */
    fun gate(context: Context): VoiceGate? {
        val enrolled = enrolled(context) ?: return null
        return OwnVoice.gate(enrolled, embedder(context))
    }
}
