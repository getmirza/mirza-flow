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

    /** The first line of the summary block; the summary is a quote under the recorded-at line. */
    const val SUMMARY_LABEL = "> **خلاصه**"

    /** A line of the file's own header: the title, the recorded-at quote, the summary quote, or a blank between them. */
    private fun isHeaderLine(line: String, index: Int) =
        (index == 0 && line.startsWith("# ")) || line.startsWith("> ") || line == ">" || (index > 0 && line.isBlank())

    private fun headerEnd(lines: List<String>): Int {
        var end = 0
        while (end < lines.size && isHeaderLine(lines[end], end)) end++
        return end
    }

    /** The spoken text of a file made by [markdown]: without its title line, recorded-at line, summary and outputs. */
    fun body(markdown: String): String {
        // Only the lines at the top are the file's own; a quoted line the user typed later in the text stays.
        val lines = markdown.trim().lines()
        val start = headerEnd(lines)
        return lines.subList(start, outputsStart(lines, start)).joinToString("\n").trim()
    }

    /**
     * The same file with a new spoken text. The title line, the recorded-at line and the summary at the top
     * stay as they were, so [body] of the result is the new text.
     */
    fun withBody(markdown: String, newBody: String): String {
        val lines = markdown.trim().lines()
        val end = headerEnd(lines)
        val header = lines.take(end).joinToString("\n").trim()
        // The outputs (minutes, booklet, …) under the text stay as they are.
        val tail = lines.drop(outputsStart(lines, end)).joinToString("\n").trim()
        val text = newBody.trim() + if (tail.isEmpty()) "" else "\n\n" + tail
        return if (header.isEmpty()) text + "\n" else header + "\n\n" + text + "\n"
    }

    /** The same file under a new title line. */
    fun withTitle(markdown: String, title: String): String {
        val lines = markdown.trim().lines()
        val rest = if (lines.firstOrNull()?.startsWith("# ") == true) lines.drop(1) else listOf("") + lines
        return (listOf("# $title") + rest).joinToString("\n").trimEnd() + "\n"
    }

    /** The summary saved in the file (Markdown, without the quote marks), or null when it has none. */
    fun summary(markdown: String): String? {
        val lines = markdown.trim().lines()
        val header = lines.take(headerEnd(lines))
        val start = header.indexOf(SUMMARY_LABEL).takeIf { it >= 0 } ?: return null
        return header.drop(start + 1)
            .takeWhile { it.startsWith("> ") || it == ">" }
            .joinToString("\n") { it.removePrefix(">").removePrefix(" ") }
            .trim()
            .ifEmpty { null }
    }

    /**
     * The same file with [summary] as a quote under the recorded-at line, replacing an older one. A quote keeps it
     * out of [body] (the spoken text the page shows and the editor changes), and other Markdown apps show it apart.
     */
    fun withSummary(markdown: String, summary: String): String {
        val lines = markdown.trim().lines()
        val end = headerEnd(lines)
        val header = lines.take(end)
        val old = header.indexOf(SUMMARY_LABEL)
        // The header without an older summary block (the label and the quote lines after it).
        val kept = if (old < 0) header else {
            val after = header.drop(old + 1)
            val quoteLength = after.takeWhile { it.startsWith("> ") || it == ">" }.size
            header.take(old) + after.drop(quoteLength)
        }
        val quote = listOf(SUMMARY_LABEL) + summary.trim().lines().map { if (it.isBlank()) ">" else "> $it" }
        val newHeader = kept.joinToString("\n").trim() + "\n\n" + quote.joinToString("\n")
        val text = lines.drop(end).joinToString("\n").trim()
        return newHeader + "\n\n" + text + "\n"
    }

    /** The same file without its summary (the user deleted it on the summary's page). */
    fun withoutSummary(markdown: String): String {
        val lines = markdown.trim().lines()
        val end = headerEnd(lines)
        val header = lines.take(end)
        val old = header.indexOf(SUMMARY_LABEL).takeIf { it >= 0 } ?: return markdown
        val after = header.drop(old + 1)
        val quoteLength = after.takeWhile { it.startsWith("> ") || it == ">" }.size
        val kept = header.take(old) + after.drop(quoteLength)
        return kept.joinToString("\n").trim() + "\n\n" + lines.drop(end).joinToString("\n").trim() + "\n"
    }

    // ---- Outputs: minutes, booklet, translations (plan §5.6) ----------------------------------------------------
    //
    // Each output is a part of its own under the spoken text: a hidden marker line that names it, its heading, then
    // its Markdown. Other Markdown apps show the heading and the text and hide the marker; [body] stops at the
    // first marker, so the page, the editor and the summary never see the outputs as spoken text.

    private const val OUTPUT_MARK = "<!-- mirza:output "
    private const val OUTPUT_MARK_END = " -->"

    /** One output saved in a text file. [key] says what it is ("minutes", "translate-en"), [label] its heading. */
    data class Output(val key: String, val label: String, val markdown: String)

    private fun outputKey(line: String): String? =
        line.trim().takeIf { it.startsWith(OUTPUT_MARK) && it.endsWith(OUTPUT_MARK_END) }
            ?.removePrefix(OUTPUT_MARK)?.removeSuffix(OUTPUT_MARK_END)?.trim()?.ifEmpty { null }

    private fun outputsStart(lines: List<String>, from: Int): Int {
        for (i in from until lines.size) if (outputKey(lines[i]) != null) return i
        return lines.size
    }

    /** The outputs saved in the file, in their order. */
    fun outputs(markdown: String): List<Output> {
        val lines = markdown.trim().lines()
        val found = ArrayList<Output>()
        var i = outputsStart(lines, headerEnd(lines))
        while (i < lines.size) {
            val key = outputKey(lines[i]) ?: break
            val end = outputsStart(lines, i + 1)
            var part = lines.subList(i + 1, end).dropWhile { it.isBlank() }
            val heading = part.firstOrNull()?.takeIf { it.startsWith("## ") }
            if (heading != null) part = part.drop(1)
            found += Output(key, heading?.removePrefix("## ")?.trim() ?: key, part.joinToString("\n").trim())
            i = end
        }
        return found
    }

    /** The same file with output [key] set to [content]: an older one is replaced where it was, a new one goes last. */
    fun withOutput(markdown: String, key: String, label: String, content: String): String {
        val kept = outputs(markdown)
        val fresh = Output(key, label, content.trim())
        val all = if (kept.any { it.key == key }) kept.map { if (it.key == key) fresh else it } else kept + fresh
        return withOutputs(markdown, all)
    }

    /** The same file without output [key]. */
    fun withoutOutput(markdown: String, key: String): String = withOutputs(markdown, outputs(markdown).filterNot { it.key == key })

    private fun withOutputs(markdown: String, outputs: List<Output>): String {
        val lines = markdown.trim().lines()
        val top = lines.take(outputsStart(lines, headerEnd(lines))).joinToString("\n").trimEnd()
        if (outputs.isEmpty()) return top + "\n"
        val parts = outputs.joinToString("\n\n") { "$OUTPUT_MARK${it.key}$OUTPUT_MARK_END\n## ${it.label}\n\n${it.markdown}" }
        return top + "\n\n" + parts + "\n"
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
    /** The text is ready; the title from the server and the summary are still to come (step 2b). */
    val extrasPending: Boolean = false,
    /**
     * The recording's attempt id (owner, 13 Nov): its live text and its file transcription are one attempt,
     * charged once. Made when the live text starts and kept here, so retries and a restarted app send the same id.
     * Null for older recordings and shared files: they are charged as before.
     */
    val attemptId: String? = null,
    /** The text there was written on the phone, with no internet or no account ([PhoneText]); the server has not seen it. */
    val onPhone: Boolean = false,
    /**
     * «دوباره با مدل آنلاین»: the server writes the text again. The phone's text stays (the job is still [done])
     * until the server's replaces it.
     */
    val redo: Boolean = false,
    /**
     * The phone tried this text and could not write it (the model failed or went away, or it heard no words), for a
     * signed-in user: the text waits for the server and the phone is not asked again ([PhoneText.usesPhone]).
     */
    val phoneGaveUp: Boolean = false,
    /** The scheduler's job for this text is the kind that needs no internet ([PhoneText.queue] keeps the two apart). */
    val forPhone: Boolean = false,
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
        if (extrasPending) put("extras_pending", true)
        attemptId?.let { put("attempt_id", it) }
        if (onPhone) put("on_phone", true)
        if (redo) put("redo", true)
        if (phoneGaveUp) put("phone_gave_up", true)
        if (forPhone) put("for_phone", true)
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
            extrasPending = o.optBoolean("extras_pending", false),
            attemptId = o.optString("attempt_id").ifEmpty { null },
            onPhone = o.optBoolean("on_phone", false),
            redo = o.optBoolean("redo", false),
            phoneGaveUp = o.optBoolean("phone_gave_up", false),
            forPhone = o.optBoolean("for_phone", false),
        )
    }
}

