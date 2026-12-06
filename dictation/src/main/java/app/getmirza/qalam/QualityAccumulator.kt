package app.getmirza.qalam

import java.text.BreakIterator
import java.util.UUID

/**
 * One typing period on the device (one input context): counters only, never text (keyboard/QUALITY_TELEMETRY.md).
 * Each hook reads the clock itself. [flush] returns the summary and starts the next period.
 *
 * Order inside one key press: the swipe outcome hooks ([swipeDeletedFirstBackspace], [swipePickedOther]) come before
 * the key hook ([typed], [deleted], [keyEvent]), because every key advances the swipe window.
 * [typed] and [deleted] count as key events themselves; [keyEvent] is for the other keys (Enter, arrows).
 */
class QualityAccumulator(
    private val clock: QualityClock,
    private val keyboard: String,
    private val appVersion: String,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    private class Swipe(val at: Long, var keys: Int)

    private val swipeSupported = keyboard == QualityConfig.KEYBOARD_FULL
    private val counts = HashMap<String, Long>()
    private val breaker by lazy { BreakIterator.getCharacterInstance() }
    private var startMs = -1L
    private var lastMs = -1L
    private var lastKeyMs: Long? = null
    private var deleteRun = false
    private var lastDeleteMs = -1L
    private var swipe: Swipe? = null
    private var sameWordKnown = false

    fun typed(text: String) {
        val clusters = clusters(text)
        if (clusters == 0L) return
        val now = begin()
        manualKey(now)
        if (deleteRun && now - lastDeleteMs <= QualityConfig.REWRITE_MS) add("rewrites")
        deleteRun = false
        add("typed_chars", clusters)
    }

    fun deleted(count: Int) {
        if (count <= 0) return
        val now = begin()
        manualKey(now)
        deleteRun = true
        lastDeleteMs = now
        add("deleted_chars", count.toLong())
    }

    fun keyEvent() = manualKey(begin())

    fun swipeAttempt() {
        begin()
        add("swipe_attempts")
    }

    fun swipeInserted(chars: Int) {
        val now = begin()
        // A newer swipe while the older one is still open: the older word can no longer be corrected or deleted in
        // its window, so it counts as accepted (a fluent swiper gets full coverage). The newer one is still open.
        if (swipe != null) add("swipe_accepted")
        swipe = Swipe(now, 0)
        add("swipe_inserted")
        add("swipe_chars", chars.coerceAtLeast(0).toLong())
    }

    /** The person picked another suggestion for the swiped word (inside the window: corrected). */
    fun swipePickedOther() {
        begin()
        if (swipe != null) {
            add("swipe_corrected")
            swipe = null
        }
    }

    /** The first backspace after a swipe, if it removes the swiped word inside the window. */
    fun swipeDeletedFirstBackspace() {
        begin()
        if (swipe != null) {
            add("swipe_deleted")
            swipe = null
        }
    }

    fun pasted(text: String) {
        val clusters = clusters(text)
        if (clusters == 0L) return
        begin()
        add("paste_chars", clusters)
    }

    fun voiceInserted(text: String) {
        val clusters = clusters(text)
        if (clusters == 0L) return
        begin()
        add("voice_chars", clusters)
    }

    /** The caret was moved by the person: a delete run does not continue across it. */
    fun caretMoved() {
        begin()
        deleteRun = false
    }

    /**
     * A word rewritten in one of Mirza's own editors: [before] was deleted, [after] was typed in its place. Only
     * these two words are looked at; nothing is kept.
     */
    fun mirzaEditorWordRewrite(before: String, after: String) {
        begin()
        sameWordKnown = true
        if (isWord(before) && before == after) add("rewrites_same_word")
    }

    /** Discards everything counted in this period (a sensitive field, or consent withdrawn). */
    fun sensitive() = reset()

    /** The summary of this period, or null when nothing was counted. Starts the next period. */
    fun flush(): QualitySummary? {
        val now = clock.nowMs()
        settleSwipe(now)
        if (swipe != null) {
            add("swipe_unknown")
            swipe = null
        }
        val windowMs = if (startMs >= 0 && lastMs >= startMs) lastMs - startMs else 0L
        val summary = if (counts.values.any { it > 0 }) {
            QualitySummary(
                kind = "typing",
                id = newId(),
                keyboard = keyboard,
                appVersion = appVersion,
                windowMs = windowMs,
                counts = QualityJson.TYPING_COUNTS.associateWith { counts[it] ?: 0L },
                flags = mapOf(
                    "swipe_supported" to swipeSupported,
                    "rewrites_same_word_known" to sameWordKnown,
                ),
            )
        } else {
            null
        }
        reset()
        return summary
    }

    private fun begin(): Long {
        val now = clock.nowMs()
        if (startMs < 0) startMs = now
        lastMs = now
        settleSwipe(now)
        return now
    }

    /** One manual key: gap timing (active_ms or a long pause), and the swipe window (3 keys or 5 s, whichever first). */
    private fun manualKey(now: Long) {
        lastKeyMs?.let { prev ->
            val gap = (now - prev).coerceAtLeast(0)
            if (gap <= QualityConfig.PAUSE_MS) {
                add("active_ms", gap)
            } else {
                add("long_pauses")
                deleteRun = false
            }
        }
        lastKeyMs = now
        swipe?.let {
            it.keys++
            settleSwipe(now)
        }
    }

    /** The window ends at [QualityConfig.IMMEDIATE_FIX_MS] or after [QualityConfig.IMMEDIATE_FIX_KEYS] keys. */
    private fun settleSwipe(now: Long) {
        val s = swipe ?: return
        if (now - s.at > QualityConfig.IMMEDIATE_FIX_MS || s.keys >= QualityConfig.IMMEDIATE_FIX_KEYS) {
            add("swipe_accepted")
            swipe = null
        }
    }

    private fun add(key: String, by: Long = 1) {
        counts[key] = (counts[key] ?: 0L) + by
    }

    private fun reset() {
        counts.clear()
        startMs = -1L
        lastMs = -1L
        lastKeyMs = null
        deleteRun = false
        lastDeleteMs = -1L
        swipe = null
        sameWordKnown = false
    }

    private fun clusters(text: String): Long = clusterCount(text, breaker)

    companion object {
        /**
         * Grapheme clusters of [text] (BreakIterator character instance): a Persian letter with ZWNJ, or an emoji ZWJ
         * sequence, is one. For callers outside the accumulator, such as a keyboard sizing a swipe insert.
         */
        fun clusterCount(text: String): Int = clusterCount(text, BreakIterator.getCharacterInstance()).toInt()

        private fun clusterCount(text: String, bi: BreakIterator): Long {
            if (text.isEmpty()) return 0L
            bi.setText(text)
            var n = 0L
            var end = bi.next()
            while (end != BreakIterator.DONE) {
                n++
                end = bi.next()
            }
            return n
        }
    }

    private fun isWord(s: String): Boolean = s.isNotEmpty() && s.length <= 40 && s.none { it.isWhitespace() }
}
