package app.getmirza.qalam

import android.content.Context
import java.io.File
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
     * How like the enrolled voice [phrase] is, -1..1: the best of its 3 s pieces (half a piece apart, the last one
     * ending with the phrase), so a phrase with the owner's voice in any part of it scores as the owner's. It stops
     * at the first piece that is enough to keep the phrase. Null: too short, or the model gave nothing.
     */
    fun score(embedder: VoiceEmbedder, enrolled: FloatArray, phrase: ShortArray): Float? {
        if (phrase.size < MIN_PHRASE) return null
        val starts = if (phrase.size <= WINDOW) listOf(0) else ((0..phrase.size - WINDOW step WINDOW / 2) + (phrase.size - WINDOW)).distinct()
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

    /** The owner's voice print from [speech] (at least [ENROLL_SAMPLES] of it): the mean of four 3 s pieces. Null: not enough. */
    fun enroll(embedder: VoiceEmbedder, speech: ShortArray): FloatArray? {
        if (speech.size < ENROLL_SAMPLES) return null
        val prints = (0 until ENROLL_SAMPLES step WINDOW).map { unit(embedder.embed(floats(speech, it, it + WINDOW))) ?: return null }
        return unit(FloatArray(prints[0].size) { i -> prints.sumOf { it[i].toDouble() }.toFloat() })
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
 * What «صدای من» keeps on the phone: the voice model (an optional download beside the speech models, run by the
 * engine pack) and the owner's voice print. Only the print is kept, in storage that is never backed up; no audio is
 * kept or sent anywhere (owner, 4 Dec).
 */
object OwnVoiceStore {
    private const val ID = "speaker-campplus-zh-en"
    private const val DIR = "models/$ID"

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

    private fun dirs(context: Context) = listOfNotNull(context.getExternalFilesDir(DIR), File(context.filesDir, DIR))

    /** The model file (its hash was checked when it was downloaded), or null. */
    private fun modelFile(context: Context): File? =
        dirs(context).map { File(it, MODEL.name) }.firstOrNull { it.isFile && it.length() == MODEL.bytes }

    fun isModelReady(context: Context): Boolean = EnginePack.isInstalled(context) && modelFile(context) != null

    /** Megabytes still to download (decimal MB, rounded), with the engine pack when it is missing. */
    fun downloadMb(context: Context): Int =
        (((if (modelFile(context) == null) MODEL.bytes else 0L) + (if (EnginePack.isInstalled(context)) 0L else OfflineModels.PACK_BYTES) + 500_000) / 1_000_000).toInt()

    /** Blocking; run off the main thread. Downloads the engine pack when it is missing, then the model. [onProgress] gets 0..1, or -1. */
    fun download(context: Context, isCancelled: () -> Boolean = { false }, onProgress: (Float) -> Unit) {
        val packMissing = !EnginePack.isInstalled(context)
        OfflineSetup.ensurePack(context, isCancelled) { p -> onProgress(if (p < 0) -1f else p * PACK_SHARE) }
        val share = if (packMissing) PACK_SHARE else 0f
        if (modelFile(context) == null) {
            val dir = dirs(context).first().apply { mkdirs() }
            OfflineModel.downloadVerified(MODEL.urls, File(dir, MODEL.name), MODEL.sha256, isCancelled = isCancelled) { p ->
                onProgress(if (p < 0) -1f else share + (1 - share) * p)
            }
        }
        onProgress(1f)
    }

    /** With all the offline files ([OfflineSetup.delete]). The voice print stays: it is the user's, with its own delete. */
    fun deleteModel(context: Context) {
        release()
        dirs(context).forEach { it.deleteRecursively() }
    }

    // The print is only good with the model that made it, so the model is in its file's name.
    private fun printFile(context: Context) = File(context.noBackupFilesDir, "own-voice-$ID.f32")

    /** The owner's voice print, or null (also before the first unlock, when this storage is closed). */
    fun enrolled(context: Context): FloatArray? = runCatching { OwnVoice.fromBytes(printFile(context).readBytes()) }.getOrNull()

    fun isEnrolled(context: Context): Boolean = runCatching { printFile(context).isFile }.getOrDefault(false)

    fun save(context: Context, print: FloatArray) = printFile(context).writeBytes(OwnVoice.toBytes(print))

    fun forget(context: Context) {
        printFile(context).delete()
    }

    private var bridge: SherpaSpeakerBridge? = null
    /** The model did not load in this process: say so once and do not load it again for every phrase. */
    private var broken = false

    /** Loads the model at the first call (on the caller's thread: a session's worker, or the enrollment's) and keeps it. */
    @Synchronized
    private fun embed(context: Context, samples: FloatArray): FloatArray {
        check(!broken) { "the voice model did not load" }
        val loaded = bridge ?: try {
            val started = System.currentTimeMillis()
            SherpaSpeakerBridge(EnginePack.classLoader(context), modelFile(context)!!.absolutePath).also {
                bridge = it
                AppLog.d("own-voice", "voice model ready in ${System.currentTimeMillis() - started} ms")
            }
        } catch (e: Throwable) {
            broken = true
            val real = (e as? java.lang.reflect.InvocationTargetException)?.targetException ?: e
            Report.problem("own_voice_load_failed", real.message ?: real::class.java.simpleName, real)
            throw real
        }
        return loaded.embed(samples)
    }

    @Synchronized
    private fun release() {
        runCatching { bridge?.close() }
        bridge = null
        broken = false
    }

    /** The model as an embedder, or null when it is not on the phone. */
    fun embedder(context: Context): VoiceEmbedder? {
        val app = context.applicationContext
        return if (isModelReady(app)) VoiceEmbedder { embed(app, it) } else null
    }

    /** The gate for an offline dictation: null (nothing changes) unless the model and an enrollment are on the phone. */
    fun gate(context: Context): VoiceGate? {
        if (!isEnrolled(context)) return null
        return OwnVoice.gate(enrolled(context), embedder(context)) { score, ms, dropped ->
            // Numbers only, never the text or the audio.
            AppLog.d("own-voice", "phrase of $ms ms scored $score: ${if (dropped) "dropped" else "kept"}")
            if (dropped) Monitoring.event("own_voice_dropped", mapOf("score" to score, "ms" to ms))
        }
    }
}