/** One small JSON file per recording, written atomically. */
class TextJobStore(private val dir: File) {
    fun load(id: Long): TextJob = runCatching { TextJob.fromJson(JSONObject(file(id).readText())) }.getOrDefault(TextJob())

    /**
     * Writes the job. Once a recording has an attempt id it keeps it until the job is deleted: a writer that read the
     * job before the id was made (the scheduler, a sign-in catch-up) cannot drop it.
     */
    @Synchronized
    fun save(id: Long, job: TextJob) {
        val kept = if (job.attemptId == null) load(id).attemptId?.let { job.copy(attemptId = it) } ?: job else job
        write(id, kept)
    }

    private fun write(id: Long, job: TextJob) {
        dir.mkdirs()
        val tmp = File(dir, "$id.json.tmp")
        tmp.writeText(job.toJson().toString())
        if (!tmp.renameTo(file(id))) {
            file(id).delete()
            tmp.renameTo(file(id))
        }
    }

    /** The attempt id of recording [id]: made once by [newId], then always the same (saved with its job). */
    @Synchronized
    fun attempt(id: Long, newId: () -> String = { java.util.UUID.randomUUID().toString() }): String {
        val job = load(id)
        job.attemptId?.let { return it }
        return newId().also { write(id, job.copy(attemptId = it)) }
    }

