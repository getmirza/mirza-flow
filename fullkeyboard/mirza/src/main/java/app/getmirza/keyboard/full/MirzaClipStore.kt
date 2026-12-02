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
    /** The settings switch, read on [io] before each write: with history off nothing is written (C4). */
    private val historyOn: () -> Boolean = { true },
    /** A save that failed: the reason only (an exception class), never any clipboard text. */
    private val onError: (String) -> Unit = {},
) {
    @Volatile var items: List<ClipItem> = emptyList()
        private set
    @Volatile var loaded = false
        private set
    private val listeners = mutableListOf<() -> Unit>()

    init {
        io.execute {
            // History off: the file goes at start too, so a process that died while switching off leaves nothing.
            if (!historyOn()) {
                runCatching { file.delete() }
                loaded = true
                notifyChanged()
                return@execute
            }
            val read = runCatching { if (file.isFile) MirzaClipCodec.decode(file.readText()) else emptyList() }.getOrDefault(emptyList())
            val pruned = MirzaClipHistory.prune(read, clock())
            items = pruned
            loaded = true
            if (pruned != read) save(pruned)
            notifyChanged()
        }
    }

    /** Runs on the main thread after each change. */
    fun addListener(listener: () -> Unit) { if (listener !in listeners) listeners += listener }
    fun removeListener(listener: () -> Unit) { listeners -= listener }
    val listenerCount: Int get() = listeners.size

    /** The items still alive now (expired ones are hidden at once; [pruneNow] drops them from the file). */
    fun visible(): List<ClipItem> = MirzaClipHistory.prune(items, clock())

    fun add(text: String, copiedAt: Long, formatted: Boolean) = change { MirzaClipHistory.add(it, text, minOf(copiedAt, clock()), formatted) }
    fun pin(id: Long, on: Boolean) = change { MirzaClipHistory.pin(it, id, on, now = clock()) }
    /** Adds [text] (if needed) and pins it, in one step. */
    fun addPinned(text: String, copiedAt: Long, formatted: Boolean) = change { list ->
        val added = MirzaClipHistory.add(list, text, minOf(copiedAt, clock()), formatted)
        added.firstOrNull { it.text.trim() == text.trim() }?.let { MirzaClipHistory.pin(added, it.id, true) } ?: list
    }
    fun addShot(uri: String, label: String, takenAt: Long) = change { MirzaClipHistory.addShot(it, uri, label, minOf(takenAt, clock())) }
    fun addImage(uri: String, label: String, takenAt: Long) = change { MirzaClipHistory.addImage(it, uri, label, minOf(takenAt, clock())) }
    fun delete(id: Long) = change { MirzaClipHistory.delete(it, id) }
    fun deleteUnpinned() = change { MirzaClipHistory.deleteUnpinned(it) }

    /** Expired items leave the file now (the keyboard calls this when it opens; C4). */
    fun pruneNow() = change { it }

    /** Everything goes, pinned items too, and the file is deleted; then [after] runs on the same worker. */
    fun clearAll(after: () -> Unit = {}) = io.execute {
        items = emptyList()
        runCatching { file.delete() }
        runCatching(after)
        notifyChanged()
    }

    private fun change(edit: (List<ClipItem>) -> List<ClipItem>) = io.execute {
        if (!historyOn()) return@execute
        val next = MirzaClipHistory.prune(edit(items), clock())
        if (next == items && (next.isNotEmpty() || !file.exists())) return@execute
        items = next
        save(next)
        notifyChanged()
    }

    /**
     * Writes a new file, syncs it, and renames it over the old one (atomic on the phone's file system), so a crash
     * mid-write never leaves a half file and a failed write never removes the good one.
     */
    private fun save(list: List<ClipItem>) {
        try {
            file.parentFile?.mkdirs()
            if (list.isEmpty()) { file.delete(); return }
            val tmp = File(file.parentFile, file.name + ".tmp")
            java.io.FileOutputStream(tmp).use { out ->
                out.write(MirzaClipCodec.encode(list).toByteArray())
                out.fd.sync()
            }
            if (!tmp.renameTo(file)) {
                tmp.delete()
                onError("rename")
            }
        } catch (e: Exception) {
            onError(e.javaClass.simpleName)
        }
    }

    private fun notifyChanged() = post(Runnable { listeners.toList().forEach { it() } })

    companion object {
        @Volatile private var instance: MirzaClipStore? = null

        /** One store per process: the keyboard and the settings screen share it. */
        fun get(context: Context): MirzaClipStore = instance ?: synchronized(this) {
            instance ?: context.applicationContext.let { appContext ->
                MirzaClipStore(
                    File(appContext.noBackupFilesDir, "mirza_clipboard.txt"),
                    Executors.newSingleThreadExecutor { Thread(it, "mirza-clipboard").apply { priority = Thread.MIN_PRIORITY } },
                    Handler(Looper.getMainLooper())::post,
                    historyOn = { isHistoryOn(appContext) },
                    onError = { reason -> app.getmirza.qalam.Monitoring.event("keyboard_clipboard_save_failed", mapOf("reason" to reason)) },
                )
            }.also { instance = it }
        }

        /** Tests: each test app has its own folders, so the shared store is made again. */
        @androidx.annotation.VisibleForTesting
        fun resetForTests() { instance = null }

        private const val PREFS = "mirza_clipboard"
        private const val HISTORY_ON = "history_on"

        /** The settings switch «سابقه‌ی کلیپ‌بورد» (on by default). */
        fun isHistoryOn(context: Context) =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(HISTORY_ON, true)

        /**
         * Turning it off clears the history (spec ک۸): the file is deleted first, then the setting is written (C4); the
         * store also deletes the file at start while the setting is off.
         */
        fun setHistoryOn(context: Context, on: Boolean) {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            if (on) prefs.edit().putBoolean(HISTORY_ON, true).commit()
            else get(context).clearAll { prefs.edit().putBoolean(HISTORY_ON, false).commit() }
        }

        /**
         * The system clip already taken into the history (its copy time and a hash of its text, never the text): a
         * deleted item is not taken again when the keyboard reopens. Written only for a clip that was saved; an
         * excluded clip leaves nothing on disk (C2).
         */
        fun lastSeen(context: Context): String = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("seen", "").orEmpty()
        fun setLastSeen(context: Context, key: String) =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("seen", key).apply()

        /**
         * Copy times (Android's clock numbers, nothing from the text) of the last few clips the keyboard excluded
         * (password field, private mode, marked sensitive): the keyboard's process restarts often, and such a clip
         * must stay excluded afterwards.
         */
        fun excludedStamps(context: Context): Set<Long> =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("excluded", "").orEmpty()
                .split(',').mapNotNull { it.toLongOrNull() }.toSet()
        fun addExcludedStamp(context: Context, stamp: Long) {
            val kept = (excludedStamps(context) - stamp).toList().takeLast(7) + stamp
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("excluded", kept.joinToString(",")).apply()
        }

        /**
         * Copy times (nothing from the text) of the last few clips the keyboard saw and did not keep by itself: a
         * secret-looking copy, or one seen while the history was off. They are not taken in later.
         */
        fun seenStamps(context: Context): Set<Long> =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("seen_stamps", "").orEmpty()
                .split(',').mapNotNull { it.toLongOrNull() }.toSet()
        fun addSeenStamp(context: Context, stamp: Long) {
            val kept = (seenStamps(context) - stamp).toList().takeLast(15) + stamp
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("seen_stamps", kept.joinToString(",")).apply()
        }

        /** The clip whose chip was used, dismissed or typed over, so it does not come back after a restart (C3). */
        fun chipDone(context: Context): String = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("chip_done", "").orEmpty()
        fun setChipDone(context: Context, key: String) =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("chip_done", key).apply()
    }
}
