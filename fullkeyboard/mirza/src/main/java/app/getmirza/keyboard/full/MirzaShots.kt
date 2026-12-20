package app.getmirza.keyboard.full

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.InputStream
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/** One screenshot on the phone (spec ک۵): its MediaStore id and address, and when it was taken (wall-clock ms). */
data class Shot(val id: Long, val uri: String, val takenAt: Long)

/** Where screenshots come from; [MediaStoreShotSource] on a phone, a fake in tests. Every call is off the main thread except [watch]. */
interface ShotSource {
    fun newest(): Shot?
    /** Screenshots with an id above [afterId], oldest first, at most [limit]: several taken while the keyboard was closed (owner, 19 Dec 2026). */
    fun since(afterId: Long, limit: Int): List<Shot> = listOfNotNull(newest()).filter { it.id > afterId }
    fun open(shot: Shot): InputStream?
    fun thumbnail(shot: Shot, px: Int): Bitmap?
    /** Calls [onChange] (on the main thread) when the phone's images change; the returned function stops it. */
    fun watch(onChange: () -> Unit): () -> Unit
}

/**
 * Image access (spec ک۵): asked only at first use, from the clipboard page, with a plain explanation
 * ([MirzaImageAccessActivity]). «نه، ممنون» or Android's «اجازه نمی‌دهم» is remembered, and the page does not ask again.
 * Without access no image code runs: no MediaStore query, no observer, no screenshot row or chip.
 */
object MirzaImageAccess {
    private const val PREFS = "mirza_shots"
    private const val DECLINED = "access_declined"
    private const val ANDROID_REFUSED = "android_refused"
    private const val UNANSWERED = "android_unanswered"
    private const val CHIP_DONE = "chip_done"
    private const val LAST_ADDED = "last_added"

    val permission: String
        get() = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE

    fun isGranted(context: Context): Boolean = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    /** What the keyboard asks Android for; on Android 14+ also «selected photos only», so Android offers that choice. */
    val requested: Array<String>
        get() = if (Build.VERSION.SDK_INT >= 34) arrayOf(permission, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) else arrayOf(permission)

