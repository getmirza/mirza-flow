package app.getmirza.qalam

import android.content.Context
import android.net.Uri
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

    private fun write(context: Context, uri: Uri, content: String) {
        context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(content.toByteArray(Charsets.UTF_8)) }
            ?: throw IOException("cannot write the text file")
    }
}
