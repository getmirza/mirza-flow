package app.getmirza.library

import app.getmirza.qalam.Dates
import app.getmirza.qalam.tr
import org.json.JSONArray
import org.json.JSONObject

/** Where a file's text stands, as the account reports it. */
enum class TextState { READY, PENDING, FAILED, EMPTY }

/**
 * One sentence of a text. [startMs] is null when the text has no times (a scanned page, a link, a typed note);
 * [speaker] is null when nobody is named (one voice, or not a recording).
 */
data class TextSegment(val startMs: Long?, val speaker: String?, val text: String)

/** A file's text as the page shows it. [segments] is never empty when the state is READY. */
class SourceText(
    val state: TextState,
    val language: String?,
    val segments: List<TextSegment>,
    /** A short plain reason when the state is FAILED (never the user's own words). */
    val reason: String? = null,
) {
    /** The whole text, one paragraph per segment: what «کپی» and «اشتراک» hand over. */
    val plain: String get() = segments.joinToString("\n") { it.text }

    /** [plain], with a «who  when» line at each change of voice: what a summary or the minutes are made from. */
    val spoken: String get() {
        val order = speakers
        if (order.size < 2) return plain
        var last: String? = null
        return segments.joinToString("\n") { s ->
            val who = s.speaker?.takeIf { it != last } ?: return@joinToString s.text
            last = who
            TextLogic.speakerName(who, order) + s.startMs?.let { "  ${TextLogic.clock(it)}" }.orEmpty() + ":\n" + s.text
        }
    }

    /** True when at least one sentence has a time, so tapping a sentence can play from there. */
    val timed: Boolean get() = segments.any { it.startMs != null }

    /** The distinct speakers in the order they first speak. */
    val speakers: List<String> get() = segments.mapNotNull { it.speaker }.distinct()
}

/** What asking the account for a file's text came to. */
sealed interface TextOutcome {
    class Found(val text: SourceText, val fromCopy: Boolean = false) : TextOutcome

    /** The account has the file but its text is not ready (being made, or it failed). */
    class NotReady(val state: TextState, val reason: String? = null) : TextOutcome

    /** The account has the file but no text for it (nothing was ever read from it). */
    object NoText : TextOutcome

    /** The account has no such file (it was removed). */
    object Missing : TextOutcome

    /** The text could not be asked for now: no connection, or the account did not answer. */
    object Unreachable : TextOutcome

    /** Signed out: the account cannot be asked. */
    object SignedOut : TextOutcome
}

/** Reads the account's answer for `GET /library/sources/{id}/text` (one page). Tolerant of missing fields; never throws. */
object TextParser {
    /** One page of the answer. [next] is the offset of the next page, or null on the last one. */
    class Page(
        val state: TextState,
        val language: String?,
        val reason: String?,
        val segments: List<TextSegment>,
        /** Plain text of this page, when the account answers in text mode (a scan, a link, a typed note). */
        val text: String?,
        val next: Int?,
    )

    fun parsePage(raw: String): Page? {
        val o = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        val names = speakerNames(o.optJSONArray("speakers"))
        val segments = runCatching { segments(o.optJSONArray("segments"), names) }.getOrDefault(emptyList())
        return Page(
            state = state(o.str("text_state") ?: o.str("state")),
            language = o.str("language"),
            reason = o.str("failure_reason") ?: o.str("reason"),
            segments = segments,
            text = o.str("text"),
            next = if (o.isNull("next_offset") || !o.has("next_offset")) null else o.optInt("next_offset"),
        )
    }

    /** Joins the pages of one text into what the page shows. A text in text mode is joined first, then split into paragraphs. */
    fun assemble(pages: List<Page>): SourceText? {
        val first = pages.firstOrNull() ?: return null
        val segments = pages.flatMap { it.segments }.ifEmpty {
            // Text mode: pages are cut by characters, so join them before splitting into paragraphs.
            TextLogic.fromPlain(pages.joinToString("") { it.text.orEmpty() })
        }
        val state = if (first.state == TextState.READY && segments.isEmpty()) TextState.EMPTY else first.state
        return SourceText(state, first.language, segments, first.reason)
    }

    /** Parses a whole answer that came in one page (and for the copy kept on the phone). */
    fun parse(raw: String): SourceText? = parsePage(raw)?.let { assemble(listOf(it)) }

    private fun speakerNames(array: JSONArray?): Map<Int, String> {
        if (array == null) return emptyMap()
        return (0 until array.length()).mapNotNull { i ->
            val s = array.optJSONObject(i) ?: return@mapNotNull null
            if (s.isNull("id")) return@mapNotNull null
            s.optInt("id") to (s.str("label") ?: tr("گوینده ${s.optInt("id")}", "Speaker ${s.optInt("id")}"))
        }.toMap()
    }

    private fun segments(array: JSONArray?, names: Map<Int, String>): List<TextSegment> {
        if (array == null) return emptyList()
        return (0 until array.length()).mapNotNull { i ->
            val s = array.optJSONObject(i) ?: return@mapNotNull null
            val text = s.str("text")?.trim().orEmpty()
            if (text.isEmpty()) return@mapNotNull null
            val seconds = when {
                s.has("start_ms") && !s.isNull("start_ms") -> s.optLong("start_ms") / 1000.0
                s.has("start") && !s.isNull("start") -> s.optDouble("start")
                else -> null
            }
            val who = if (s.has("speaker") && !s.isNull("speaker")) s.optInt("speaker") else null
            TextSegment(
                startMs = seconds?.takeIf { it >= 0 }?.let { (it * 1000).toLong() },
                speaker = who?.let { names[it] ?: tr("گوینده $it", "Speaker $it") },
                text = text,
            )
        }
    }

