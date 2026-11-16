package app.getmirza.qalam

import android.content.Context
import java.io.File
import java.io.IOException
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * How a model is run by the engine pack. Every kind here is in sherpa-onnx 2.0.1 (checked with `javap`), so a new
 * model of a known kind needs no new engine, only a catalog entry.
 */
enum class ModelRuntime(val requiredFiles: List<String>) {
    /** NeMo CTC, whole utterance (Shenava, Parakeet CTC). */
    NEMO_CTC(listOf(OfflineModel.MODEL_ONNX, OfflineModel.TOKENS_TXT)),

    /**
     * Cache-aware streaming transducer (Nemotron 3.5 and its per-language fine-tunes). Takes a language prompt.
     * Today the utterance is fed after release, like CTC; live text while speaking is a later step.
     */
    STREAMING_TRANSDUCER(listOf("encoder.onnx", "decoder.onnx", "joiner.onnx", OfflineModel.TOKENS_TXT)),
}

/** One file of a model: the app refuses it unless its SHA-256 matches. Our own address comes first in [urls]. */
data class ModelFile(val name: String, val bytes: Long, val sha256: String, val urls: List<String>)

/**
 * One on-device speech model (owner, 16 Nov: people will download a heavier model for better offline text, and for
 * the international plan each language gets a model fine-tuned on that language). A model serves one language; the
 * user picks one model per language. Quality numbers are from our own runs, never only the model card:
 * benchmarks/persian-asr-2026-09-21/results/shenava-offline-choice-20261116.
 */
data class OfflineModelSpec(
    val id: String,
    /** ISO 639-1 code of the spoken language this model was trained for. */
    val language: String,
    val runtime: ModelRuntime,
    /** Short label for the choice control, in the app's language. */
    val label: () -> String,
    /** One plain sentence: size, accuracy, speed. */
    val note: () -> String,
    /** Folder under the app's storage. */
    val dir: String,
    val files: List<ModelFile>,
    /** Peak memory while decoding 30 s on uln (2 threads); a hint for which phones can carry it. */
    val peakRamMb: Int,
    /** For [ModelRuntime.STREAMING_TRANSDUCER]: the language prompt the model expects, e.g. `fa-IR`. */
    val languagePrompt: String? = null,
    /** Licence of the weights, kept beside the files we host. */
    val license: String,
) {
    val downloadBytes: Long get() = files.sumOf { it.bytes }
}

object OfflineModels {
    /** Rounded size of the engine pack, counted once in the download size shown to the user. */
    private const val PACK_BYTES = 9_000_000L
    private const val OURS = "${EnginePack.BASE_URL}/models"
    private const val HF = "https://huggingface.co/Reza2kn"
    private const val TOKENS_FA_SHA = "8e192963f6e666dfa5721e5cbd4710bc1ef592460a45f08cefc94b2db16a6954"

    /** A NeMo CTC model hosted at `<OURS>/<id>/`, with optional mirrors of the same bytes. */
    private fun ctcFiles(id: String, modelBytes: Long, modelSha: String, tokensBytes: Long, tokensSha: String, mirror: String? = null) = listOf(
        ModelFile(OfflineModel.TOKENS_TXT, tokensBytes, tokensSha, listOfNotNull("$OURS/$id/${OfflineModel.TOKENS_TXT}", mirror?.let { "$it/${OfflineModel.TOKENS_TXT}" })),
        ModelFile(OfflineModel.MODEL_ONNX, modelBytes, modelSha, listOfNotNull("$OURS/$id/${OfflineModel.MODEL_ONNX}", mirror?.let { "$it/${OfflineModel.MODEL_ONNX}" })),
    )

