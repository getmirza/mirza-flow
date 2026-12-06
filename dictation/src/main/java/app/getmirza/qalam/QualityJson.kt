package app.getmirza.qalam

import org.json.JSONArray
import org.json.JSONObject

/**
 * One summary (a typing period or a voice turn). Holds counters, flags and enum-like labels only: no text field exists.
 */
data class QualitySummary(
    val kind: String,
    val id: String,
    val keyboard: String,
    val appVersion: String,
    val windowMs: Long,
    val counts: Map<String, Long> = emptyMap(),
    val flags: Map<String, Boolean> = emptyMap(),
    val turn: String? = null,
    val stages: List<String> = emptyList(),
    val changePctBucket: String? = null,
)

/** Schema v1 wire format. The allow-list below is the only set of keys the serialiser ever writes. */
object QualityJson {
    const val SCHEMA = 1

    val TYPING_COUNTS = listOf(
        "typed_chars", "deleted_chars", "active_ms", "long_pauses", "swipe_chars", "paste_chars", "voice_chars",
        "rewrites", "rewrites_same_word", "swipe_attempts", "swipe_inserted", "swipe_accepted", "swipe_corrected",
        "swipe_deleted", "swipe_unknown",
    )
    val TYPING_FLAGS = listOf("swipe_supported", "rewrites_same_word_known")
    val VOICE_STAGES = listOf(
        "start", "result", "edit_enter", "back_to_typing", "insert", "insert_edited", "cancel", "end_unknown",
    )
    val CHANGE_BUCKETS = listOf("0", "1-10", "11-30", "31-60", "61-100")
    private val VOICE_COUNTS = listOf("result_ms")

    val ALLOWED_KEYS: Set<String> = setOf(
        "schema", "id", "kind", "platform", "keyboard", "app_version", "window_ms",
        "turn", "stages", "change_pct_bucket",
    ) + TYPING_COUNTS + TYPING_FLAGS + VOICE_COUNTS

    private val UUID_RE = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
    /** App versions only, e.g. 1.0.37 or 1.0.37-alpha80: a word in this slot would be a text leak. */
    private val VERSION_RE = Regex("[0-9]{1,3}(\\.[0-9]{1,3}){1,3}(-[a-z]{2,8}[0-9]{1,4})?")

    /** The item as JSON, or null when any value is not in its allowed form (fail closed: the item is not sent). */
    fun serialise(s: QualitySummary): String? {
        if (!UUID_RE.matches(s.id) || !VERSION_RE.matches(s.appVersion)) return null
        if (s.keyboard != QualityConfig.KEYBOARD_FULL && s.keyboard != QualityConfig.KEYBOARD_VOICE) return null
        val o = JSONObject()
        o.put("schema", SCHEMA)
        o.put("id", s.id)
        o.put("platform", "android")
        o.put("keyboard", s.keyboard)
        o.put("app_version", s.appVersion)
        o.put("window_ms", s.windowMs.coerceAtLeast(0))
        when (s.kind) {
            "typing" -> {
                o.put("kind", "typing")
                s.counts.forEach { (k, v) -> if (k in TYPING_COUNTS) o.put(k, v.coerceAtLeast(0)) }
                s.flags.forEach { (k, v) -> if (k in TYPING_FLAGS) o.put(k, v) }
            }
            "voice" -> {
                val turn = s.turn ?: return null
                if (!UUID_RE.matches(turn)) return null
                if (s.stages.any { it !in VOICE_STAGES }) return null
                val bucket = s.changePctBucket
                if (bucket != null && bucket !in CHANGE_BUCKETS) return null
                o.put("kind", "voice")
                o.put("turn", turn)
                o.put("stages", JSONArray(s.stages))
                s.counts.forEach { (k, v) -> if (k in VOICE_COUNTS) o.put(k, v.coerceAtLeast(0)) }
                bucket?.let { o.put("change_pct_bucket", it) }
            }
            else -> return null
        }
        return o.toString()
    }
}
