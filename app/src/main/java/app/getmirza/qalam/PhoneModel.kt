package app.getmirza.qalam

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.io.File
import java.util.concurrent.CopyOnWriteArraySet

/**
 * A model the app downloads on request into its own folder ([folder], never backed up): every file is checked against
 * its SHA-256 like the speech models. One download at a time; it goes on when the page closes, and a stopped one
 * continues from where it was. [tag] names it in the events ("ocr_download_start", …).
 */
abstract class PhoneModel(private val tag: String, private val folder: String, val files: List<ModelFile>) {
    val bytes = files.sumOf { it.bytes }
    val megabytes = ((bytes + 500_000) / 1_000_000).toInt()

    /** The engine's native code ships for 64-bit phones (and the test emulator) only. */
    fun isSupported(): Boolean = Build.SUPPORTED_ABIS.firstOrNull().let { it == "arm64-v8a" || it == "x86_64" }

    fun dir(context: Context) = File(context.noBackupFilesDir, folder)

    fun isReady(context: Context): Boolean = isSupported() && isWhole(dir(context))

    /** Every file is in [dir] at its full size; its content was checked when it was downloaded. */
    fun isWhole(dir: File): Boolean = files.all { File(dir, it.name).length() == it.bytes }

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
        Monitoring.event("${tag}_model_deleted")
        changed()
    }

    /** Starts the download now and returns; nothing happens while one is running. */
    fun download(context: Context) {
        val app = context.applicationContext
        if (!begin()) return
        Thread({ run(app) { false } }, "mirza-$tag-download").start()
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

    /** The files have just arrived, on the download's thread. */
    protected open fun arrived(app: Context) {}

    @Synchronized private fun begin(): Boolean {
        if (state != null) return false
        state = State(0f)
        stopping = false
        error = null
        Monitoring.event("${tag}_download_start")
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
            Monitoring.event("${tag}_download_done")
            state = null
            // The files are here and checked; what follows them failing is not a failed download.
            runCatching { arrived(app) }.onFailure { Report.problem("${tag}_arrived_failed", it.message ?: it::class.java.simpleName, it) }
        } catch (e: Exception) {
            if (!stopping && !isCancelled()) {
                Report.problem("${tag}_download_failed", e.message ?: e::class.java.simpleName, e)
                error = UserErrors.text(e, tr("دانلود نشد", "Download failed"))
            }
        } finally {
            state = null
            changed()
        }
        return isReady(app)
    }
}
