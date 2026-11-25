package app.getmirza.keyboard.full

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.io.File
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * The clipboard history on this phone (spec ک۱, ک۸): one file in the app's private no-backup folder, so it survives
 * closing the keyboard and a reboot, is never in a cloud backup, and no other app can read it. Every change and every
 * disk read/write runs in order on one background thread, never on the touch path; the page reads [items], a snapshot.
 * Nothing here sends anything anywhere and nothing is logged.
 */
class MirzaClipStore(
    private val file: File,
    private val io: Executor,
    private val post: (Runnable) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    @Volatile var items: List<ClipItem> = emptyList()
        private set
    @Volatile var loaded = false
        private set
    private val listeners = mutableListOf<() -> Unit>()

    init {
        io.execute {
            val read = runCatching { if (file.isFile) MirzaClipCodec.decode(file.readText()) else emptyList() }.getOrDefault(emptyList())
            val pruned = MirzaClipHistory.prune(read, clock())
            items = pruned
            loaded = true
            if (pruned != read) save(pruned)
            notifyChanged()
        }
    }

    /** Runs on the main thread after each change. */
    fun addListener(listener: () -> Unit) { listeners += listener }
    fun removeListener(listener: () -> Unit) { listeners -= listener }

    /** The items still alive now (expired ones are hidden at once and dropped from the file on the next change). */
    fun visible(): List<ClipItem> = MirzaClipHistory.prune(items, clock())

    fun add(text: String, copiedAt: Long, formatted: Boolean) = change { MirzaClipHistory.add(it, text, minOf(copiedAt, clock()), formatted) }
    fun pin(id: Long, on: Boolean) = change { MirzaClipHistory.pin(it, id, on) }
    fun pinText(text: String) = change { list -> list.firstOrNull { it.text == text.trim() }?.let { MirzaClipHistory.pin(list, it.id, true) } ?: list }
    fun delete(id: Long) = change { MirzaClipHistory.delete(it, id) }
    fun deleteUnpinned() = change { MirzaClipHistory.deleteUnpinned(it) }

    /** Everything goes, pinned items too, and the file is deleted (the settings switch turned off). */
    fun clearAll() = io.execute {
        items = emptyList()
        runCatching { file.delete() }
        notifyChanged()
    }

    private fun change(edit: (List<ClipItem>) -> List<ClipItem>) = io.execute {
        val next = MirzaClipHistory.prune(edit(items), clock())
        if (next == items) return@execute
        items = next
        save(next)
        notifyChanged()
    }

    /** Writes a new file and then swaps it in, so a crash mid-write never leaves a half file. */
    private fun save(list: List<ClipItem>) {
        runCatching {
            file.parentFile?.mkdirs()
            if (list.isEmpty()) { file.delete(); return }
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(MirzaClipCodec.encode(list))
            if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
        }
    }

    private fun notifyChanged() = post(Runnable { listeners.toList().forEach { it() } })

    companion object {
        @Volatile private var instance: MirzaClipStore? = null

        /** One store per process: the keyboard and the settings screen share it. */
        fun get(context: Context): MirzaClipStore = instance ?: synchronized(this) {
            instance ?: MirzaClipStore(
                File(context.applicationContext.noBackupFilesDir, "mirza_clipboard.txt"),
                Executors.newSingleThreadExecutor { Thread(it, "mirza-clipboard").apply { priority = Thread.MIN_PRIORITY } },
                Handler(Looper.getMainLooper())::post,
            ).also { instance = it }
        }

        private const val PREFS = "mirza_clipboard"
        private const val HISTORY_ON = "history_on"

        /** The settings switch «سابقهٔ کلیپ‌بورد» (on by default). */
        fun isHistoryOn(context: Context) =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(HISTORY_ON, true)

        /** Turning it off clears the history at once (spec ک۸). */
        fun setHistoryOn(context: Context, on: Boolean) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(HISTORY_ON, on).apply()
            if (!on) get(context).clearAll()
        }

        /**
         * The system clip already taken into the history (its copy time and a hash of its text, never the text): a
         * deleted item is not taken again when the keyboard reopens.
         */
        fun lastSeen(context: Context): String = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("seen", "").orEmpty()
        fun setLastSeen(context: Context, key: String) =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("seen", key).apply()
    }
}