    /**
     * Android 14+ «selected photos only»: new screenshots are never among them, so it counts as no access; the page
     * does not offer access again (the explanation said once what full access is for).
     */
    fun isPartial(context: Context): Boolean = Build.VERSION.SDK_INT >= 34 && !isGranted(context) &&
        context.checkSelfPermission(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED

    fun declined(context: Context): Boolean = prefs(context).getBoolean(DECLINED, false)
    fun setDeclined(context: Context, declined: Boolean) { prefs(context).edit().putBoolean(DECLINED, declined).apply() }

    /**
     * Android's own question, as for the microphone ([app.getmirza.qalam.MicPermission]): [androidRefused] is a real
     * refusal (Android showed its question and the person said no); [unanswered] counts questions closed without an
     * answer in a row. Mirza's own «نه، ممنون» is neither (review of alpha53, 1 Dec).
     */
    fun androidRefused(context: Context): Boolean = prefs(context).getBoolean(ANDROID_REFUSED, false)
    fun setAndroidRefused(context: Context, refused: Boolean) { prefs(context).edit().putBoolean(ANDROID_REFUSED, refused).putInt(UNANSWERED, 0).apply() }
    fun unanswered(context: Context): Int = prefs(context).getInt(UNANSWERED, 0)
    fun setUnanswered(context: Context, count: Int) { prefs(context).edit().putInt(UNANSWERED, count).apply() }

    /** The screenshot whose chip already showed once (the chip shows once per screenshot). */
    fun chipDone(context: Context): Long = prefs(context).getLong(CHIP_DONE, -1)
    fun setChipDone(context: Context, id: Long) { prefs(context).edit().putLong(CHIP_DONE, id).apply() }

    /** The newest screenshot already added to the clipboard history: each one is added once. */
    fun lastAdded(context: Context): Long = prefs(context).getLong(LAST_ADDED, -1)
    fun setLastAdded(context: Context, id: Long) { prefs(context).edit().putLong(LAST_ADDED, id).apply() }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

/**
 * The screenshot chip's rules (spec ک۵), plain Kotlin: a screenshot taken under [FRESH_MS] ago shows as a chip once.
 * It goes when used, dismissed, typed over, when the keyboard closes, or when it gets old; then that screenshot never
 * shows as a chip again. No chip in private mode or a sensitive field ([offer]'s `blocked`).
 */
class MirzaShotChip(var doneId: Long = -1) {
    var shown: Shot? = null
        private set

    /** Offers [shot]; true when a chip for a new screenshot starts showing now (the caller keeps [doneId]). */
    fun offer(shot: Shot?, now: Long, blocked: Boolean): Shot? {
        if (shot == null || blocked) return hide()
        if (shown?.id == shot.id) return onTick(now)
        val age = now - shot.takenAt
        if (shot.id == doneId || age < -CLOCK_SLACK_MS || age >= FRESH_MS) return hide()
        doneId = shot.id // once: also when the keyboard closes before anything is done with it
        shown = shot
        return shot
    }

    fun onTick(now: Long): Shot? {
        val s = shown ?: return null
        if (now - s.takenAt >= FRESH_MS) hide()
        return shown
    }

    fun remainingMs(now: Long): Long = shown?.let { FRESH_MS - (now - it.takenAt) } ?: 0

    fun hide(): Shot? { shown = null; return null }

    companion object {
        /** Same as the copied-text chip: 2 minutes. */
        const val FRESH_MS = MirzaClipChip.FRESH_MS
        /** A screenshot's time is in whole seconds: allow the rounding. */
        const val CLOCK_SLACK_MS = 2_000L
    }
}

/**
 * Screenshots in the keyboard (spec ک۵): the newest one on the clipboard page and, when it is fresh, as a chip in the
 * top bar. All MediaStore work runs on [io]; the key-press path only reads [chip]'s field ([onTyping]).
 * [blocked]: private mode or a field other than plain text or an address ([allows]). [granted]: image access.
 */
class MirzaShots(
    private val context: Context,
    private val blocked: () -> Boolean,
    private val granted: () -> Boolean = { MirzaImageAccess.isGranted(context) },
    val source: ShotSource = MediaStoreShotSource(context),
    private val io: Executor = defaultIo,
    private val main: Handler = Handler(Looper.getMainLooper()),
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** What the clipboard page shows about screenshots. */
    sealed class PageRow {
        object None : PageRow()
        /** Image access was never asked: the page offers it (first use). */
        object Ask : PageRow()
        /** Access was declined (or only some photos given): one quiet line says how to allow it (owner, 1 Dec). */
        object AskAgain : PageRow()
        data class Newest(val shot: Shot) : PageRow()
    }

    val chip = MirzaShotChip(MirzaImageAccess.chipDone(context))
    /** The newest screenshot read so far (null: none, or not read). */
    var newest: Shot? = null
        private set
    /** The chip changed (null: hide it). */
    var onChipChanged: (Shot?) -> Unit = {}
    /** [newest] changed: the page shows it. */
    var onNewest: () -> Unit = {}
    /** A screenshot read for the first time: the clipboard keeps it like a copy (owner, 28 Nov). */
    var onSeen: (Shot) -> Unit = {}
    /** How many times the phone's images were read (tests: none without access). */
    var reads = 0
        private set

    /** Pictures copied in other apps (the clipboard's own copies): read without image access, which is for the phone's library. */
    private val clipImages = ClipImageSource(MirzaClipFiles.dirs(context))
    private fun sourceOf(shot: Shot) = if (MirzaClipFiles.isOwn(shot.uri)) clipImages else source

    private var open = false
    private var stopWatch: (() -> Unit)? = null
    private var generation = 0
    private val expire = Runnable { if (chip.onTick(now()) == null) onChipChanged(null) else scheduleExpiry() }
    private val refreshSoon = Runnable { refresh() }

    /** Private mode or a sensitive field now: nothing of the phone's images shows. */
    val isBlocked: Boolean get() = blocked()
    /** The keyboard is open in a field. */
    val isOpen: Boolean get() = open

    // Sent pictures left by an earlier run (the process ended before their delete).
    init { io.execute { runCatching { MirzaCrop.sweep(context) } } }

    /** The keyboard opened in a field: with access, read the newest screenshot and watch for new ones. */
    fun onStartInput() {
        open = true
        if (blocked() || !granted()) { dropChip(); stopWatching(); return }
        if (stopWatch == null) stopWatch = runCatching { source.watch { main.removeCallbacks(refreshSoon); main.postDelayed(refreshSoon, WATCH_DELAY_MS) } }.getOrNull()
        refresh()
    }

    fun onFinishInput() {
        open = false
        generation++
        stopWatching()
        dropChip()
        io.execute { runCatching { MirzaCrop.sweep(context) } }
    }

    /** A key was pressed: one field read when no chip shows (constant time, spec س). */
    fun onTyping() {
        if (chip.shown == null) return
        dropChip()
    }

    /** Private mode on: the chip goes, and a page that shows the newest screenshot draws again without it. */
    fun onPrivateMode(on: Boolean) { if (on) { dropChip(); newest = null; onNewest() } }

    fun dismissChip() = dropChip()

    fun stop() { stopWatching(); main.removeCallbacks(expire) }

    /** Reads the newest screenshot on [io]; nothing without access, in private mode or in a sensitive field. */
    fun refresh() {
        if (blocked() || !granted()) return
        val asked = ++generation
        reads++
        io.execute {
            val shot = runCatching { source.newest() }.getOrNull()
            // Every screenshot taken since the last one added, not only the newest: three taken with the keyboard closed
            // were three to add, and only the last one reached the clipboard (owner, 19 Dec 2026). The first time ever
            // (nothing added yet) only the newest is added, so old screenshots do not flood the history.
            val last = MirzaImageAccess.lastAdded(context)
            val missed = if (last < 0) listOfNotNull(shot) else (runCatching { source.since(last, MISSED_MAX) }.getOrDefault(emptyList()) + listOfNotNull(shot)).distinctBy { it.id }
            main.post {
                if (asked != generation) return@post
                // Checked again here: private mode may have come on while it was read (review of 28 Nov, finding 6). A
                // screenshot is added once ever, so one the person deleted does not come back (finding 7).
                if (!blocked()) for (m in missed.sortedBy { it.id }) {
                    if (m.id <= MirzaImageAccess.lastAdded(context) || now() - m.takenAt >= CARD_MS) continue
                    MirzaImageAccess.setLastAdded(context, m.id)
                    onSeen(m)
                }
                // A screenshot older than a day is not added, but is still passed over, so it is not offered later.
                if (shot != null && !blocked() && shot.id > MirzaImageAccess.lastAdded(context)) MirzaImageAccess.setLastAdded(context, shot.id)
                newest = shot
                if (open) offerChip()
                onNewest()
            }
        }
    }

    fun pageRow(): PageRow = when {
        blocked() -> PageRow.None
        !granted() -> if (MirzaImageAccess.declined(context) || MirzaImageAccess.isPartial(context)) PageRow.AskAgain else PageRow.Ask
        else -> newest?.takeIf { now() - it.takenAt in -MirzaShotChip.CLOCK_SLACK_MS until CARD_MS }?.let { PageRow.Newest(it) } ?: PageRow.None
    }

    /** Loads a small picture of [shot] on [io] and gives it on the main thread (null when it cannot be read). */
    fun thumbnail(shot: Shot, px: Int, done: (Bitmap?) -> Unit) {
        if (!MirzaClipFiles.isOwn(shot.uri) && !granted()) return done(null)
        io.execute {
            val bitmap = runCatching { sourceOf(shot).thumbnail(shot, px) }.getOrNull()
            main.post { done(bitmap) }
        }
    }

    /**
     * Crops [shot] to [box] and writes it for sending, on [io] at normal priority (the person waits for it); [done]
     * gets the file's address, or null. The file is deleted after [MirzaCrop.KEEP_MS].
     */
    fun prepare(shot: Shot, box: CropBox, done: (Uri?) -> Unit) {
        if (!MirzaClipFiles.isOwn(shot.uri) && !granted()) return done(null)
        io.execute {
            val thread = Thread.currentThread()
            val priority = thread.priority
            thread.priority = Thread.NORM_PRIORITY
            val file = try {
                runCatching { MirzaCrop.writeForSending(context, sourceOf(shot), shot, box) }
                    .onFailure { android.util.Log.w("MirzaShots", "prepare: ${it.javaClass.simpleName}") }.getOrNull()
            } finally { thread.priority = priority }
            val uri = file?.let { runCatching { FileProvider.getUriForFile(context, context.packageName, it) }.getOrNull() }
            if (file != null) main.postDelayed({ io.execute { file.delete() } }, MirzaCrop.KEEP_MS)
            main.post { done(uri) }
        }
    }

    /**
     * Copies a copied file ([MirzaClipFiles]) for sending under its [name], on [io]; [done] gets the copy's address, or
     * null. The copy is deleted after [MirzaCrop.KEEP_MS]. The name is not logged.
     */
    fun prepareFile(uri: String, name: String, done: (Uri?) -> Unit) {
        io.execute {
            val file = runCatching { MirzaClipFiles.fileOf(MirzaClipFiles.dirs(context), uri)?.let { MirzaCrop.copyForSending(context, it, name) } }
                .onFailure { android.util.Log.w("MirzaShots", "prepare file: ${it.javaClass.simpleName}") }.getOrNull()
            val shared = file?.let { runCatching { FileProvider.getUriForFile(context, context.packageName, it) }.getOrNull() }
            if (file != null) main.postDelayed({ io.execute { file.parentFile?.deleteRecursively() } }, MirzaCrop.KEEP_MS)
            main.post { done(shared) }
        }
    }

    private fun offerChip() {
        val before = chip.shown
        val shown = chip.offer(newest, now(), blocked())
        if (shown != null && before?.id != shown.id) MirzaImageAccess.setChipDone(context, shown.id)
        if (shown != null) scheduleExpiry() else main.removeCallbacks(expire)
        if (shown != before) onChipChanged(shown)
    }

    private fun dropChip() {
        main.removeCallbacks(expire)
        if (chip.shown == null) return
        chip.hide()
        onChipChanged(null)
    }

    private fun scheduleExpiry() {
        main.removeCallbacks(expire)
        main.postDelayed(expire, chip.remainingMs(now()).coerceAtLeast(1_000))
    }

    private fun stopWatching() {
        main.removeCallbacks(refreshSoon)
        stopWatch?.invoke()
        stopWatch = null
    }

    companion object {
        /** The page shows the newest screenshot of the last day. */
        const val CARD_MS = 24 * 60 * 60 * 1000L
        private const val WATCH_DELAY_MS = 600L
        private const val MISSED_MAX = 10
        /** Screenshots show only in ordinary text fields and address fields: none in password, code, card, phone, number or e-mail fields. */
        fun allows(kind: FieldKind): Boolean = kind == FieldKind.TEXT || kind == FieldKind.URL

        internal val defaultIo: Executor by lazy {
            Executors.newSingleThreadExecutor { Thread(it, "mirza-shots").apply { priority = Thread.MIN_PRIORITY } }
        }
    }
}

/** Screenshots from Android's image library: the newest image that [selection] calls a screenshot. */
class MediaStoreShotSource(private val context: Context) : ShotSource {
    private val images: Uri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI

    override fun newest(): Shot? {
        val path = if (Build.VERSION.SDK_INT >= 29) MediaStore.Images.Media.RELATIVE_PATH else @Suppress("DEPRECATION") MediaStore.Images.Media.DATA
        val (where, whereArgs) = selection(path)
        val args = Bundle().apply {
            putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, where)
            putStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, whereArgs)
            putStringArray(android.content.ContentResolver.QUERY_ARG_SORT_COLUMNS, arrayOf(MediaStore.Images.Media.DATE_ADDED))
            putInt(android.content.ContentResolver.QUERY_ARG_SORT_DIRECTION, android.content.ContentResolver.QUERY_SORT_DIRECTION_DESCENDING)
            putInt(android.content.ContentResolver.QUERY_ARG_LIMIT, 1)
        }
        val columns = arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DATE_ADDED, path, MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
        context.contentResolver.query(images, columns, args, null)?.use { c ->
            if (!c.moveToFirst()) return null
            // The same rule again in Kotlin, on the row the image library gave back.
            if (!isScreenshotFolder(folderOf(c.getString(2)), c.getString(3))) return null
            val id = c.getLong(0)
            return Shot(id, Uri.withAppendedPath(images, id.toString()).toString(), c.getLong(1) * 1000)
        }
        return null
    }