    val all: List<OfflineModelSpec> = listOf(
        OfflineModelSpec(
            id = "rizeh-pizeh", language = "fa", runtime = ModelRuntime.NEMO_CTC,
            label = { tr("سبک", "Light") },
            note = { tr("شنوا ریزه‌پیزه، ۳۳ مگابایت. سریع‌ترین، ولی کم‌دقت‌ترین.", "Shenava Rizeh-Pizeh, 33 MB. The fastest, but the least accurate.") },
            dir = "models/shenava-rizeh-pizeh",
            // The first model was published at /engine/model/ before there was a choice; that address stays.
            files = listOf(
                ModelFile(OfflineModel.TOKENS_TXT, 12_236L, TOKENS_FA_SHA, listOf("${EnginePack.BASE_URL}/model/${OfflineModel.TOKENS_TXT}", "$HF/Shenava-Rizeh-Pizeh-v1.0-sherpa-onnx/resolve/main/${OfflineModel.TOKENS_TXT}")),
                ModelFile(OfflineModel.MODEL_ONNX, 33_201_018L, "b1478bd8894558c26f0ce8fdd4a52afcc586ed03422510550425f24b21f68f66", listOf("${EnginePack.BASE_URL}/model/${OfflineModel.MODEL_ONNX}", "$HF/Shenava-Rizeh-Pizeh-v1.0-sherpa-onnx/resolve/main/${OfflineModel.MODEL_ONNX}")),
            ),
            peakRamMb = 463, license = "Apache-2.0",
        ),
        OfflineModelSpec(
            id = "rizeh", language = "fa", runtime = ModelRuntime.NEMO_CTC,
            label = { tr("متعادل", "Balanced") },
            note = { tr("شنوا ریزه، ۳۸ مگابایت. تقریباً هم‌حجم «سبک»، با حدود یک‌چهارم خطای کمتر.", "Shenava Rizeh, 38 MB. About the size of Light, with about a quarter fewer mistakes.") },
            dir = "models/shenava-rizeh-int8",
            // Our own INT8 copy of Reza2kn/Shenava-Rizeh-v1.0-sherpa-onnx (only we host it).
            files = ctcFiles("rizeh-int8", 38_247_095L, "14105b88d47d72ec4dae53966a4ce497a91fa89d8ae6e48457ac45e8199d9350", 12_236L, TOKENS_FA_SHA),
            peakRamMb = 337, license = "Apache-2.0",
        ),
        OfflineModelSpec(
            id = "koochik", language = "fa", runtime = ModelRuntime.NEMO_CTC,
            label = { tr("دقیق", "Accurate") },
            note = { tr("شنوا کوچیک، ۱۳۲ مگابایت. دقیق‌ترین، نزدیک به آنلاین؛ کمی کندتر و برای گوشی‌های قوی‌تر.", "Shenava Koochik, 132 MB. The most accurate, close to online; a bit slower, for stronger phones.") },
            dir = "models/shenava-koochik-int8",
            // Our own INT8 copy of PersianML/Shenava-Koochik-v1.0-sherpa-onnx.
            files = ctcFiles("koochik-int8", 131_954_106L, "0eee62598091b73d93a3004866516e7a2d94bc0919b2f4c755d67cb1b82ae06e", 12_236L, TOKENS_FA_SHA),
            peakRamMb = 458, license = "Apache-2.0",
        ),
        OfflineModelSpec(
            id = "parakeet-110m-en", language = "en", runtime = ModelRuntime.NEMO_CTC,
            label = { tr("استاندارد", "Standard") },
            note = { tr("NVIDIA Parakeet، ۱۳۲ مگابایت. ویژهٔ انگلیسی.", "NVIDIA Parakeet, 132 MB. Trained for English.") },
            dir = "models/parakeet-110m-en-int8",
            // sherpa-onnx's INT8 export of nvidia/parakeet-tdt_ctc-110m (release asr-models), file renamed to model.onnx.
            files = ctcFiles("parakeet-110m-en-int8", 131_652_171L, "9177a9146cf32ee0cc8152276ef95116f312018d316be37ccf57f7efea81fc1a", 9_953L, "450e56bd2f036fe5b6aa821865838cc5aa9d8b0106134ce9a9ba0664abe6cd10"),
            peakRamMb = 626, license = "CC-BY-4.0",
        ),
    )

    /** Spoken languages with at least one model, in catalog order. */
    val languages: List<String> get() = all.map { it.language }.distinct()

