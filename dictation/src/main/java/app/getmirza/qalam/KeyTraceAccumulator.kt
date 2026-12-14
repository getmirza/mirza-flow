package app.getmirza.qalam

import java.util.UUID
import kotlin.math.abs

/** One key's totals in a period. Offsets are percent of the key's width and height from its centre. */
data class KeyStat(
    val k: String,
    val n: Int,
    val dx: Int,
    val dy: Int,
    val edge: Int,
    val out: Int,
    val bs: Int,
    val miss: Int,
    val gap: Int,
)

/** One correction: [w] was typed and deleted, [f] was typed in its place. Null texts: not known, or scrubbed away ([td]). */
data class Episode(
    val w: String?,
    val f: String?,
    val del: Int,
    val cost: Int,
    val ov: Int,
    val ms: Int,
    val et: String,
    val td: Boolean,
)

/**
 * The detailed keyboard trace of one typing period (docs/KEYBOARD_TRACE_V2_2026-12.md). Kept in device memory; only
 * [take] makes something that can leave the phone, and that is totals per key, counters, and correction episodes with
 * scrubbed text ([TraceScrubber]). The order of the taps never leaves: a tap is folded into its key's totals at once.
 * The accumulator runs only when the person ticked the detail box, in a field [TraceFieldGate] allows.
 *
 * Order inside one key press: [keyTap] first (the key and where the finger was), then [typed] or [deleted] for what
 * the key did. Every hook reads the clock itself.
 *
 * Correction episode: it opens at a backspace after typing, removes characters the accumulator itself saw typed (a
 * delete that goes further back is counted but its text is unknown), collects what is typed next ([Ep.retyped]), and
 * closes at a space (when the removed text had none), at a pause of [QualityConfig.REWRITE_MS], at any other event, or
 * when enough was retyped. cost = backspaces + typed characters that were removed again: the extra keystrokes against
 * the final text. ov = leading characters that were deleted and then typed again unchanged (deleted too far).
 */