    private fun state(word: String?): TextState = when (word) {
        null, "ready", "text_ready" -> TextState.READY
        "pending", "text_pending", "uploading" -> TextState.PENDING
        "failed" -> TextState.FAILED
        "missing" -> TextState.EMPTY
        else -> when {
            word.contains("fail") || word.contains("error") -> TextState.FAILED
            word.contains("pend") || word.contains("process") || word.contains("queue") -> TextState.PENDING
            word.contains("miss") || word.contains("empty") -> TextState.EMPTY
            else -> TextState.READY
        }
    }

    /** `optString` turns a JSON null into the word "null"; this does not. */
    private fun JSONObject.str(key: String): String? = if (isNull(key)) null else optString(key).takeIf { it.isNotBlank() }
}

/** The small rules of the file page. Pure, so the unit tests cover them. */
object TextLogic {
    /** The sentence being spoken at [positionMs]: the last one that started by then; -1 before the first or when untimed. */
    fun activeIndex(segments: List<TextSegment>, positionMs: Long): Int {
        var found = -1
        for (i in segments.indices) {
            val at = segments[i].startMs ?: continue
            if (at <= positionMs) found = i else break
        }
        return found
    }

    /** Paragraphs of a plain text (no times, no speakers): a blank line or a line end starts a new one. */
    fun fromPlain(text: String): List<TextSegment> =
        text.split(Regex("\\r?\\n+")).map { it.trim() }.filter { it.isNotEmpty() }.map { TextSegment(null, null, it) }

    /**
     * The paragraphs of a document back as one Markdown text. [fromPlain] dropped the empty lines, so: rows of a
     * table and items of a list stay on neighbouring lines, everything else is a paragraph of its own. Every row of
     * a table gets as many cells as its widest one, because a reader drops the cells the first row does not have
     * (text read from a page often has a short first row).
     */
    fun markdown(segments: List<TextSegment>): String {
        val list = Regex("^(?:[-*+]|[0-9]+[.)]) .*")
        val blocks = ArrayList<ArrayList<String>>()
        var lastKind = 0
        segments.forEach { s ->
            val kind = when { s.text.startsWith("|") -> 1; list.matches(s.text) -> 2; else -> 0 }
            if (kind != 0 && kind == lastKind) blocks.last() += s.text else blocks += arrayListOf(s.text)
            lastKind = kind
        }
        return blocks.joinToString("\n\n") { block ->
            when {
                !block[0].startsWith("|") -> block.joinToString("\n")
                // Lines with bars but no rule row are not a table: one line each.
                block.none(::isRule) -> block.joinToString("\n\n")
                else -> evenTable(block).joinToString("\n")
            }
        }
    }

    private fun isRule(row: String) = row.removePrefix("|").removeSuffix("|").split("|").all { it.trim().matches(Regex(":?-+:?")) }

    private fun evenTable(rows: List<String>): List<String> {
        val cells = rows.map { it.removePrefix("|").removeSuffix("|").split(Regex("(?<!\\\\)\\|")) }
        val widest = cells.maxOf { it.size }
        return cells.map { row ->
            val rule = row.all { it.trim().matches(Regex(":?-+:?")) }
            "|" + (row + List(widest - row.size) { if (rule) "---" else " " }).joinToString("|") + "|"
        }
    }

    /** "16:20" (or "1:05:00" from an hour on): the recording clock, as everywhere in the app. */
    fun clock(ms: Long): String = Dates.clock(ms.coerceAtLeast(0))

    /**
     * The name shown for a speaker. The account may name them "S1", "speaker_0", "0" or a real name; a generic label
     * becomes «گوینده ۱» (by order of appearance, so the first voice is always 1), a real name stays as it is.
     */
    fun speakerName(raw: String, order: List<String>): String {
        val generic = Regex("^(?:speaker[ _-]?|spk[ _-]?|s)?\\d+$", RegexOption.IGNORE_CASE).matches(raw.trim())
        if (!generic) return raw.trim()
        val n = order.indexOf(raw).let { if (it < 0) order.size else it } + 1
        return tr("گوینده ${Dates.persianDigits(n.toString())}", "Speaker $n")
    }

    /**
     * True when a sentence should print its speaker's name: the first one, and each change of voice. With one voice
     * only ([multiple] false) nobody is named: it would repeat on every line and say nothing.
     */
    fun showsSpeaker(segments: List<TextSegment>, index: Int, multiple: Boolean): Boolean {
        if (!multiple) return false
        val s = segments[index].speaker ?: return false
        return index == 0 || segments[index - 1].speaker != s
    }
}

/** The copy of a text kept on the phone: the assembled text, in the app's own small format (not the account's). */
object TextCopy {
    fun toJson(text: SourceText): String {
        val array = JSONArray()
        text.segments.forEach { s ->
            array.put(JSONObject().put("x", s.text).apply {
                s.startMs?.let { put("t", it) }
                s.speaker?.let { put("s", it) }
            })
        }
        return JSONObject().put("v", 1).put("language", text.language ?: JSONObject.NULL).put("segments", array).toString()
    }

    fun fromJson(raw: String): SourceText? {
        val o = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        val array = o.optJSONArray("segments") ?: return null
        val segments = (0 until array.length()).mapNotNull { i ->
            val s = array.optJSONObject(i) ?: return@mapNotNull null
            val x = s.optString("x").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            TextSegment(if (s.has("t")) s.optLong("t") else null, if (s.has("s")) s.optString("s") else null, x)
        }
        if (segments.isEmpty()) return null
        return SourceText(TextState.READY, if (o.isNull("language")) null else o.optString("language").ifBlank { null }, segments)
    }
}
