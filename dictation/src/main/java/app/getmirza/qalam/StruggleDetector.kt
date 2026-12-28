package app.getmirza.qalam

/**
 * What the person did with the keyboard's own screens in one typing period: the ordered UI actions (names and whole
 * seconds only), the struggle signals computed from them, time-to-first-result per feature, and a friction score.
 * No text, no key, no coordinates.
 */
data class UiTrace(
    val timeline: List<String>,
    val signals: Map<String, Int>,
    val ttf: Map<String, Int>,
    val friction: Int,
)

/** The stable taxonomy (docs/KEYBOARD_TRACE_V2_2026-12.md, section i). Names are a contract: never rename, only add. */
object UiTaxonomy {
    val ACTIONS = setOf(
        "emoji_open", "emoji_tab", "emoji_scroll", "emoji_pick", "emoji_close",
        "lang_switch", "lang_sheet_open",
        "settings_open", "settings_change", "settings_leave",
        "voice_start", "voice_cancel", "voice_result", "voice_insert",
        "rewrite_apply", "rewrite_undo",
        "autofill_shown", "autofill_pick", "autofill_close",
        "clip_open", "clip_paste", "clip_close",
        "hide_tap",
    )

    /** Signal name to its weight in the friction score. */
    val SIGNALS: Map<String, Int> = linkedMapOf(
        "emoji_not_found" to 3,
        "emoji_closed_no_pick" to 1,
        "emoji_tab_hopping" to 1,
        "emoji_long_scroll" to 1,
        "lang_toggle_repeat" to 2,
        "settings_bounce" to 2,
        "settings_reopen" to 2,
        "voice_cancel" to 2,
        "voice_redo" to 3,
        "voice_edit_immediate" to 2,
        "rewrite_undo" to 2,
        "clip_open_no_paste" to 1,
        "hide_repeat" to 2,
        "abandon_emoji" to 2,
        "abandon_clip" to 1,
        "abandon_voice" to 2,
    )

    /** Time to first result, by feature: emoji (open to pick), clip (open to paste), voice (start to insert). */
    val TTF = setOf("emoji", "clip", "voice")

    /** Typing counters that add to the friction score, and their weights. */
    val TYPING_WEIGHTS = mapOf("bs_bursts" to 2, "missed_suspects" to 1, "suggest_rejected" to 1)

    const val MAX_TIMELINE = 40
    const val MAX_SIGNAL = 1000
    const val MAX_TTF_MS = 600_000
    const val MAX_SECONDS = 86_400
    val TIMELINE_RE = Regex("([a-z_]{3,20})@([0-9]{1,5})")
}

/**
 * Turns UI actions into struggle signals, on the phone. It keeps names and times of UI actions only; the thresholds
 * below are the definition of each signal. Every method reads the clock itself.
 */
class StruggleDetector(private val clock: QualityClock) {
    private val timeline = ArrayList<String>()
    private val signals = LinkedHashMap<String, Int>()
    private val ttf = LinkedHashMap<String, Int>()
    private var startMs = -1L

    private var emojiAt = -1L; private var emojiTabs = 0; private var emojiScrolls = 0; private var emojiPicked = false
    private var clipAt = -1L; private var clipPasted = false
    private var voiceAt = -1L; private var voiceDone = false; private var lastVoiceStartAt = -1L; private var voiceInsertedSinceStart = true
    private var lastVoiceInsertAt = -1L
    private var rewriteAt = -1L
    private val langAt = ArrayList<Long>()
    private val hideAt = ArrayList<Long>()
    private var settingsOpenAt = -1L; private var lastSettingsOpenAt = -1L; private var settingsChanged = false

    fun action(name: String) {
        if (name !in UiTaxonomy.ACTIONS) return
        val now = clock.nowMs()
        if (startMs < 0) startMs = now
        val sec = ((now - startMs) / 1000).coerceIn(0, UiTaxonomy.MAX_SECONDS.toLong())
        if (timeline.size < UiTaxonomy.MAX_TIMELINE && !(name == "emoji_scroll" && timeline.lastOrNull()?.startsWith("emoji_scroll@") == true)) {
            timeline.add("$name@$sec")
        }
        when (name) {
            "emoji_open" -> { closeEmoji(); emojiAt = now; emojiTabs = 0; emojiScrolls = 0; emojiPicked = false }
            "emoji_tab" -> if (emojiAt >= 0) emojiTabs++
            "emoji_scroll" -> if (emojiAt >= 0) emojiScrolls++
            "emoji_pick" -> if (emojiAt >= 0 && !emojiPicked) { emojiPicked = true; ttf["emoji"] = elapsed(emojiAt, now) }
            "emoji_close" -> closeEmoji()
            "lang_switch" -> burst(langAt, now, 3, 10_000, "lang_toggle_repeat")
            "hide_tap" -> burst(hideAt, now, 3, 10_000, "hide_repeat")
            "settings_open" -> {
                if (lastSettingsOpenAt >= 0 && now - lastSettingsOpenAt <= SETTINGS_REOPEN_MS) bump("settings_reopen")
                settingsOpenAt = now; lastSettingsOpenAt = now; settingsChanged = false
            }
            "settings_change" -> settingsChanged = true
            "settings_leave" -> { if (settingsOpenAt >= 0 && !settingsChanged) bump("settings_bounce"); settingsOpenAt = -1L }
            "voice_start" -> {
                if (lastVoiceStartAt >= 0 && now - lastVoiceStartAt <= VOICE_REDO_MS && !voiceInsertedSinceStart) bump("voice_redo")
                voiceAt = now; lastVoiceStartAt = now; voiceDone = false; voiceInsertedSinceStart = false
            }
            "voice_cancel" -> { if (voiceAt >= 0 && !voiceDone) bump("voice_cancel"); voiceDone = true }
            "voice_result" -> {}
            "voice_insert" -> {
                if (voiceAt >= 0 && !voiceDone) ttf["voice"] = elapsed(voiceAt, now)
                voiceDone = true; voiceInsertedSinceStart = true; lastVoiceInsertAt = now
            }
            "rewrite_apply" -> rewriteAt = now
            "rewrite_undo" -> { if (rewriteAt >= 0 && now - rewriteAt <= REWRITE_UNDO_MS) bump("rewrite_undo"); rewriteAt = -1L }
            "clip_open" -> { closeClip(); clipAt = now; clipPasted = false }
            "clip_paste" -> if (clipAt >= 0 && !clipPasted) { clipPasted = true; ttf["clip"] = elapsed(clipAt, now) }
            "clip_close" -> closeClip()
        }
    }

