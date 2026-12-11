package app.getmirza.qalam

import android.content.Context
import android.net.Uri
import java.io.File
import java.security.MessageDigest

/**
 * Text files for entries that are only in the account, so summary and «+ پردازش» work on them as on files of this
 * phone. Private to the app; the outputs made from them stay on this phone.
 */
object RemoteDocs {
    /** Far above recordings' and sources' ids, so one number never means two files. */
    private const val BASE = 1L shl 62

    fun id(uid: String): Long {
        val hash = MessageDigest.getInstance("SHA-256").digest(uid.toByteArray())
        return BASE or (java.nio.ByteBuffer.wrap(hash).long and (BASE - 1))
    }

    fun isRemote(id: Long) = id >= BASE

    private fun file(context: Context, id: Long) = File(context.filesDir, "remote-docs/$id.md")

    fun uri(context: Context, id: Long): Uri? = file(context, id).takeIf { it.isFile }?.let(Uri::fromFile)

    fun read(context: Context, id: Long): String? = file(context, id).takeIf { it.isFile }?.readText()

    fun title(context: Context, id: Long): String? = read(context, id)?.lineSequence()?.firstOrNull()?.removePrefix("# ")

    /** Saves the account's text as it is now; the summary and outputs already in the file stay. */
    fun keep(context: Context, id: Long, title: String, spoken: String) {
        // A first line that is a quote would read as part of the file's header; an invisible mark keeps it text.
        val text = spoken.trim().let { if (it.startsWith(">")) "\u200F$it" else it }
        if (text.isBlank()) return
        val file = file(context, id)
        val uri = uri(context, id)
        if (uri == null) {
            file.parentFile?.mkdirs()
            file.writeText("# $title\n\n> ${tr("از حساب میرزا", "From your Mirza account")}\n\n$text\n")
        } else {
            TextFiles.update(context, uri) { doc ->
                if (TranscriptDoc.body(doc) == text) doc else TranscriptDoc.withBody(doc, text)
            }
        }
    }

    /** Sign-out: the account's texts leave the phone with it. */
    fun clear(context: Context) {
        File(context.filesDir, "remote-docs").deleteRecursively()
    }

    fun delete(context: Context, id: Long) {
        file(context, id).delete()
    }
}