    fun forLanguage(language: String): List<OfflineModelSpec> = all.filter { it.language == language }

    fun byId(id: String?): OfflineModelSpec? = all.firstOrNull { it.id == id }

    /** Each language's default for a new user: Persian gets Rizeh (about Light's size, far fewer mistakes). */
    private val DEFAULTS = mapOf("fa" to "rizeh", "en" to "parakeet-110m-en")

    /**
     * The model for [language]: the saved choice when it is a model of that language; with none, the light Persian
     * model when it is already on the phone (users from before the choice keep it, no new download), else the default.
     */
    fun resolve(language: String, saved: String?, legacyReady: Boolean): OfflineModelSpec {
        byId(saved)?.takeIf { it.language == language }?.let { return it }
        if (language == "fa" && legacyReady) return byId("rizeh-pizeh")!!
        return byId(DEFAULTS[language]) ?: forLanguage(language).first()
    }

    /**
     * The spoken language offline dictation uses: the user's choice; else Persian when its old model is already on
     * the phone; else the phone's first language we have a model for ([deviceLanguages] puts Persian first on any
     * Persian sign, so Iranian users get Persian whatever the phone's language); else English, as for the app's own
     * language (APP_PLAN 10b: Persian for Persian, English for everyone else).
     */
    fun pickLanguage(saved: String?, deviceLanguages: List<String>, legacyFaReady: Boolean): String = when {
        saved != null && saved in languages -> saved
        legacyFaReady -> "fa"
        else -> deviceLanguages.firstOrNull { it in languages } ?: "en"
    }

    /** Megabytes still to download to get [model] working (decimal MB, rounded): only what is not on the phone. */
    fun downloadMb(model: OfflineModelSpec, packInstalled: Boolean, modelReady: Boolean = false): Int =
        (((if (modelReady) 0L else model.downloadBytes) + (if (packInstalled) 0L else PACK_BYTES) + 500_000) / 1_000_000).toInt()

    fun downloadMb(context: Context, model: OfflineModelSpec): Int =
        downloadMb(model, EnginePack.isInstalled(context), OfflineModel.isReady(context, model))

    private const val PREFS = "mirza_flow"
    private const val KEY_LANGUAGE = "offline_language"
    private fun keyModel(language: String) = "offline_model.$language"
    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun legacyReady(context: Context) = OfflineModel.isReady(context, byId("rizeh-pizeh")!!)

    fun language(context: Context): String {
        val saved = prefs(context).getString(KEY_LANGUAGE, null)
        return pickLanguage(saved, deviceSpokenLanguages(context), legacyFaReady = saved == null && legacyReady(context))
    }

    fun setLanguage(context: Context, language: String) {
        prefs(context).edit().putString(KEY_LANGUAGE, language).commit()
    }

    /** The model of [language] (by default the offline language). */
    fun current(context: Context, language: String = language(context)): OfflineModelSpec {
        val saved = prefs(context).getString(keyModel(language), null)
        return resolve(language, saved, legacyReady = saved == null && language == "fa" && legacyReady(context))
    }

    fun setCurrent(context: Context, model: OfflineModelSpec) {
        prefs(context).edit().putString(keyModel(model.language), model.id).commit()
    }
}

/** A model download failed for a reason the user should read as is (not "no internet"). */
class ModelDownloadException(message: String) : java.io.IOException(message)

/** Model files on the phone: lookup, streamed download, delete. */
object OfflineModel {
    const val MODEL_ONNX = "model.onnx"
    const val TOKENS_TXT = "tokens.txt"

    private fun dirs(context: Context, model: OfflineModelSpec) =
        listOfNotNull(context.getExternalFilesDir(model.dir), File(context.filesDir, model.dir))

    /**
     * The folder holding every file [model] needs (external app dir first, then internal storage), or null.
     * Files are checked by size here; their hash was checked when they were downloaded.
     */
    fun find(context: Context, model: OfflineModelSpec = OfflineModels.current(context)): File? =
        dirs(context, model).firstOrNull { d -> model.runtime.requiredFiles.all { File(d, it).let { f -> f.isFile && f.length() > 0 } } }