    /** Text was deleted. Right after a dictation insert, that is a struggle with the dictation result. */
    fun deleted() {
        val now = clock.nowMs()
        if (lastVoiceInsertAt >= 0 && now - lastVoiceInsertAt <= VOICE_EDIT_MS) {
            bump("voice_edit_immediate")
            lastVoiceInsertAt = -1L
        }
    }

    fun discard() = reset()

    /** The period's UI trace, or null when no UI action happened. Starts the next period. [counts]: the typing counters. */
    fun take(counts: Map<String, Long>): UiTrace? {
        closeEmojiAsAbandon(); closeClipAsAbandon()
        if (voiceAt >= 0 && !voiceDone) bump("abandon_voice")
        val out = if (timeline.isEmpty()) null else UiTrace(
            timeline = timeline.toList(),
            signals = signals.toMap(),
            ttf = ttf.toMap(),
            friction = friction(signals, counts),
        )
        reset()
        return out
    }

    private fun closeEmoji() {
        if (emojiAt < 0) return
        if (!emojiPicked) {
            if (emojiTabs >= 3 || emojiScrolls >= 6) bump("emoji_not_found") else bump("emoji_closed_no_pick")
        } else {
            if (emojiTabs >= 3) bump("emoji_tab_hopping")
            if (emojiScrolls >= 6) bump("emoji_long_scroll")
        }
        emojiAt = -1L
    }

    private fun closeEmojiAsAbandon() {
        if (emojiAt < 0) return
        if (!emojiPicked) bump("abandon_emoji")
        closeEmoji()
    }

    private fun closeClip() {
        if (clipAt < 0) return
        if (!clipPasted) bump("clip_open_no_paste")
        clipAt = -1L
    }

    private fun closeClipAsAbandon() {
        if (clipAt >= 0 && !clipPasted) bump("abandon_clip")
        clipAt = -1L
    }

    private fun burst(times: ArrayList<Long>, now: Long, n: Int, windowMs: Long, signal: String) {
        times.add(now)
        times.removeAll { now - it > windowMs }
        if (times.size >= n) { bump(signal); times.clear() }
    }

    private fun bump(signal: String) { signals[signal] = ((signals[signal] ?: 0) + 1).coerceAtMost(UiTaxonomy.MAX_SIGNAL) }

    private fun elapsed(from: Long, to: Long) = (to - from).coerceIn(0, UiTaxonomy.MAX_TTF_MS.toLong()).toInt()

    private fun reset() {
        timeline.clear(); signals.clear(); ttf.clear(); startMs = -1L
        emojiAt = -1L; emojiTabs = 0; emojiScrolls = 0; emojiPicked = false
        clipAt = -1L; clipPasted = false
        voiceAt = -1L; voiceDone = false; lastVoiceStartAt = -1L; voiceInsertedSinceStart = true; lastVoiceInsertAt = -1L
        rewriteAt = -1L; langAt.clear(); hideAt.clear()
        settingsOpenAt = -1L; lastSettingsOpenAt = -1L; settingsChanged = false
    }

    companion object {
        private const val SETTINGS_REOPEN_MS = 300_000L
        private const val VOICE_REDO_MS = 30_000L
        private const val VOICE_EDIT_MS = 5_000L
        private const val REWRITE_UNDO_MS = 60_000L

        /** The friction score of one period: weighted UI signals plus weighted typing counters, at most 100. */
        fun friction(signals: Map<String, Int>, typing: Map<String, Long>): Int {
            var sum = 0L
            signals.forEach { (k, v) -> sum += (UiTaxonomy.SIGNALS[k] ?: 0).toLong() * v }
            typing.forEach { (k, v) -> sum += (UiTaxonomy.TYPING_WEIGHTS[k] ?: 0).toLong() * v }
            return sum.coerceAtMost(100).toInt()
        }
    }
}
