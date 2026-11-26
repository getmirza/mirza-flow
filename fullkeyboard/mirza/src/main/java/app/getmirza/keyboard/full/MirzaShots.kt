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
import java.io.InputStream
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/** One screenshot on the phone (spec ک۵): its MediaStore id and address, and when it was taken (wall-clock ms). */
data class Shot(val id: Long, val uri: String, val takenAt: Long)

/** Where screenshots come from; [MediaStoreShotSource] on a phone, a fake in tests. Every call is off the main thread except [watch]. */
interface ShotSource {
    fun newest(): Shot?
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
    private const val CHIP_DONE = "chip_done"

    val permission: String
        get() = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE

    fun isGranted(context: Context): Boolean = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    fun declined(context: Context): Boolean = prefs(context).getBoolean(DECLINED, false)
    fun setDeclined(context: Context, declined: Boolean) { prefs(context).edit().putBoolean(DECLINED, declined).apply() }

    /** The screenshot whose chip already showed once (the chip shows once per screenshot). */
    fun chipDone(context: Context): Long = prefs(context).getLong(CHIP_DONE, -1)
    fun setChipDone(context: Context, id: Long) { prefs(context).edit().putLong(CHIP_DONE, id).apply() }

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
 * [blocked]: private mode or a sensitive field (password). [granted]: image access.
 */
class MirzaShots(
    private val context: Context,
    private val blocked: () -> Boolean,
    private val granted: () -> Boolean = { MirzaImageAccess.isGranted(context) },
    val source: ShotSource = testSource ?: MediaStoreShotSource(context),
    private val io: Executor = testIo ?: defaultIo,
    private val main: Handler = Handler(Looper.getMainLooper()),
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** What the clipboard page shows about screenshots. */
    sealed class PageRow {
        object None : PageRow()
        /** Image access was never asked: the page offers it (first use). */
        object Ask : PageRow()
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
    /** How many times the phone's images were read (tests: none without access). */
    var reads = 0
        private set

    private var open = false
    private var stopWatch: (() -> Unit)? = null
    private var generation = 0
    private val expire = Runnable { if (chip.onTick(now()) == null) onChipChanged(null) else scheduleExpiry() }
    private val refreshSoon = Runnable { refresh() }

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
    }

    /** A key was pressed: one field read when no chip shows (constant time, spec س). */
    fun onTyping() {
        if (chip.shown == null) return
        dropChip()
    }

    fun onPrivateMode(on: Boolean) { if (on) { dropChip(); newest = null } }

    fun dismissChip() = dropChip()

    fun stop() { stopWatching(); main.removeCallbacks(expire) }

    /** Reads the newest screenshot on [io]; nothing without access, in private mode or in a sensitive field. */
    fun refresh() {
        if (blocked() || !granted()) return
        val asked = ++generation
        reads++
        io.execute {
            val shot = runCatching { source.newest() }.getOrNull()
            main.post {
                if (asked != generation) return@post
                newest = shot
                if (open) offerChip()
                onNewest()
            }
        }
    }

    fun pageRow(): PageRow = when {
        blocked() -> PageRow.None
        !granted() -> if (MirzaImageAccess.declined(context)) PageRow.None else PageRow.Ask
        else -> newest?.takeIf { now() - it.takenAt in -MirzaShotChip.CLOCK_SLACK_MS until CARD_MS }?.let { PageRow.Newest(it) } ?: PageRow.None
    }

    /** Loads a small picture of [shot] on [io] and gives it on the main thread (null when it cannot be read). */
    fun thumbnail(shot: Shot, px: Int, done: (Bitmap?) -> Unit) {
        if (!granted()) return done(null)
        io.execute {
            val bitmap = runCatching { source.thumbnail(shot, px) }.getOrNull()
            main.post { done(bitmap) }
        }
    }

    /** Crops [shot] to [box] and writes it for sending, on [io]; [done] gets the file's address, or null. */
    fun prepare(shot: Shot, box: CropBox, done: (Uri?) -> Unit) {
        if (!granted()) return done(null)
        io.execute {
            val uri = runCatching { MirzaCrop.writeForSending(context, source, shot, box) }
                .onFailure { android.util.Log.w("MirzaShots", "prepare: ${it.javaClass.simpleName}") }.getOrNull()
            main.post { done(uri) }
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
        /** Tests of the real service: a fake image library and a worker that runs at once. */
        @androidx.annotation.VisibleForTesting var testSource: ShotSource? = null
        @androidx.annotation.VisibleForTesting var testIo: Executor? = null
        private val defaultIo: Executor by lazy {
            Executors.newSingleThreadExecutor { Thread(it, "mirza-shots").apply { priority = Thread.MIN_PRIORITY } }
        }
    }
}

/** Screenshots from Android's image library: the newest image in a «Screenshots» folder. */
class MediaStoreShotSource(private val context: Context) : ShotSource {
    private val images: Uri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI

    override fun newest(): Shot? {
        val path = if (Build.VERSION.SDK_INT >= 29) MediaStore.Images.Media.RELATIVE_PATH else @Suppress("DEPRECATION") MediaStore.Images.Media.DATA
        val args = Bundle().apply {
            putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, "$path LIKE ?")
            putStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, arrayOf("%Screenshot%"))
            putStringArray(android.content.ContentResolver.QUERY_ARG_SORT_COLUMNS, arrayOf(MediaStore.Images.Media.DATE_ADDED))
            putInt(android.content.ContentResolver.QUERY_ARG_SORT_DIRECTION, android.content.ContentResolver.QUERY_SORT_DIRECTION_DESCENDING)
            putInt(android.content.ContentResolver.QUERY_ARG_LIMIT, 1)
        }
        val columns = arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DATE_ADDED)
        context.contentResolver.query(images, columns, args, null)?.use { c ->
            if (!c.moveToFirst()) return null
            val id = c.getLong(0)
            return Shot(id, Uri.withAppendedPath(images, id.toString()).toString(), c.getLong(1) * 1000)
        }
        return null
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
