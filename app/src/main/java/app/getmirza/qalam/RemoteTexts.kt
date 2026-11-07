package app.getmirza.qalam

import android.content.Context
import java.io.File
import java.io.IOException

/**
 * The text of an entry that is only in the account (no file on this phone). It is read from the server's finished
 * task the entry points at, and a copy is kept in the app, so the next time it opens without the internet.
 * Reading costs nothing: no task is made again. Blocks (disk, network): call it off the main thread.
 */
class RemoteTexts(context: Context, private val api: MirzaApi) {
    private val app = context.applicationContext
    private val dir = File(app.filesDir, "remote-texts")

    sealed interface Result {
        class Found(val text: String) : Result
        /** The entry has no finished text yet (or the server has none for it). */
        object None : Result
        /** The text could not be asked for now: signed out or no connection. */
        object Unreachable : Result
    }

    fun read(row: SyncRow): Result {
        val copy = File(dir, "${row.uid}.txt")
        if (copy.isFile) runCatching { copy.readText() }.getOrNull()?.takeIf { it.isNotBlank() }?.let { return Result.Found(it) }
        if (!api.auth.isSignedIn) return Result.Unreachable
        var unreachable = false
        for (ref in row.taskRefs) {
            val kind = ref.substringBefore(':')
            val uid = ref.substringAfter(':', "")
            if (uid.isEmpty()) continue
            val text = try {
                ask(kind, uid)
            } catch (e: ApiException) {
                // The server has no such task (any more) or no text: the next reference may.
                if (e.code != 404) unreachable = true
                null
            } catch (e: IOException) {
                unreachable = true
                null
            }
            if (!text.isNullOrBlank()) {
                runCatching { dir.mkdirs(); copy.writeText(text) }
                Monitoring.event("server_only_text_read", mapOf("kind" to kind))
                return Result.Found(text)
            }
        }
        return if (unreachable) Result.Unreachable else Result.None
    }

    private fun ask(kind: String, uid: String): String? = when (kind) {
        "transcribe" -> done(api.transcribeStatus(uid))
        "ocr" -> done(api.sourceTaskStatus("/ocrs", uid).status)
        // A link is read by one of two readers (a page, or a video's subtitles); the server knows only one of them.
        "link" -> listOf("/webpages", "/youtube").firstNotNullOfOrNull { path ->
            try { done(api.sourceTaskStatus(path, uid).status) } catch (e: ApiException) { if (e.code == 404) null else throw e }
        }
        else -> null
    }

    private fun done(status: TranscribeStatus): String? = if (status.state == TranscribeStatus.State.DONE) status.text?.trim() else null
}
