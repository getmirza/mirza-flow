package app.getmirza.qalam

import org.json.JSONObject
import java.io.File

/** Pure helpers for turning a recording's transcript into a Markdown file with a good name. */
object TranscriptDoc {
    private const val MAX_TITLE_WORDS = 7
    private const val MAX_TITLE_CHARS = 60
    private val defaultName = Regex("^ضبط \\d{4}-\\d{2}-\\d{2} \\d{2}\\.\\d{2}( \\(\\d+\\))?$")
    private val sentenceEnd = Regex("[.!?؟!۔\\n]")
    private val unsafe = Regex("[\\\\/:*?\"<>|\\u0000-\\u001f]")

    /** True while a recording still carries the name the recorder gave it, i.e. the user never renamed it. */
    fun hasDefaultName(baseName: String) = defaultName.matches(baseName.trim())

    /**
     * A short title from the opening of the text: the first sentence, cut to a few words. It is
     * a plain fallback, so a title is never missing; the user can rename it like any other file.
     */
    fun suggestTitle(transcript: String): String? {
        val firstSentence = transcript.trim().split(sentenceEnd).firstOrNull { it.isNotBlank() }?.trim() ?: return null
        val words = firstSentence.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.isEmpty()) return null
        var title = words.take(MAX_TITLE_WORDS).joinToString(" ")
        if (title.length > MAX_TITLE_CHARS) title = title.take(MAX_TITLE_CHARS).substringBeforeLast(' ').ifBlank { title.take(MAX_TITLE_CHARS) }
        title = title.trim(' ', '،', ',', ':', '؛', ';', '-', '–', '…', '"', '«', '»')
        return safeName(title).ifBlank { null }
    }

    /** A name every file system accepts, without a trailing extension or stray spaces. */
    fun safeName(raw: String) = raw.replace(unsafe, " ").replace(Regex("\\s+"), " ").trim().trim('.')

    /** The spoken text of a file made by [markdown]: without its title line and its recorded-at line. */
    fun body(markdown: String): String {
        val lines = markdown.trim().lines()
        var i = if (lines.firstOrNull()?.startsWith("# ") == true) 1 else 0
        // Only the lines at the top are the file's own; a quoted line the user typed later in the text stays.
        while (i < lines.size && (lines[i].startsWith("> ") || lines[i].isBlank())) i++
        return lines.drop(i).joinToString("\n").trim()
    }

    /**
     * The same file with a new spoken text. The title line and the recorded-at lines at the top
     * stay as they were, so [body] of the result is the new text.
     */
    fun withBody(markdown: String, newBody: String): String {
        val lines = markdown.trim().lines()
        var headerEnd = 0
        while (headerEnd < lines.size) {
            val line = lines[headerEnd]
            val isHeader = (headerEnd == 0 && line.startsWith("# ")) || line.startsWith("> ") || (headerEnd > 0 && line.isBlank())
            if (!isHeader) break
            headerEnd++
        }
        val header = lines.take(headerEnd).joinToString("\n").trim()
        val text = newBody.trim()
        return if (header.isEmpty()) text + "\n" else header + "\n\n" + text + "\n"
    }

    fun markdown(title: String, transcript: String, recordedAt: String, duration: String): String =
        buildString {
            append("# ").append(title).append("\n\n")
            append("> ضبط: ").append(recordedAt)
            if (duration.isNotBlank()) append(" · مدت: ").append(duration)
            append("\n\n").append(transcript.trim()).append('\n')
        }
}

/** Where a recording's transcription stands; saved after every step so it survives a closed app. */
data class TextJob(
    val mediaUrl: String? = null,
    val taskUid: String? = null,
    val attempts: Int = 0,
    val mdUri: String? = null,
    val mdName: String? = null,
    val error: String? = null,
    /** The name the recording had before the title was put on it, so the change can be undone. */
    val renamedFrom: String? = null,
    /** Waiting in the job scheduler (or running): the file shows "در حال آماده شدن". */
    val queued: Boolean = false,
) {
    val done get() = mdUri != null

    fun toJson(): JSONObject = JSONObject().apply {
        mediaUrl?.let { put("media_url", it) }
        taskUid?.let { put("task_uid", it) }
        put("attempts", attempts)
        mdUri?.let { put("md_uri", it) }
        mdName?.let { put("md_name", it) }
        error?.let { put("error", it) }
        renamedFrom?.let { put("renamed_from", it) }
        if (queued) put("queued", true)
    }

    companion object {
        fun fromJson(o: JSONObject) = TextJob(
            mediaUrl = o.optString("media_url").ifEmpty { null },
            taskUid = o.optString("task_uid").ifEmpty { null },
            attempts = o.optInt("attempts", 0),
            mdUri = o.optString("md_uri").ifEmpty { null },
            mdName = o.optString("md_name").ifEmpty { null },
            error = o.optString("error").ifEmpty { null },
            renamedFrom = o.optString("renamed_from").ifEmpty { null },
            queued = o.optBoolean("queued", false),
        )
    }
}

/** One small JSON file per recording, written atomically. */
class TextJobStore(private val dir: File) {
    fun load(id: Long): TextJob = runCatching { TextJob.fromJson(JSONObject(file(id).readText())) }.getOrDefault(TextJob())

    fun save(id: Long, job: TextJob) {
        dir.mkdirs()
        val tmp = File(dir, "$id.json.tmp")
        tmp.writeText(job.toJson().toString())
        if (!tmp.renameTo(file(id))) {
            file(id).delete()
            tmp.renameTo(file(id))
        }
    }

    fun delete(id: Long) {
        file(id).delete()
    }

    /** Recording ids that were started but have no text file yet. */
    fun unfinished(): List<Long> =
        dir.listFiles { f -> f.name.endsWith(".json") }
            ?.mapNotNull { f -> f.nameWithoutExtension.toLongOrNull()?.takeIf { !load(it).done } }
            .orEmpty()

    private fun file(id: Long) = File(dir, "$id.json")
}
