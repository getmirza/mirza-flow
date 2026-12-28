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
    /**
     * The file (or a line of it) could not be read: pins may be missing here, and that must not read as «unpinned
     * here» to the account sync ([MirzaPinSync.forgetClipBase]).
     */
    private val onUnreadable: () -> Unit = {},
    /** Where copied pictures and files are kept ([MirzaClipFiles]); null: this store keeps none. */
    private val ownFiles: MirzaClipFiles.Dirs? = null,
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
                ownFiles?.let { runCatching { MirzaClipFiles.sweep(it, emptyList()) } }
                loaded = true
                notifyChanged()
                return@execute
            }
            val text = runCatching { if (file.isFile) file.readText() else "" }
            val read = text.getOrNull()?.let(MirzaClipCodec::decode).orEmpty()
            if (text.isFailure || read.size < text.getOrDefault("").lineSequence().count { it.isNotBlank() }) runCatching(onUnreadable)
            val pruned = MirzaClipHistory.prune(read, clock())
            items = pruned
            loaded = true
            if (pruned != read) save(pruned)
            // Copies no item names (an expired item's, or left by a process that ended) go. Not after a failed read:
            // the items may still be in the file.
            if (text.isSuccess) ownFiles?.let { dirs -> runCatching { MirzaClipFiles.sweep(dirs, pruned.map { it.uri }) } }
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
    /**
     * A picture or a file copied in another app: [read] copies its bytes into [ownFiles] on the worker and gives its
     * item (with the copy's address), or null when it is not kept. A copy that did not become an item is deleted.
     */
    fun addCopied(read: (MirzaClipFiles.Dirs) -> ClipItem?) = io.execute {
        val dirs = ownFiles ?: return@execute
        if (!historyOn()) return@execute
        val item = runCatching { read(dirs) }.getOrNull() ?: return@execute
        update { MirzaClipHistory.addCopied(it, item.copy(copiedAt = minOf(item.copiedAt, clock()))) }
        if (items.none { it.uri == item.uri }) runCatching { MirzaClipFiles.fileOf(dirs, item.uri)?.delete() }
    }
    fun addImage(uri: String, label: String, takenAt: Long) = change { MirzaClipHistory.addImage(it, uri, label, minOf(takenAt, clock())) }
    /** The account's pins, merged by [MirzaPinSync]: the pinned texts become exactly [texts] (with history on only). */
    fun applyPins(texts: List<String>) = change { MirzaClipHistory.syncPins(it, texts, clock()) }
    fun delete(id: Long) = change { MirzaClipHistory.delete(it, id) }
    fun deleteUnpinned() = change { MirzaClipHistory.deleteUnpinned(it) }

    /** Expired items leave the file now (the keyboard calls this when it opens; C4). */
    fun pruneNow() = change { it }

    /** Everything goes, pinned items too, and the file is deleted; then [after] runs on the same worker. */
    fun clearAll(after: () -> Unit = {}) = io.execute {
        items = emptyList()
        runCatching { file.delete() }
        ownFiles?.let { runCatching { MirzaClipFiles.sweep(it, emptyList()) } }
        runCatching(after)
        notifyChanged()
    }

    private fun change(edit: (List<ClipItem>) -> List<ClipItem>) = io.execute { update(edit) }

    /** On the worker. */
    private fun update(edit: (List<ClipItem>) -> List<ClipItem>) {
        if (!historyOn()) return
        val before = items
        val next = MirzaClipHistory.prune(edit(before), clock())
        if (next == before && (next.isNotEmpty() || !file.exists())) return
        items = next
        save(next)
        // An item that left (expired, deleted, cleared, over the caps) takes its copied picture or file with it.
        ownFiles?.let { dirs ->
            val kept = next.mapNotNull { it.uri }.toSet()
            before.forEach { if (it.uri != null && it.uri !in kept) runCatching { MirzaClipFiles.fileOf(dirs, it.uri)?.delete() } }
        }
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
                    onUnreadable = { MirzaPinSync.forgetClipBase(appContext) },
                    ownFiles = MirzaClipFiles.dirs(appContext),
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
         * Turning it off clears the history (spec ک۸). The setting is written at once, so a copy made right after the
         * switch is not kept (flaky unit tests, 3 Dec: it was written later on the store's worker); then the file is
         * deleted on the worker. A change still queued there sees «off» and writes nothing, and the store deletes the
         * file at start while the setting is off, so a process that ends in between leaves nothing (C4).
         */
        fun setHistoryOn(context: Context, on: Boolean) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(HISTORY_ON, on).commit()
            // Clearing the phone is not deleting the pins on the account: the next sync brings them back.
            if (!on) MirzaPinSync.forgetClipBase(context)
            if (!on) get(context).clearAll()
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

        /** The clip whose chip was used, dismissed or typed over, so it does not come back after a restart (C3). */
        fun chipDone(context: Context): String = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("chip_done", "").orEmpty()
        fun setChipDone(context: Context, key: String) =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("chip_done", key).apply()
    }
}