    @Synchronized
    fun delete(id: Long) {
        file(id).delete()
        linksFile(id).delete()
        phoneFile(id).delete()
    }

    /** What the phone has written of recording [id] so far ([PhoneText.Progress]). */
    fun phoneFile(id: Long) = File(dir, "$id.phone")

    /**
     * The live links of recording [id]: link id and where in the recording its audio begins. Its own file, added to
     * line by line, so a writer of the job cannot drop it and it survives the app being killed mid-meeting.
     */
    @Synchronized
    fun addLink(id: Long, linkId: String, startMs: Long) {
        dir.mkdirs()
        linksFile(id).appendText("$linkId $startMs\n")
    }

    fun links(id: Long): List<Pair<String, Long>> =
        runCatching { linksFile(id).readLines() }.getOrDefault(emptyList()).mapNotNull { line ->
            val start = line.substringAfter(' ', "").toLongOrNull() ?: return@mapNotNull null
            line.substringBefore(' ') to start
        }

    /** The recording changed, or its composed text was no good: the next task transcribes the whole file. */
    @Synchronized
    fun forgetLinks(id: Long) {
        linksFile(id).delete()
    }

    private fun linksFile(id: Long) = File(dir, "$id.links")

    /** Recording ids whose work is not finished: no text file yet, the title and summary still to come, or the online text asked for again. */
    fun unfinished(): List<Long> =
        dir.listFiles { f -> f.name.endsWith(".json") }
            ?.mapNotNull { f -> f.nameWithoutExtension.toLongOrNull()?.takeIf { load(it).let { j -> !j.done || j.extrasPending || j.redo } } }
            .orEmpty()

    private fun file(id: Long) = File(dir, "$id.json")
}
