package app.getmirza.qalam

import android.content.Context
import java.io.File
import java.io.IOException
import okhttp3.OkHttpClient
import okhttp3.Request

/** Local speech model file (Allahyari INT4): lookup, streamed download, delete. */
object OfflineModel {
    const val MODEL_ONNX = "model.onnx"
    const val TOKENS_TXT = "tokens.txt"
    private const val HF_BASE = "https://huggingface.co/Reza2kn/Shenava-Rizeh-Pizeh-v1.0-sherpa-onnx/resolve/main"

    /** Our own copy first (Hugging Face is slow or blocked for many users in Iran), the original as a fallback. */
    val MODEL_URLS = listOf("${EnginePack.BASE_URL}/model/$MODEL_ONNX", "$HF_BASE/$MODEL_ONNX")
    val TOKENS_URLS = listOf("${EnginePack.BASE_URL}/model/$TOKENS_TXT", "$HF_BASE/$TOKENS_TXT")
    const val MODEL_SHA256 = "b1478bd8894558c26f0ce8fdd4a52afcc586ed03422510550425f24b21f68f66"
    const val TOKENS_SHA256 = "8e192963f6e666dfa5721e5cbd4710bc1ef592460a45f08cefc94b2db16a6954"
    const val MODEL_BYTES = 33_201_018L
    private const val DIR = "models/shenava-rizeh-pizeh"

    /** Candidate locations in priority order: external app dir, then internal storage. */
    fun candidates(context: Context): List<File> = listOfNotNull(
        context.getExternalFilesDir(DIR),
        File(context.filesDir, DIR),
    ).map { File(it, MODEL_ONNX) }

    /** The downloaded, non-empty model file, or null. */
    fun find(context: Context): File? = candidates(context).firstOrNull { it.isFile && it.length() > 0 }

    fun isReady(context: Context): Boolean {
        val f = find(context) ?: return false
        val tokens = File(f.parentFile, TOKENS_TXT)
        return tokens.isFile && tokens.length() > 0
    }

    fun delete(context: Context) {
        listOfNotNull(context.getExternalFilesDir(DIR), File(context.filesDir, DIR)).forEach { d ->
            d.deleteRecursively()
        }
    }

    /** Where a new download is written. */
    fun targetDir(context: Context): File {
        val dir = context.getExternalFilesDir(DIR) ?: File(context.filesDir, DIR)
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
        for (url in urls) {
            try {
                download(url, dest, client, isCancelled, onProgress)
                if (EnginePackFiles.sha256(dest).equals(sha256, ignoreCase = true)) return
                dest.delete()
                last = IOException(tr("فایل دانلودشده سالم نیست", "The downloaded file is damaged"))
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
                if (!resp.isSuccessful) throw IOException(tr("دانلود ناموفق بود (${resp.code})", "Download failed (${resp.code})"))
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