class KeyTraceAccumulator(
    private val clock: QualityClock,
    private val keyboard: String,
    private val appVersion: String,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    private val anonId: () -> String?,
    private val envProvider: () -> TraceEnv? = { null },
) {
    private val ui = StruggleDetector(clock)
    private var host: TraceHost? = null

    private class Stat {
        var n = 0; var offN = 0; var sdx = 0L; var sdy = 0L; var edge = 0; var out = 0; var bs = 0; var miss = 0
        var gapN = 0; var gapSum = 0L
    }

    private class Tap(val label: String, val at: Long, val letter: Boolean)

    private class Ep(val startMs: Long) {
        val removed = ArrayList<String>() // last deleted first
        val retyped = ArrayList<String>()
        var unknown = 0
        var lastMs = startMs
        var wrongHasSpace = false
    }

    private val stats = LinkedHashMap<String, Stat>()
    private val counts = HashMap<String, Long>()
    private val episodes = ArrayList<Episode>()
    private val seg = ArrayList<String>() // what this period typed and still stands, as the accumulator saw it
    private var ep: Ep? = null
    private var prevTap: Tap? = null
    private var suspect: Tap? = null
    private var suspectBackspaced = false
    private var bsRun = 0
    private var lastBsAt = -1L
    private var startMs = -1L
    private var lastMs = -1L
    private var lang = "other"
    private var field: String? = null

    /** The language and field class of the input context that follows. */
    fun context(lang: String, field: String, host: TraceHost? = null) {
        this.lang = if (lang in QualityJson.TRACE_LANGS) lang else "other"
        this.field = field
        this.host = host
    }

    /** One UI action of the keyboard's own screens ([UiTaxonomy.ACTIONS]); other names are ignored. */
    fun uiAction(name: String) { begin(); ui.action(name) }

    fun keyTap(label: String, dxPct: Int?, dyPct: Int?) {
        val now = begin()
        tick(now)
        val l = normaliseLabel(label)
        add("taps")
        val backspace = l == "backspace"
        if (backspace) onBackspaceTap(now) else {
            endBsRun()
            val stat = stats.getOrPut(l) { Stat() }
            stat.n++
            var outside = false
            if (dxPct != null && dyPct != null) {
                val dx = dxPct.coerceIn(-150, 150)
                val dy = dyPct.coerceIn(-150, 150)
                stat.offN++; stat.sdx += dx; stat.sdy += dy
                val worst = maxOf(abs(dx), abs(dy))
                if (worst > 50) { stat.out++; outside = true } else if (worst >= EDGE_PCT) stat.edge++
            }
            prevTap?.let { p ->
                val gap = now - p.at
                if (gap in 0..PAUSE) { stat.gapN++; stat.gapSum += gap }
            }
            val letter = l !in NAMES
            // A letter after "touch outside a key, backspace" is a retry: the first touch is a missed-key suspect.
            suspect?.let { s ->
                if (suspectBackspaced && letter && now - s.at <= SUSPECT_MS) {
                    add("missed_suspects"); stats[s.label]?.let { it.miss++ }
                }
            }
            suspect = null; suspectBackspaced = false
            if (outside && letter) suspect = Tap(l, now, true)
        }
        // Enter and Tab change the text in ways this accumulator does not see: what it knows of the text ends here.
        if (l == "enter" || l == "tab") { closeEpisode(); seg.clear() }
        prevTap = Tap(l, now, !backspace)
    }

    fun typed(text: String) {
        val clusters = TraceScrubber.split(text)
        if (clusters.isEmpty()) return
        val now = begin()
        tick(now)
        for (c in clusters) {
            episodeTyped(c, now)
            seg.add(c)
            if (seg.size > SEG_MAX) seg.removeAt(0)
        }
    }

    fun deleted(count: Int) {
        if (count <= 0) return
        val now = begin()
        tick(now)
        ui.deleted()
        ep?.let { if (it.retyped.isNotEmpty()) closeEpisode() }
        val e = ep ?: Ep(now).also { ep = it }
        repeat(count) {
            if (seg.isNotEmpty()) e.removed.add(seg.removeAt(seg.size - 1)) else e.unknown++
        }
        e.wrongHasSpace = e.removed.any { it.isNotEmpty() && it.all { ch -> ch.isWhitespace() } }
        e.lastMs = now
    }

    /** The caret was moved (an arrow, a tap in the text): the episode in progress ends and the text is no longer known. */
    fun caretMoved() { val now = begin(); tick(now); closeEpisode(); seg.clear(); endBsRun() }

    /** Text that did not come from a typed key (paste, dictation, swipe word, a picked suggestion): [seg] is not true any more. */
    fun textChangedElsewhere(voice: Boolean = false) {
        val now = begin(); tick(now); closeEpisode(); seg.clear(); endBsRun()
        if (voice) add("voice_inserts")
    }

    fun suggestionAccepted() { begin(); add("suggest_accepted") }
    fun suggestionRejected() { begin(); add("suggest_rejected") }

    /** Milliseconds the keyboard took from a key press to its character in the field. */
    fun keyLatency(ms: Long) {
        begin()
        if (ms >= SLOW_KEY_MS) {
            add("slow_keys")
            val m = ms.coerceAtMost(MAX_SLOW_MS)
            if (m > (counts["slow_max_ms"] ?: 0L)) counts["slow_max_ms"] = m
        }
    }

    /** True when the period holds enough that it should go out now (the next one starts empty). */
    fun full(): Boolean = (counts["taps"] ?: 0L) >= FULL_TAPS || episodes.size >= MAX_EPISODES

    /** Drops everything: the field turned sensitive, consent was withdrawn, or the person signed out. */
    fun discard() = reset()

    /** The summary of this period, or null when nothing was recorded or no anonymous id exists. Starts the next period. */
    fun take(): QualitySummary? {
        closeEpisode()
        endBsRun()
        val anon = anonId()
        val f = field
        val uiTrace = ui.take(counts)
        val summary = if (anon != null && f != null && (stats.isNotEmpty() || episodes.isNotEmpty() || counts.values.any { it > 0 } || uiTrace != null)) {
            val keys = stats.entries.sortedByDescending { it.value.n }.take(MAX_KEYS).map { (k, s) ->
                KeyStat(
                    k = k, n = s.n,
                    dx = if (s.offN > 0) Math.round(s.sdx.toDouble() / s.offN).toInt() else 0,
                    dy = if (s.offN > 0) Math.round(s.sdy.toDouble() / s.offN).toInt() else 0,
                    edge = s.edge, out = s.out, bs = s.bs, miss = s.miss,
                    gap = if (s.gapN > 0) (s.gapSum / s.gapN).toInt() else 0,
                )
            }
            QualitySummary(
                kind = "keytrace",
                id = newId(),
                keyboard = keyboard,
                appVersion = appVersion,
                windowMs = if (startMs >= 0 && lastMs >= startMs) lastMs - startMs else 0L,
                counts = QualityJson.KEYTRACE_COUNTS.associateWith { counts[it] ?: 0L },
                anon = anon, lang = lang, field = f,
                keys = keys, episodes = episodes.toList(),
                host = host, env = envProvider()?.let { TraceEnvRules.clean(it) }, ui = uiTrace,
            )
        } else {
            null
        }
        reset()
        return summary
    }

    // ---- inside -----------------------------------------------------------------------------------------------------

    private fun begin(): Long {
        val now = clock.nowMs()
        if (startMs < 0) startMs = now
        lastMs = now
        return now
    }

    private fun add(key: String, by: Long = 1) { counts[key] = (counts[key] ?: 0L) + by }

    /** A pause ends the episode in progress. */
    private fun tick(now: Long) {
        ep?.let { if (now - it.lastMs > QualityConfig.REWRITE_MS) closeEpisode() }
    }

    private fun onBackspaceTap(now: Long) {
        add("backspaces")
        if (bsRun > 0 && now - lastBsAt > BURST_GAP_MS) endBsRun()
        // The first backspace after a key blames that key: it may have been the wrong one.
        if (bsRun == 0) prevTap?.let { p ->
            if (p.letter && now - p.at <= BLAME_MS) stats[p.label]?.let { it.bs++ }
        }
        bsRun++
        lastBsAt = now
        if (suspect != null) suspectBackspaced = true
    }

    private fun endBsRun() {
        if (bsRun >= BURST_MIN) {
            add("bs_bursts")
            if (bsRun > (counts["bs_burst_max"] ?: 0L)) counts["bs_burst_max"] = bsRun.toLong()
        }
        bsRun = 0
    }

    private fun episodeTyped(c: String, now: Long) {
        val e = ep ?: return
        val space = c.all { it.isWhitespace() }
        if (space && !e.wrongHasSpace) { closeEpisode(); return }
        e.retyped.add(c)
        e.lastMs = now
        val limit = if (e.wrongHasSpace) e.removed.size + 3 else SEG_MAX
        if (e.retyped.size >= limit || e.retyped.size >= TraceScrubber.MAX_CLUSTERS) closeEpisode()
    }

    private fun closeEpisode() {
        val e = ep ?: return
        ep = null
        val known = e.removed.size
        val total = known + e.unknown
        if (total == 0) return
        add("episodes_total")
        add("extra_keys", (total + known).toLong())
        if (episodes.size >= MAX_EPISODES) { add("episodes_dropped"); return }
        val wrong = e.removed.reversed()
        val fixed = e.retyped.toList()
        val textKnown = e.unknown == 0
        val wrongText = wrong.joinToString("")
        val fixedText = fixed.joinToString("")
        var w: String? = null
        var f: String? = null
        var dropped = false
        if (textKnown) {
            w = if (wrongText.isEmpty()) null else TraceScrubber.scrub(wrongText)
            f = if (fixedText.isEmpty()) null else TraceScrubber.scrub(fixedText)
            if ((wrongText.isNotEmpty() && w == null) || (fixedText.isNotEmpty() && f == null)) { w = null; f = null; dropped = true }
        }
        episodes.add(
            Episode(
                w = w, f = f, del = total, cost = total + known,
                ov = if (textKnown) commonPrefix(wrong, fixed) else 0,
                ms = (e.lastMs - e.startMs).coerceIn(0, 60_000).toInt(),
                et = if (!textKnown) "unknown" else classify(wrong, fixed),
                td = dropped,
            ),
        )
    }

    private fun reset() {
        ui.discard()
        stats.clear(); counts.clear(); episodes.clear(); seg.clear()
        ep = null; prevTap = null; suspect = null; suspectBackspaced = false
        bsRun = 0; lastBsAt = -1L; startMs = -1L; lastMs = -1L
    }

    companion object {
        const val EDGE_PCT = 35
        private const val PAUSE = 5_000L
        private const val SUSPECT_MS = 3_000L
        private const val BLAME_MS = 1_500L
        private const val BURST_GAP_MS = 400L
        private const val BURST_MIN = 4
        private const val SEG_MAX = 64
        private const val SLOW_KEY_MS = 50L
        private const val MAX_SLOW_MS = 10_000L
        private const val FULL_TAPS = 300L
        const val MAX_KEYS = 40
        const val MAX_EPISODES = 10

        private val NAMES = QualityJson.KEY_NAMES

        /** A label for a key: its character (digits as '#', letters lower case), or one of [QualityJson.KEY_NAMES]. */
        fun normaliseLabel(raw: String): String {
            if (raw in NAMES) return raw
            val clusters = TraceScrubber.split(raw)
            if (clusters.size != 1) return "other"
            val c = clusters[0]
            if (c.any { Character.isDigit(it) }) return "#"
            if (c.all { it.isWhitespace() }) return "space"
            return c.lowercase()
        }

        fun commonPrefix(a: List<String>, b: List<String>): Int {
            var i = 0
            while (i < a.size && i < b.size && a[i] == b[i]) i++
            return i
        }

        /** What kind of slip the correction fixed. Types: see [QualityJson.EPISODE_TYPES]. */
        fun classify(wrong: List<String>, fixed: List<String>): String = when {
            fixed.isEmpty() -> "removed"
            wrong == fixed -> "same"
            wrong.size == fixed.size -> {
                val diff = wrong.indices.filter { wrong[it] != fixed[it] }
                when {
                    diff.size == 1 -> "substitution"
                    diff.size == 2 && diff[1] == diff[0] + 1 && wrong[diff[0]] == fixed[diff[1]] && wrong[diff[1]] == fixed[diff[0]] -> "transposition"
                    else -> "other"
                }
            }
            fixed.size == wrong.size + 1 && dropsOne(fixed, wrong) -> "omission" // the slip left a character out
            wrong.size == fixed.size + 1 && dropsOne(wrong, fixed) -> "extra" // the slip added a character
            else -> "other"
        }

        /** True when [shorter] is [longer] with one element left out. */
        private fun dropsOne(longer: List<String>, shorter: List<String>): Boolean {
            val p = commonPrefix(longer, shorter)
            return longer.subList(p + 1, longer.size) == shorter.subList(p, shorter.size)
        }
    }
}
