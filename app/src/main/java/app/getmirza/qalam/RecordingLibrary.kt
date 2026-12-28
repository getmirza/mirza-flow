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
    /** Our own recordings are Ogg/Opus; recordings moved over from the old recorder are m4a or wav. */
    val mime: String = RecordingLibrary.MIME,
    /** When the file was made (0 when Android does not say); [modifiedSec] changes with every edit or rename. */
    val addedSec: Long = 0,
) {
    /** When the recording was made, for lists and dates: its creation time, or its last change when that is unknown. */
    val createdSec get() = if (addedSec > 0) addedSec else modifiedSec

    /** Only Ogg/Opus recordings can have a clip spliced in ("ضبط از این نقطه"). */
    val canSplice get() = mime == RecordingLibrary.MIME
}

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

    /**
     * Newest first: the files this app created, and, when the user allowed reading audio ([canSeeOlder]), every
     * recording in the app's own folders. After a reinstall Android forgets which files were the app's and hides
     * them from it (not from the user); the permission is how they come back into the library.
     */
    fun list(): List<LibraryItem> {
        val out = LinkedHashMap<Long, LibraryItem>()
        val marks = KNOWN_MIMES.joinToString(",") { "?" }
        query(
            "${MediaStore.Audio.Media.OWNER_PACKAGE_NAME} = ? AND ${MediaStore.Audio.Media.MIME_TYPE} IN ($marks)",
            arrayOf(app.packageName) + KNOWN_MIMES,
        ) { out[it.id] = it }
        if (canSeeOlder(app)) {
            val folders = roots.map { "$it/$APP_FOLDER/" }
            val folderMarks = folders.joinToString(",") { "?" }
            query(
                "${MediaStore.Audio.Media.RELATIVE_PATH} IN ($folderMarks) AND ${MediaStore.Audio.Media.MIME_TYPE} IN ($marks)",
                (folders + KNOWN_MIMES).toTypedArray(),
            ) { out.putIfAbsent(it.id, it) }
        }
        return out.values.sortedByDescending { it.createdSec }
    }

    /**
     * Copies an audio file into the recordings folder under [name] and returns it. The copy is checked
     * byte for byte by size; if it is short, it is removed and an IOException is thrown, so the caller
     * keeps its original.
     */
    fun import(name: String, mime: String, length: Long, open: () -> java.io.InputStream): LibraryItem {
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, name)
            put(MediaStore.Audio.Media.MIME_TYPE, mime)
            put(MediaStore.Audio.Media.RELATIVE_PATH, defaultFolder)
        }
        val uri = resolver.insert(collection, values) ?: throw IOException("could not create the recording file")
        try {
            val written = resolver.openOutputStream(uri, "w")!!.use { out -> open().use { it.copyTo(out) } }
            if (written != length) throw IOException("copied $written of $length bytes")
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
        return get(ContentUris.parseId(uri)) ?: throw IOException("the copied recording is not visible")
    }

    fun get(id: Long): LibraryItem? {
        var found: LibraryItem? = null
        query("${MediaStore.Audio.Media._ID} = ?", arrayOf(id.toString())) { found = it }
        return found
    }

    /**
     * [item] with the size its file has now. Android's list still says a few hundred bytes (only the file's header)
     * for a while after a recording ends, and an upload that announces that size is refused at once (26 Dec: the
     * text of a meeting then waited for the scheduler's next try, two minutes or much longer).
     */
    fun withSizeOnDisk(item: LibraryItem): LibraryItem {
        val onDisk = runCatching { resolver.openFileDescriptor(item.uri, "r")?.use { it.statSize } }.getOrNull() ?: return item
        return if (onDisk > 0) item.copy(sizeBytes = onDisk) else item
    }

    fun rename(item: LibraryItem, newName: String) {
        val clean = FileMeta.baseName(newName.trim().replace(Regex("[\\\\/:*?\"<>|]"), " ").trim()).ifEmpty { throw IOException("empty name") }
        val extension = item.name.substringAfterLast('.', "ogg")
        update(item, ContentValues().apply { put(MediaStore.Audio.Media.DISPLAY_NAME, "$clean.$extension") })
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
            MediaStore.Audio.Media.MIME_TYPE,
            MediaStore.Audio.Media.DATE_ADDED,
        )
        resolver.query(collection, cols, selection, args, null)?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                each(
                    LibraryItem(
                        id, ContentUris.withAppendedId(collection, id), c.getString(1).orEmpty(), c.getString(2).orEmpty(),
                        c.getLong(3), c.getLong(4), c.getString(5) ?: MIME, c.getLong(6),
                    ),
                )
            }
        }
    }

    companion object {
        const val APP_FOLDER = "میرزا قلم"
        const val MIME = "audio/ogg"
        const val MIME_M4A = "audio/mp4"
        const val MIME_WAV = "audio/x-wav"

        /** Every audio type the list shows: ours, and what the old recorder left (Android may label m4a and wav either way). */
        val KNOWN_MIMES = arrayOf(MIME, MIME_M4A, "audio/x-m4a", "audio/m4a", "audio/aac", MIME_WAV, "audio/wav", "audio/mpeg")

        /** The permission that lets the app see recordings it no longer owns (Android 13+ asks for audio only). */
        val READ_AUDIO: String = if (Build.VERSION.SDK_INT >= 33) android.Manifest.permission.READ_MEDIA_AUDIO else android.Manifest.permission.READ_EXTERNAL_STORAGE

        fun canSeeOlder(context: Context) = context.checkSelfPermission(READ_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED

        fun normalize(folder: String): String {
            val parts = folder.split('/').map { it.trim() }.filter { it.isNotEmpty() && it != "." && it != ".." }
            return parts.joinToString("/", postfix = "/")
        }
    }
}
