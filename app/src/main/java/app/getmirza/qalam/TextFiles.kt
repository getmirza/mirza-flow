package app.getmirza.qalam

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import java.io.IOException

/**
 * Reading and changing a recording's text file. Several things write into the same file: the editor, the title and
 * summary after the text, and the outputs (minutes, booklet, …), sometimes at the same moment. Every change goes
 * through [update]: it reads the file as it is now, changes it, and writes it back under one lock, so no writer
 * loses another's work. A failed write puts the old text back.
 */
object TextFiles {
    private val lock = Any()

    fun read(context: Context, uri: Uri): String? =
        runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) } }.getOrNull()

    /** Returns the new text. Throws when the file cannot be read or written; the file then stays as it was. */
    fun update(context: Context, uri: Uri, change: (String) -> String): String = synchronized(lock) {
        val old = read(context, uri) ?: throw IOException("cannot read the text file")
        val new = change(old)
        if (new == old) return new
        try {
            write(context, uri, new)
        } catch (e: Exception) {
            // "wt" empties the file first; put the old text back so a failed write leaves the file as it was.
            if (old.isNotBlank()) runCatching { write(context, uri, old) }
            throw e
        }
        new
    }

    /**
     * Creates `Documents/میرزا قلم/<base>.md` through MediaStore (no storage permission); returns its Uri and the name
     * Android gave it (a number is added when the name is taken).
     */
    fun create(context: Context, base: String, content: String): Pair<Uri, String> {
        val resolver = context.contentResolver
        val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val values = ContentValues().apply {
            put(MediaStore.Files.FileColumns.DISPLAY_NAME, "$base.md")
            put(MediaStore.Files.FileColumns.MIME_TYPE, "text/markdown")
            put(MediaStore.Files.FileColumns.RELATIVE_PATH, "Documents/${RecordingLibrary.APP_FOLDER}/")
        }
        val uri = resolver.insert(collection, values) ?: throw IOException("could not create the text file")
        try {
            write(context, uri, content)
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
        val name = resolver.query(uri, arrayOf(MediaStore.Files.FileColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "$base.md"
        return uri to name
    }

    private fun write(context: Context, uri: Uri, content: String) {
        context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(content.toByteArray(Charsets.UTF_8)) }
            ?: throw IOException("cannot write the text file")
    }
}