    override fun since(afterId: Long, limit: Int): List<Shot> {
        val path = if (Build.VERSION.SDK_INT >= 29) MediaStore.Images.Media.RELATIVE_PATH else @Suppress("DEPRECATION") MediaStore.Images.Media.DATA
        val (where, whereArgs) = selection(path)
        val args = Bundle().apply {
            putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, "($where) AND ${MediaStore.Images.Media._ID} > ?")
            putStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, whereArgs + afterId.toString())
            putStringArray(android.content.ContentResolver.QUERY_ARG_SORT_COLUMNS, arrayOf(MediaStore.Images.Media._ID))
            putInt(android.content.ContentResolver.QUERY_ARG_SORT_DIRECTION, android.content.ContentResolver.QUERY_SORT_DIRECTION_DESCENDING) // the newest ones, if more than [limit] came
            putInt(android.content.ContentResolver.QUERY_ARG_LIMIT, limit)
        }
        val columns = arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DATE_ADDED, path, MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
        val out = ArrayList<Shot>()
        context.contentResolver.query(images, columns, args, null)?.use { c ->
            while (c.moveToNext()) {
                if (!isScreenshotFolder(folderOf(c.getString(2)), c.getString(3))) continue
                val id = c.getLong(0)
                out += Shot(id, Uri.withAppendedPath(images, id.toString()).toString(), c.getLong(1) * 1000)
            }
        }
        return out
    }

    companion object {
        /**
         * Which images are screenshots: only those in a screenshots folder (Pictures/Screenshots on Pixel,
         * DCIM/Screenshots on Samsung and Xiaomi, or a folder Android calls «Screenshots»). A file named «Screenshot…»
         * saved in another folder, by a messenger for example, is not one the person took (review of alpha53, 1 Dec;
         * the explanation says «گرفته‌اید»). LIKE is case-blind for these letters.
         */
        fun selection(pathColumn: String): Pair<String, Array<String>> =
            "($pathColumn LIKE ? OR ${MediaStore.Images.Media.BUCKET_DISPLAY_NAME} LIKE ?)" to
                // Android 9's column is the whole file path: the word must be in a folder, before a «/».
                arrayOf(if (pathColumn == @Suppress("DEPRECATION") MediaStore.Images.Media.DATA) "%Screenshot%/%" else "%Screenshot%", "%Screenshot%")

        /** [path]: the folder (relative path, or the folder of the file path on Android 9); [bucket]: the folder's name. */
        fun isScreenshotFolder(path: String?, bucket: String?): Boolean =
            listOfNotNull(path, bucket).any { it.contains("screenshot", ignoreCase = true) }

        /** Android 9 gives the whole file path: only its folder counts, not the file's own name. */
        private fun folderOf(path: String?): String? =
            if (Build.VERSION.SDK_INT >= 29) path else path?.substringBeforeLast('/', missingDelimiterValue = "")
    }

    override fun open(shot: Shot): InputStream? = context.contentResolver.openInputStream(Uri.parse(shot.uri))

    override fun thumbnail(shot: Shot, px: Int): Bitmap? {
        val uri = Uri.parse(shot.uri)
        if (Build.VERSION.SDK_INT >= 29) return context.contentResolver.loadThumbnail(uri, android.util.Size(px, px), null)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= px) sample *= 2
        return context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
    }

    override fun watch(onChange: () -> Unit): () -> Unit {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) = onChange()
        }
        context.contentResolver.registerContentObserver(images, true, observer)
        return { context.contentResolver.unregisterContentObserver(observer) }
    }
}
