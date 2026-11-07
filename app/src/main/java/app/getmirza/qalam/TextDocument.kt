package app.getmirza.qalam

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/** What the viewer does with a file: Markdown is rendered, the rest is shown as text. */
enum class DocKind { MARKDOWN, TEXT, JSON, SRT, HTML }

object TextDocs {
    /** Larger files are refused: a text view cannot hold them and the user did not mean to edit them. */
    const val MAX_BYTES = 5L * 1024 * 1024

    val pickerMimeTypes = arrayOf("text/markdown", "text/plain", "application/json", "application/x-subrip", "text/html", "text/*")

    fun kindOf(name: String?, mime: String?): DocKind {
        val ext = name?.substringAfterLast('.', "")?.lowercase().orEmpty()
        return when {
            ext in setOf("md", "markdown", "mdown") || mime == "text/markdown" -> DocKind.MARKDOWN
            ext == "json" || mime == "application/json" -> DocKind.JSON
            ext == "srt" || mime == "application/x-subrip" -> DocKind.SRT
            ext in setOf("html", "htm") || mime == "text/html" -> DocKind.HTML
            else -> DocKind.TEXT
        }
    }

    /** Indented JSON for reading, or null when [raw] is not valid JSON (the file is then shown as is). */
    fun prettyJson(raw: String): String? = try {
        when (val value = JSONTokener(raw).nextValue()) {
            is JSONObject -> value.toString(2)
            is JSONArray -> value.toString(2)
            else -> null
        }
    } catch (e: Exception) {
        null
    }

    /** Name for a copy when the original cannot be written back. */
    fun saveAsName(name: String?, kind: DocKind): String {
        val base = name?.substringBeforeLast('.')?.ifBlank { null } ?: tr("میرزا قلم", "Mirza Qalam")
        val ext = when (kind) {
            DocKind.MARKDOWN -> "md"
            DocKind.JSON -> "json"
            DocKind.SRT -> "srt"
            DocKind.HTML -> "html"
            DocKind.TEXT -> "txt"
        }
        return "$base.$ext"
    }
}
