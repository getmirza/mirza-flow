package app.getmirza.qalam

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.io.File
import java.util.concurrent.CopyOnWriteArraySet

/**
 * The files of «خواندن متن عکس بدون اینترنت»: downloaded on request from the author's Hugging Face repository at one
 * fixed revision (we do not host them), each checked against its SHA-256 like the speech models. One download at a
 * time; it goes on when the page closes, and a stopped one continues from where it was.
 */
object OcrModel {
    const val CREDIT = "Bina 0.4 Microscopy, Reza2kn, CC BY-NC 4.0"
    private const val BASE = "https://huggingface.co/Reza2kn/Bina-0.4-Microscopy/resolve/78886cef0ba985b47f9807a0a059f60be94087bc"

    private fun file(name: String, bytes: Long, sha256: String) = ModelFile(name, bytes, sha256, listOf("$BASE/$name"))

    val files = listOf(
        file("vocab.json", 20_007L, "d4330d46b65dca6f328fa6191bf02240c819ad83d9216bd9c78c13de895048dc"),
        file("det_main.onnx", 2_858_861L, "19834986995b2445d4242b4ddf691568fd9c62f23ad639310f460f8f839122b4"),
        file("det_print.onnx", 2_858_861L, "fe5aa44fa6092c79ee165a1f3fc741bb27e2c5f2d935cf099f0591a86a5b7ee8"),
        file("reader.int8.onnx", 8_912_732L, "6f63a4f371541961c46afe32a7887ff73d173458187eca2971bfd80a06c308e2"),
    )
    val bytes = files.sumOf { it.bytes }
    val megabytes = ((bytes + 500_000) / 1_000_000).toInt()

    /** The engine's native code ships for 64-bit phones (and the test emulator) only. */
    fun isSupported(): Boolean = Build.SUPPORTED_ABIS.firstOrNull().let { it == "arm64-v8a" || it == "x86_64" }

    fun dir(context: Context) = File(context.noBackupFilesDir, "ocr-bina")

    fun isReady(context: Context): Boolean = isSupported() && files.all { File(dir(context), it.name).length() == it.bytes }

    /** [fraction] of the whole download, 0..1. */
    data class State(val fraction: Float)

    @Volatile var state: State? = null
        private set
    @Volatile var error: String? = null
        private set
    @Volatile private var stopping = false

    private val listeners = CopyOnWriteArraySet<() -> Unit>()
    private val main by lazy { Handler(Looper.getMainLooper()) }

    /** Told on the main thread after any change. */
    fun listen(l: () -> Unit) = listeners.add(l)
    fun unlisten(l: () -> Unit) = listeners.remove(l)

    private fun changed() = main.post { listeners.forEach { it() } }

    fun stop() { stopping = true }

    fun delete(context: Context) {
        dir(context).deleteRecursively()
        error = null
        Monitoring.event("ocr_model_deleted")
        changed()
    }

    /** Starts the download now and returns; nothing happens while one is running. */
    fun download(context: Context) {
        val app = context.applicationContext
        if (!begin()) return
        Thread({ run(app) { false } }, "mirza-ocr-download").start()
    }

    /**
     * The same download for a job that waits for it (the Wi-Fi-queued backup, [OcrBackupWorker]): blocks until it
     * ends and says whether the files are on the phone. [isCancelled] stops it; what came stays for the next try.
     */
    fun fetch(context: Context, isCancelled: () -> Boolean): Boolean {
        val app = context.applicationContext
        if (!begin()) return isReady(app)
        return run(app, isCancelled)
    }

    @Synchronized private fun begin(): Boolean {
        if (state != null) return false
        state = State(0f)
        stopping = false
        error = null
        Monitoring.event("ocr_download_start")
        changed()
        return true
    }

    private fun run(app: Context, isCancelled: () -> Boolean): Boolean {
        try {
            val dir = dir(app).apply { mkdirs() }
            var done = 0L
            var shown = 0
            for (f in files) {
                val target = File(dir, f.name)
                if (target.length() != f.bytes) {
                    OfflineModel.downloadVerified(f.urls, target, f.sha256, isCancelled = { stopping || isCancelled() }) { p ->
                        val fraction = (done + (f.bytes * p.coerceAtLeast(0f)).toLong()).toFloat() / bytes
                        if ((fraction * 100).toInt() != shown) {
                            shown = (fraction * 100).toInt()
                            state = State(fraction)
                            changed()
                        }
                    }
                }
                done += f.bytes
            }
            Monitoring.event("ocr_download_done")
            state = null
            // Pictures and PDFs that waited for this are read now.
            Sources.get(app).readWaitingOnPhone()
        } catch (e: Exception) {
            if (!stopping && !isCancelled()) {
                Report.problem("ocr_download_failed", e.message ?: e::class.java.simpleName, e)
                error = UserErrors.text(e, tr("دانلود نشد", "Download failed"))
            }
        } finally {
            state = null
            changed()
        }
        return isReady(app)
    }
}
