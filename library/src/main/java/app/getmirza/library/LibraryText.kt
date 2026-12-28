package app.getmirza.library

import android.content.Context
import app.getmirza.qalam.ApiException
import app.getmirza.qalam.MirzaApi
import app.getmirza.qalam.Monitoring
import java.io.File
import java.io.IOException

/**
 * Reads a file's text from the account (`GET /library/sources/{id}/text`, page after page) and keeps a copy in the app,
 * so a file already read opens without the internet. A copy is only kept for a finished text; the account is asked
 * again whenever it can be (the text may have been made again), and the copy answers when it cannot. Blocks: call it
 * off the main thread.
 */
class LibraryText(
    context: Context,
    private val api: MirzaApi,
    private val trace: String? = null,
    /** False: only what the account says now, and no copy is written (the search index keeps the words itself). */
    private val keep: Boolean = true,
) {
    private val dir = File(context.applicationContext.filesDir, "library-texts")

    fun read(serverId: String): TextOutcome {
        val copy = File(dir, "${safe(serverId)}.json")
        if (!api.auth.isSignedIn) return copyOr(copy, TextOutcome.SignedOut)
        return try {
            val pages = ArrayList<TextParser.Page>()
            var offset = 0
            while (true) {
                val raw = api.libraryCall("GET", "/sources/$serverId/text" + if (offset > 0) "?offset=$offset" else "", traceId = trace)
                val page = TextParser.parsePage(raw) ?: return copyOr(copy, TextOutcome.Unreachable)
                pages += page
                if (page.state != TextState.READY) break
                offset = page.next ?: break
                if (pages.size >= MAX_PAGES) { Monitoring.event("library_text_truncated", mapOf("pages" to pages.size)); break }
            }
            val text = TextParser.assemble(pages) ?: return copyOr(copy, TextOutcome.Unreachable)
            when (text.state) {
                TextState.READY -> {
                    if (keep) runCatching { dir.mkdirs(); copy.writeText(TextCopy.toJson(text)) }
                    TextOutcome.Found(text)
                }
                TextState.EMPTY -> TextOutcome.NoText
                else -> TextOutcome.NotReady(text.state, text.reason)
            }
        } catch (e: ApiException) {
            when (e.code) {
                // Gone for good: the file left the library, a kept copy is of something the account no longer has.
                404, 410 -> { runCatching { copy.delete() }; TextOutcome.Missing }
                else -> copyOr(copy, TextOutcome.Unreachable)
            }
        } catch (e: IOException) {
            copyOr(copy, TextOutcome.Unreachable)
        }
    }

    /** Forgets the kept copy of a file (when it left the library for good). */
    fun forget(serverId: String) {
        runCatching { File(dir, "${safe(serverId)}.json").delete() }
    }

    private fun copyOr(copy: File, otherwise: TextOutcome): TextOutcome {
        if (!keep) return otherwise
        val text = runCatching { copy.takeIf { it.isFile }?.readText() }.getOrNull()?.let(TextCopy::fromJson)
        if (text != null) {
            Monitoring.event("library_text_from_copy", emptyMap())
            return TextOutcome.Found(text, fromCopy = true)
        }
        return otherwise
    }

    private fun safe(id: String) = id.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.ifEmpty { "x" }

    private companion object {
        /** 30 pages of 200 sentences or 20,000 characters: far more than a long meeting. */
        const val MAX_PAGES = 30
    }
}
