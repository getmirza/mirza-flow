package app.getmirza.qalam

import android.content.Context
import android.net.Uri
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * A recording's text, read so that it is never silently empty (owner, 7 Nov: «متن خالی می‌آید»).
 *
 * The text file in `Documents/میرزا قلم` is for the user and for sharing; Android can stop letting the app read it
 * (a reinstall). So every text the app writes or reads is also kept in the app's private folder, under the
 * recording's fixed id ([LibraryDb]). Reading tries the shared file, then the private copy (and writes the shared
 * file again from it), and says plainly when neither is there, so the page can offer to bring the text back.
 */
class RecordingTexts private constructor(context: Context) {
    private val app = context.applicationContext
    private val db = LibraryDb.get(app)
    private val dir = File(app.filesDir, "texts").apply { mkdirs() }
    /** Problems already logged in this run, so a list that redraws does not log them again and again. */
    private val logged = ConcurrentHashMap.newKeySet<String>()

    sealed interface Result {
        /** The text, from wherever it was found. */
        data class Found(val markdown: String) : Result
        /** No text was made for this recording (yet). */
        data object None : Result
        /** A text was made but cannot be read on this phone any more: it can be brought back from the account. */
        data object Lost : Result
    }

    fun read(item: LibraryItem): Result {
        val transcriber = LibraryTranscriber.get(app)
        val job = transcriber.job(item)
        val row = db.ensure(item)
        val copy = File(dir, "${row.uid}.md")
        job.mdUri?.let { uri ->
            TextFiles.read(app, Uri.parse(uri))?.let { markdown ->
                if (!copy.exists() || copy.readText() != markdown) save(row.uid, markdown)
                return Result.Found(markdown)
            }
            once(row.uid, "text_file_unreadable") { db.event(row.uid, "text_file_unreadable") }
        }
        if (copy.exists()) {
            val markdown = copy.readText()
            // The shared file is gone or closed to the app: write it again so editing and sharing work.
            if (job.mdUri != null) once(row.uid, "relink") {
                val ok = transcriber.relink(item, markdown) != null
                db.event(row.uid, if (ok) "text_file_rewritten" else "text_file_rewrite_failed")
                Monitoring.event("text_relinked", mapOf("ok" to ok))
            }
            return Result.Found(markdown)
        }
        if (job.done) {
            once(row.uid, "lost") {
                db.event(row.uid, "text_lost")
                Monitoring.event("text_lost")
            }
            return Result.Lost
        }
        return Result.None
    }

    /** Keeps the app's copy of a text that was just written or changed. */
    fun keep(item: LibraryItem, markdown: String) {
        val row = db.ensure(item)
        save(row.uid, markdown)
        db.event(row.uid, "text_saved")
    }

    private fun save(uid: String, markdown: String) {
        val file = File(dir, "$uid.md")
        val tmp = File(dir, "$uid.md.tmp")
        tmp.writeText(markdown)
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
        db.setTextUri(uid, Uri.fromFile(file).toString())
    }

    private fun once(uid: String, what: String, block: () -> Unit) {
        if (logged.add("$uid:$what")) runCatching(block)
    }

    companion object {
        @Volatile private var instance: RecordingTexts? = null

        fun get(context: Context): RecordingTexts = instance ?: synchronized(this) { instance ?: RecordingTexts(context).also { instance = it } }
    }
}
