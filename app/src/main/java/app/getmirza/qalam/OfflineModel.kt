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
    const val DEFAULT_DOWNLOAD_URL = "https://huggingface.co/Reza2kn/Shenava-Rizeh-Pizeh-v1.0-sherpa-onnx/resolve/main/model.onnx"
    const val TOKENS_DOWNLOAD_URL = "https://huggingface.co/Reza2kn/Shenava-Rizeh-Pizeh-v1.0-sherpa-onnx/resolve/main/tokens.txt"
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
        if (url.isBlank()) throw IOException("نشانی دانلود مدل تنظیم نشده است")
        val part = File(dest.path + ".part")
        try {
            client.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                if (!resp.isSuccessful) throw IOException("دانلود ناموفق بود (${resp.code})")
                val body = resp.body ?: throw IOException("پاسخ خالی از سرور")
                val total = body.contentLength()
                var read = 0L
                body.byteStream().use { input ->
                    part.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            if (isCancelled()) throw IOException("دانلود لغو شد")
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            read += n
                            onProgress(if (total > 0) read.toFloat() / total else -1f)
                        }
                    }
                }
                if (total > 0 && read != total) throw IOException("دانلود ناقص ماند")
            }
            if (!part.renameTo(dest)) throw IOException("ذخیره‌ی مدل ناموفق بود")
        } catch (e: Exception) {
            part.delete()
            throw e
        }
    }
}