    fun isReady(context: Context, model: OfflineModelSpec = OfflineModels.current(context)): Boolean = find(context, model) != null

    fun delete(context: Context, model: OfflineModelSpec) {
        dirs(context, model).forEach { it.deleteRecursively() }
    }

    fun deleteAll(context: Context) = OfflineModels.all.forEach { delete(context, it) }

    /** Where a new download of [model] is written. */
    fun targetDir(context: Context, model: OfflineModelSpec): File {
        val dir = context.getExternalFilesDir(model.dir) ?: File(context.filesDir, model.dir)
        dir.mkdirs()
        return dir
    }

    /**
     * Tries each of [urls] in turn until one delivers a file whose SHA-256 is [sha256]. A file that
     * downloads fine but has the wrong content counts as a failed attempt, never as a ready model.
     */
    fun downloadVerified(
        urls: List<String>,
        dest: File,
        sha256: String,
        client: OkHttpClient = OkHttpClient(),
        isCancelled: () -> Boolean,
        onProgress: (Float) -> Unit,
    ) {
        var last: Exception? = null
        // Downloaded under another name and checked there: [dest] only ever exists with the right content, so a
        // crash between download and check can never leave an unchecked file that looks ready.
        val unchecked = File(dest.path + ".unchecked")
        for (url in urls) {
            try {
                download(url, unchecked, client, isCancelled, onProgress)
                if (EnginePackFiles.sha256(unchecked).equals(sha256, ignoreCase = true)) {
                    dest.delete()
                    if (!unchecked.renameTo(dest)) throw IOException(tr("ذخیره‌ی مدل ناموفق بود", "Saving the model failed"))
                    return
                }
                unchecked.delete()
                last = ModelDownloadException(tr("فایل دانلودشده سالم نیست؛ دوباره امتحان کنید.", "The downloaded file is damaged; try again."))
            } catch (e: Exception) {
                if (isCancelled()) throw e
                last = e
            }
        }
        throw last ?: IOException(tr("دانلود ناموفق بود", "Download failed"))
    }

    /**
     * Blocking; run off the main thread. Streams to `<file>.part` and renames on success,
     * so a broken download never looks like a ready model. [onProgress] gets 0..1, or -1 when
     * the server sends no length. [isCancelled] is polled between chunks.
     */
    fun download(
        url: String,
        dest: File,
        client: OkHttpClient = OkHttpClient(),
        isCancelled: () -> Boolean,
        onProgress: (Float) -> Unit,
    ) {
        if (url.isBlank()) throw IOException(tr("نشانی دانلود مدل تنظیم نشده است", "The model download address isn't set"))
        val part = File(dest.path + ".part")
        try {
            client.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    AppLog.d("offline-setup", "download refused: HTTP ${resp.code} for $url")
                    throw ModelDownloadException(
                        if (resp.code in 400..499) tr("این فایل الان روی سرور میرزا نیست؛ بعداً دوباره امتحان کنید.", "This file isn't on Mirza's server right now; try again later.")
                        else tr("سرور میرزا الان جواب نمی‌دهد؛ چند دقیقهٔ دیگر دوباره امتحان کنید.", "Mirza's server is not answering right now; try again in a few minutes."),
                    )
                }
                val body = resp.body ?: throw IOException(tr("پاسخ خالی از سرور", "Empty response from the server"))
                val total = body.contentLength()
                var read = 0L
                body.byteStream().use { input ->
                    part.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            if (isCancelled()) throw IOException(tr("دانلود لغو شد", "Download cancelled"))
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            read += n
                            onProgress(if (total > 0) read.toFloat() / total else -1f)
                        }
                    }
                }
                if (total > 0 && read != total) throw IOException(tr("دانلود ناقص ماند", "Download incomplete"))
            }
            if (!part.renameTo(dest)) throw IOException(tr("ذخیره‌ی مدل ناموفق بود", "Saving the model failed"))
        } catch (e: Exception) {
            part.delete()
            throw e
        }
    }
}
