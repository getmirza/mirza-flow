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
    val actions: List<QualityAction> = emptyList(),
    val workMs: Long = 0,
    val events: List<String> = emptyList(),
    // The detailed trace (kind "keytrace", schema 2); empty for every other kind.
    val anon: String? = null,
    val lang: String? = null,
    val field: String? = null,
    val keys: List<KeyStat> = emptyList(),
    val episodes: List<Episode> = emptyList(),
    // Context of the detailed trace (docs/KEYBOARD_TRACE_V2_2026-12.md, sections h and i); null for every other kind.
    val host: TraceHost? = null,
    val env: TraceEnv? = null,
    val ui: UiTrace? = null,
)

/** Schema v1 wire format. The allow-list below is the only set of keys the serialiser ever writes. */
data class QualitySession(val id: String, val language: String, val context: String, val device: String, val os: Int,
    val model: String = "unknown", @Volatile var network: String = "unknown")

object QualityJson {
    private val MODEL = Regex("[A-Za-z0-9 ._+-]{1,40}")
    private val PRIVATE_MODEL = Regex("[0-9]{7}|[0-9]+[.][0-9]+[.][0-9]+[.][0-9]+")
    fun cleanModel(value: String) = value.trim().takeIf {
        MODEL.matches(it) && it.any(Char::isLetter) && !PRIVATE_MODEL.containsMatchIn(it)
    } ?: "unknown"
    private val MODES = setOf("manual", "swipe", "suggest", "voice", "auto", "paste", "other")
    private val EDITS = setOf("delete", "delete_word", "rewrite", "auto_apply", "auto_undo", "swipe_fix", "suggest_pick", "switch")

    val PRODUCT_COUNTS = listOf("suggest_shown", "suggest_missing", "auto_applied", "auto_reversed",
        "swipe_retry", "swipe_manual", "voice_manual", "voice_retry", "delete_bursts", "swipe_ms",
        "swipe_timed", "send_failures", "dropped")

    const val SCHEMA = 1

    /** The detailed trace is schema 2 (key identity, touch offsets, correction episodes); the rest stays 1. */
    const val SCHEMA_KEYTRACE = 2

    /**
     * Why a delete run began (what was done last) and slips fixed at once. Counts only. Written only when above zero,
     * so a summary without them stays what schema 1 had, and the server reads a missing one as 0.
     */
    val TYPING_CAUSE_COUNTS = listOf(
        "del_after_letter", "del_after_space", "del_after_swipe", "del_after_suggest", "del_after_voice",
        "del_after_paste", "del_after_other", "quick_fixes", "suggest_picked",
    ) + listOf("swipe", "auto", "typed").flatMap { origin ->
        listOf("same", "own", "first", "second", "later", "affix", "none").map { "redo_${origin}_$it" }
    }

    val TYPING_COUNTS = listOf(
        "typed_chars", "deleted_chars", "active_ms", "long_pauses", "swipe_chars", "paste_chars", "voice_chars",
        "rewrites", "rewrites_same_word", "swipe_attempts", "swipe_inserted", "swipe_accepted", "swipe_corrected",
        "swipe_deleted", "swipe_unknown",
    ) + TYPING_CAUSE_COUNTS + PRODUCT_COUNTS
    val TYPING_FLAGS = listOf("swipe_supported", "rewrites_same_word_known")
    val VOICE_STAGES = listOf(
        "start", "result", "edit_enter", "back_to_typing", "insert", "insert_edited", "cancel", "end_unknown", "failed",
    )
    val CHANGE_BUCKETS = listOf("0", "1-10", "11-30", "31-60", "61-100")
    private val VOICE_COUNTS = listOf("result_ms")

    val KEYTRACE_COUNTS = listOf(
        "taps", "backspaces", "bs_bursts", "bs_burst_max", "missed_suspects", "slow_keys", "slow_max_ms",
        "suggest_accepted", "suggest_rejected", "voice_inserts", "episodes_total", "episodes_dropped", "extra_keys",
    )
    val TRACE_LANGS = listOf("fa", "en", "ar", "other")
    val TRACE_FIELDS = listOf("text", "message", "web")
    val KEY_NAMES = setOf("space", "backspace", "enter", "tab", "shift", "mic", "other")
    val EPISODE_TYPES = listOf("substitution", "transposition", "omission", "extra", "same", "removed", "other", "unknown")

    /** A whole detailed item may not be longer than this many bytes (UTF-8); a longer one is not sent. */
    const val KEYTRACE_MAX_BYTES = 12288

    val ALLOWED_KEYS: Set<String> = setOf(
        "schema", "id", "kind", "platform", "keyboard", "app_version", "window_ms",
        "turn", "stages", "change_pct_bucket", "events", "anon", "lang", "field", "keys", "episodes", "host", "env", "ui",
    ) + TYPING_COUNTS + TYPING_FLAGS + VOICE_COUNTS + KEYTRACE_COUNTS

