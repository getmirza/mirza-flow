package app.getmirza.qalam

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import java.io.FileOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One recording as the phone's own file system sees it. */
data class LibraryItem(
    val id: Long,
    val uri: Uri,
    val name: String,
    /** Folder relative to the storage root, e.g. `Recordings/میرزا قلم/`. */
    val folder: String,
    val sizeBytes: Long,
    val modifiedSec: Long,
)

/** A file being recorded: written straight into the visible folder from the first packet. */
class OpenRecording(val item: LibraryItem, private val pfd: ParcelFileDescriptor) {
    val out = FileOutputStream(pfd.fileDescriptor)

    fun close() {
        runCatching { out.flush(); out.fd.sync() }
        runCatching { out.close() }
        runCatching { pfd.close() }
    }
}

/**
 * Recordings live in a normal, visible folder (`Recordings/میرزا قلم` on Android 12+, `Music/میرزا قلم`
 * on Android 10-11, which do not allow a Recordings folder), created through MediaStore: no storage
 * permission, and the Files app and other players see the file while it is still being recorded.
 * Moving a recording to another folder is a metadata change, not a copy.
 */
class RecordingLibrary(context: Context) {
    private val app = context.applicationContext
    private val resolver get() = app.contentResolver
    private val collection: Uri get() = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

    /** Top-level folders MediaStore accepts for audio on this Android version. */
    val roots: List<String> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        listOf("Recordings", "Music", "Podcasts")
    } else {
        listOf("Music", "Podcasts")
    }

    val defaultFolder: String get() = "${roots.first()}/$APP_FOLDER/"

    fun create(now: Long = System.currentTimeMillis(), folder: String = defaultFolder): OpenRecording {
        val stamp = SimpleDateFormat("yyyy-MM-dd HH.mm", Locale.US).format(Date(now))
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, "ضبط $stamp.ogg")
            put(MediaStore.Audio.Media.MIME_TYPE, MIME)
            put(MediaStore.Audio.Media.RELATIVE_PATH, normalize(folder))
        }
        val uri = resolver.insert(collection, values) ?: throw IOException("could not create the recording file")
        val pfd = try {
            resolver.openFileDescriptor(uri, "w") ?: throw IOException("could not open the recording file")
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
        val item = get(ContentUris.parseId(uri)) ?: LibraryItem(ContentUris.parseId(uri), uri, "", normalize(folder), 0, now / 1000)
        return OpenRecording(item, pfd)
    }

    /** Newest first; only files this app created (after a reinstall Android hides them from the app, not from the user). */
    fun list(): List<LibraryItem> {
        val out = ArrayList<LibraryItem>()
        query("${MediaStore.Audio.Media.OWNER_PACKAGE_NAME} = ? AND ${MediaStore.Audio.Media.MIME_TYPE} = ?", arrayOf(app.packageName, MIME)) { out.add(it) }
        return out.sortedByDescending { it.modifiedSec }
    }

    fun get(id: Long): LibraryItem? {
        var found: LibraryItem? = null
        query("${MediaStore.Audio.Media._ID} = ?", arrayOf(id.toString())) { found = it }
        return found
    }

    fun rename(item: LibraryItem, newName: String) {
        val clean = newName.trim().replace(Regex("[\\\\/:*?\"<>|]"), " ").trim().ifEmpty { throw IOException("empty name") }
        update(item, ContentValues().apply { put(MediaStore.Audio.Media.DISPLAY_NAME, if (clean.endsWith(".ogg")) clean else "$clean.ogg") })
    }

    /** [folder] is relative to the storage root; it is created when missing. */
    fun move(item: LibraryItem, folder: String) {
        update(item, ContentValues().apply { put(MediaStore.Audio.Media.RELATIVE_PATH, normalize(folder)) })
    }

    fun delete(item: LibraryItem) {
        resolver.delete(item.uri, null, null)
    }

    /** Opens an existing recording for replacing its content ("rwt" truncates). */
    fun openForRewrite(item: LibraryItem): OpenRecording {
        val pfd = resolver.openFileDescriptor(item.uri, "rwt") ?: throw IOException("could not open the recording file")
        return OpenRecording(item, pfd)
    }

    fun durationMs(item: LibraryItem): Long = runCatching {
        MediaMetadataRetriever().run {
            try {
                setDataSource(app, item.uri)
                extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong() ?: 0L
            } finally {
                release()
            }
        }
    }.getOrDefault(0L)

    private fun update(item: LibraryItem, values: ContentValues) {
        if (resolver.update(item.uri, values, null, null) <= 0) throw IOException("could not change the recording")
    }

    private fun query(selection: String, args: Array<String>, each: (LibraryItem) -> Unit) {
        val cols = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.RELATIVE_PATH,
            MediaStore.Audio.Media.SIZE,
            MediaStore.Audio.Media.DATE_MODIFIED,
        )
        resolver.query(collection, cols, selection, args, null)?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                each(LibraryItem(id, ContentUris.withAppendedId(collection, id), c.getString(1).orEmpty(), c.getString(2).orEmpty(), c.getLong(3), c.getLong(4)))
            }
        }
    }

    companion object {
        const val APP_FOLDER = "میرزا قلم"
        const val MIME = "audio/ogg"

        fun normalize(folder: String): String {
            val parts = folder.split('/').map { it.trim() }.filter { it.isNotEmpty() && it != "." && it != ".." }
            return parts.joinToString("/", postfix = "/")
        }
    }
}
