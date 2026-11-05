package app.getmirza.qalam

import org.json.JSONArray
import org.json.JSONObject

/** One past dictation cleanup from `GET /dictation/history`. */
data class DictationItem(
    val uid: String,
    val text: String,
    val rawText: String,
    val createdAt: String,
    val audioUrl: String? = null,
    val durationSeconds: Float? = null,
    val type: String = "dictation",
    val title: String = tr("پاک‌نویس صوتی", "Voice dictation"),
)

/** Accepts either a bare array or an object wrapping it under `items`/`results`/`data`; skips blank entries. */
fun parseHistory(raw: String): List<DictationItem> {
    val trimmed = raw.trim()
    val array: JSONArray = if (trimmed.startsWith("[")) {
        JSONArray(trimmed)
    } else {
        val obj = JSONObject(trimmed)
        obj.optJSONArray("items") ?: obj.optJSONArray("results") ?: obj.optJSONArray("data") ?: JSONArray()
    }
    return (0 until array.length()).mapNotNull { i ->
        val o = array.optJSONObject(i) ?: return@mapNotNull null
        val text = o.optString("text")
        if (text.isBlank()) return@mapNotNull null
        val audioUrl = o.optString("audio_url").ifEmpty { null }
        val duration = if (o.has("duration_seconds") && !o.isNull("duration_seconds")) o.optDouble("duration_seconds").toFloat() else null
        val type = o.optString("type").ifEmpty { "dictation" }
        val title = o.optString("title").ifEmpty { tr("پاک‌نویس صوتی", "Voice dictation") }
        DictationItem(
            uid = o.optString("uid"),
            text = text,
            rawText = o.optString("raw_text"),
            createdAt = o.optString("created_at"),
            audioUrl = audioUrl,
            durationSeconds = duration,
            type = type,
            title = title,
        )
    }
}

/** "2026-10-08T12:34:56.789Z" → "2026-10-08 12:34". */
fun formatTimestamp(iso: String): String =
    if (iso.length >= 16) iso.substring(0, 16).replace('T', ' ') else iso

/** Words in [text] and minutes saved versus typing at ~40 words per minute. */
fun dictationStats(text: String): Pair<Int, Int> {
    val words = text.trim().split(Regex("\\s+")).count { it.isNotEmpty() }
    return words to Math.round(words / 40.0).toInt()
}