    /** A trace event: class letter + gap digit (0-5), and a size digit (1-4) for the sized classes. */
    private val TRACE_EVENT_RE = Regex("[LSBCK][0-5]|[TWXVDP][0-5][1-4]")
    private val UUID_RE = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
    /**
     * App versions only, e.g. 1.0.37, 1.0.37-alpha80 or 1.0.37-alpha80-lmtest: at most two short suffixes of lowercase
     * letters and digits. A word in this slot would be a text leak, so a suffix is bounded and never starts with a letter.
     */
    private val VERSION_RE = Regex("[0-9]{1,3}(\\.[0-9]{1,3}){1,3}(-[a-z0-9]{1,16}){0,2}")
    private const val MAX_MS = 86_400_000L
    private const val MAX_COUNT = 1_000_000L
    private val MS_COUNTS = setOf("active_ms", "result_ms", "slow_max_ms")

    /** The item as JSON, or null when any value is not in its allowed form (fail closed: the item is not sent). */
    fun serialise(s: QualitySummary, session: QualitySession? = null): String? {
        if (!UUID_RE.matches(s.id) || !VERSION_RE.matches(s.appVersion)) return null
        // Out of the schema's bounds: the summary is not sent (fail closed), never clipped into a lie.
        if (s.windowMs !in 0..MAX_MS || s.counts.any { (k, v) -> v !in 0..(if (k in MS_COUNTS) MAX_MS else MAX_COUNT) }) return null
        if (s.keyboard != QualityConfig.KEYBOARD_FULL && s.keyboard != QualityConfig.KEYBOARD_VOICE) return null
        val o = JSONObject()
        o.put("schema", if (s.kind == "keytrace") SCHEMA_KEYTRACE else SCHEMA)
        if (session != null) {
            if (s.kind !in setOf("typing", "voice") || !UUID_RE.matches(session.id)) return null
            if (session.language !in setOf("fa", "en", "other", "unknown") ||
                session.context !in setOf("prose", "structured", "unknown") ||
                session.device !in setOf("phone", "tablet", "unknown") || session.os !in 0..50) return null
            o.put("schema", 3)
            o.put("session_id", session.id)
            o.put("language", session.language)
            o.put("context", session.context)
            o.put("device", session.device)
            o.put("os_major", session.os)
            o.put("model", cleanModel(session.model))
            o.put("network_type", session.network.takeIf { it in setOf("wifi", "cellular", "other") } ?: "unknown")
        }
        o.put("id", s.id)
        o.put("platform", "android")
        o.put("keyboard", s.keyboard)
        o.put("app_version", s.appVersion)
        o.put("window_ms", s.windowMs.coerceAtLeast(0))
        when (s.kind) {
            "typing" -> {
                o.put("kind", "typing")
                if (session != null) {
                    if (s.actions.size > 128 || s.workMs !in 0..MAX_MS) return null
                    val events = JSONArray()
                    for (a in s.actions) {
                        if (a.kind !in EDITS || a.source !in MODES || a.target !in MODES || a.atMs !in 0..MAX_MS) return null
                        events.put(JSONObject().put("kind", a.kind).put("source", a.source)
                            .put("target", a.target).put("at_ms", a.atMs))
                    }
                    o.put("actions", events)
                    o.put("work_ms", s.workMs)
                }
                s.counts.forEach { (k, v) -> if (k in TYPING_COUNTS && (session != null || k !in PRODUCT_COUNTS) && (k !in TYPING_CAUSE_COUNTS || v > 0)) o.put(k, v.coerceAtLeast(0)) }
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
            "trace" -> {
                if (s.events.isEmpty() || s.events.size > QualityConfig.TRACE_MAX_EVENTS) return null
                if (s.events.any { !TRACE_EVENT_RE.matches(it) }) return null
                o.put("kind", "trace")
                o.put("events", JSONArray(s.events))
            }
            "keytrace" -> if (!putKeytrace(o, s)) return null
            else -> return null
        }
        val text = o.toString()
        return if (s.kind == "keytrace" && text.toByteArray(Charsets.UTF_8).size > KEYTRACE_MAX_BYTES) null else text
    }

    /**
     * The detailed trace. Fails closed on anything outside the schema, and checks again, at the last step, that every
     * text in an episode is already scrubbed ([TraceScrubber.scrub] leaves a clean text unchanged).
     */
    private fun putKeytrace(o: JSONObject, s: QualitySummary): Boolean {
        val anon = s.anon ?: return false
        if (!UUID_RE.matches(anon) || s.lang !in TRACE_LANGS || s.field !in TRACE_FIELDS) return false
        if (s.keys.size > KeyTraceAccumulator.MAX_KEYS || s.episodes.size > KeyTraceAccumulator.MAX_EPISODES) return false
        val keys = JSONArray()
        for (k in s.keys) {
            val clusters = TraceScrubber.split(k.k)
            val nameOk = k.k in KEY_NAMES || (clusters.size == 1 && k.k.none { Character.isDigit(it) && it != '#' } && !k.k.all { it.isWhitespace() })
            if (!nameOk) return false
            val nums = listOf(k.n, k.edge, k.out, k.bs, k.miss, k.gap)
            if (nums.any { it < 0 || it > MAX_COUNT } || k.dx !in -150..150 || k.dy !in -150..150) return false
            keys.put(JSONObject().put("k", k.k).put("n", k.n).put("dx", k.dx).put("dy", k.dy).put("edge", k.edge)
                .put("out", k.out).put("bs", k.bs).put("miss", k.miss).put("gap", k.gap))
        }
        val episodes = JSONArray()
        for (e in s.episodes) {
            if (e.et !in EPISODE_TYPES || e.del !in 1..MAX_COUNT.toInt() || e.cost !in 0..MAX_COUNT.toInt() || e.ov !in 0..MAX_COUNT.toInt() || e.ms !in 0..60_000) return false
            for (t in listOf(e.w, e.f)) if (t != null && (t.isEmpty() || TraceScrubber.scrub(t) != t)) return false
            if (e.td && (e.w != null || e.f != null)) return false
            val j = JSONObject()
            e.w?.let { j.put("w", it) }
            e.f?.let { j.put("f", it) }
            j.put("del", e.del).put("cost", e.cost).put("ov", e.ov).put("ms", e.ms).put("et", e.et)
            if (e.td) j.put("td", true)
            episodes.put(j)
        }
        if (s.keys.isEmpty() && s.episodes.isEmpty() && s.counts.values.none { it > 0 } && s.ui == null) return false
        val host = s.host?.let { h ->
            if (h.cat !in HostApps.CATEGORIES) return false
            if (h.pkg != null && (h.cat == HostApps.OTHER || h.pkg !in HostApps.packagesOf(h.cat))) return false
            JSONObject().put("cat", h.cat).also { j -> h.pkg?.let { j.put("pkg", it) } }
        }
        val env = s.env?.let { e -> putEnv(e) ?: return false }
        val ui = s.ui?.let { u -> putUi(u) ?: return false }
        host?.let { o.put("host", it) }
        env?.let { o.put("env", it) }
        ui?.let { o.put("ui", it) }
        o.put("kind", "keytrace")
        o.put("anon", anon)
        o.put("lang", s.lang)
        o.put("field", s.field)
        s.counts.forEach { (k, v) -> if (k in KEYTRACE_COUNTS) o.put(k, v.coerceAtLeast(0)) }
        o.put("keys", keys)
        o.put("episodes", episodes)
        return true
    }

    /** The env block, or null when any value is outside its allowed form (the item is then not sent). */
    private fun putEnv(e: TraceEnv): JSONObject? {
        if (!TraceEnvRules.valid(e)) return null
        val set = JSONObject()
        e.settings.toSortedMap().forEach { (k, v) -> set.put(k, v) }
        return JSONObject().put("maker", e.maker).put("model", e.model).put("sdk", e.sdk).put("os", e.os)
            .put("w", e.widthDp).put("h", e.heightDp).put("dpi", e.densityDpi).put("locale", e.locale).put("build", e.build)
            .put("set", set).put("imes", JSONArray(e.imes))
    }

    /** The UI block: action names with whole seconds, signal counts, time-to-first-result, friction. Fails closed. */
    private fun putUi(u: UiTrace): JSONObject? {
        if (u.timeline.isEmpty() || u.timeline.size > UiTaxonomy.MAX_TIMELINE) return null
        for (t in u.timeline) {
            val m = UiTaxonomy.TIMELINE_RE.matchEntire(t) ?: return null
            if (m.groupValues[1] !in UiTaxonomy.ACTIONS || m.groupValues[2].toInt() > UiTaxonomy.MAX_SECONDS) return null
        }
        if (u.signals.any { (k, v) -> k !in UiTaxonomy.SIGNALS || v !in 1..UiTaxonomy.MAX_SIGNAL }) return null
        if (u.ttf.any { (k, v) -> k !in UiTaxonomy.TTF || v !in 0..UiTaxonomy.MAX_TTF_MS }) return null
        if (u.friction !in 0..100) return null
        val sig = JSONObject(); u.signals.forEach { (k, v) -> sig.put(k, v) }
        val ttf = JSONObject(); u.ttf.forEach { (k, v) -> ttf.put(k, v) }
        return JSONObject().put("tl", JSONArray(u.timeline)).put("sig", sig).put("ttf", ttf).put("fr", u.friction)
    }
}
