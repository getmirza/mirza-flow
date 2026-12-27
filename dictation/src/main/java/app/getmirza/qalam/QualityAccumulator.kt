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
    private val recordTrace: Boolean = true,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    internal var actions: QualityActions? = null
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

    // What the person did last, so a delete run can be given a cause (letter, space, swipe, suggestion, voice, paste).
    private var origin: String? = null
    private var originMs = -1L
    private var quickLetterMs = -1L
    private var quickDeleteMs = -1L
    private val trace = ArrayList<String>()
    private var lastTraceMs = -1L
    private var traceStartMs = -1L
    private var traceEndMs = -1L

    private var swipeStart: Long? = null
    private var retrySwipe: Long? = null
    private var retryVoice: Long? = null
    private var deletes = 0
    private var correction = false

    fun autoApplied() { begin(); actions?.edit("auto_apply", "auto"); add("auto_applied"); correction = true }
    fun autoReversed() {
        if (!correction) return
        confirmedRestore()
    }

    fun returnToKeys() { begin(); actions?.returnToKeys() }

    /** An erased word was replaced: how it had got in, and what the new word was to it. Names only. */
    fun redo(origin: String, outcome: String) { begin(); add("redo_${origin}_$outcome") }

    // The IME has already checked the recorded edit and the host replacement.
    fun confirmedRestore() {
        begin()
        actions?.edit("auto_undo", "manual")
        add("auto_reversed")
        correction = false
        deleteRun = false
        quickDeleteMs = -1L
        origin = null
    }
    fun suggestions(shown: Boolean) { begin(); add(if (shown) "suggest_shown" else "suggest_missing") }
    fun voiceInterrupted() { retryVoice = clock.nowMs(); retrySwipe = null; swipeStart = null }
    fun voiceStarted() {
        actions?.use("voice", inserted = false)
        if (recent(retryVoice)) { begin(); add("voice_retry") }
        resetAttempts()
    }

    private fun recent(at: Long?) = at != null && clock.nowMs() - at in 0..QualityConfig.IMMEDIATE_FIX_MS
    private fun resetAttempts() { retryVoice = null; retrySwipe = null; swipeStart = null }

    fun typed(text: String) {
        val clusters = clusters(text)
        if (clusters == 0L) return
        val now = begin()
        manualKey(now)
        if (deleteRun && now - lastDeleteMs <= QualityConfig.REWRITE_MS) {
            add("rewrites")
            actions?.edit("rewrite", "manual")
        }
        actions?.use("manual")
        // A letter, one backspace and a letter again, each quickly: a slip of the finger (mistouch), not a change of mind.
        if (clusters == 1L && quickDeleteMs >= 0 && now - quickDeleteMs <= QUICK_FIX_MS) add("quick_fixes")
        quickDeleteMs = -1L
        quickLetterMs = if (clusters == 1L && text.none { it.isWhitespace() }) now else -1L
        deleteRun = false
        if (recent(retryVoice)) add("voice_manual")
        else if (recent(retrySwipe) || recent(swipeStart)) add("swipe_manual")
        resetAttempts()
        add("typed_chars", clusters)
        setOrigin(if (clusters == 1L) (if (text.all { it.isWhitespace() }) "space" else "letter") else "other", now)
        if (clusters == 1L) record(if (text.all { it.isWhitespace() }) "S" else "L", now) else record("T", now, clusters)
    }

    fun deleted(count: Int, word: Boolean = false) {
        if (count <= 0) return
        val now = begin()
        manualKey(now)
        actions?.delete(word)
        // The first delete of a run is given the cause: what was done last, if that was a moment ago.
        if (!deleteRun || originMs > lastDeleteMs) add("del_after_" + (origin?.takeIf { now - originMs <= ORIGIN_MS } ?: "other"))
        quickDeleteMs = if (count == 1 && quickLetterMs >= 0 && now - quickLetterMs <= QUICK_FIX_MS) now else -1L
        quickLetterMs = -1L
        deletes = if (deleteRun && now - lastDeleteMs <= 650) deletes + 1 else 1
        if (deletes == 3) add("delete_bursts")
        if (!deleteRun && origin == "voice" && now - originMs <= ORIGIN_MS) voiceInterrupted()
        deleteRun = true
        lastDeleteMs = now
        add("deleted_chars", count.toLong())
        if (count == 1) record("B", now) else record("D", now, count.toLong())
    }

    fun keyEvent() {
        actions?.key()
        val now = begin()
        manualKey(now)
        record("K", now)
    }

    fun swipeAttempt() {
        actions?.use("swipe", inserted = false)
        begin()
        if (recent(swipeStart) || recent(retrySwipe)) add("swipe_retry")
        resetAttempts()
        swipeStart = clock.nowMs()
        add("swipe_attempts")
    }

    fun swipeInserted(chars: Int) {
        val now = begin()
        // A newer swipe while the older one is still open: the older word can no longer be corrected or deleted in
        // its window, so it counts as accepted (a fluent swiper gets full coverage). The newer one is still open.
        if (swipe != null) add("swipe_accepted")
        swipe = Swipe(now, 0)
        actions?.committed("swipe")
        swipeStart?.let { if (recent(it)) { add("swipe_ms", now - it); add("swipe_timed") } }
        resetAttempts()
        add("swipe_inserted")
        add("swipe_chars", chars.coerceAtLeast(0).toLong())
        setOrigin("swipe", now)
        record("W", now, chars.toLong())
    }

    /** The person picked another suggestion for the swiped word (inside the window: corrected). */
    fun swipePickedOther() {
        begin()
        if (swipe != null) {
            actions?.edit("swipe_fix", "suggest")
            add("swipe_corrected")
            swipe = null
        }
    }

    /** The first backspace after a swipe, if it removes the swiped word inside the window. */
    fun swipeDeletedFirstBackspace() {
        begin()
        if (swipe != null) {
            retrySwipe = clock.nowMs()
            add("swipe_deleted")
            swipe = null
        }
    }

    fun pasted(text: String) {
        resetAttempts()
        val clusters = clusters(text)
        if (clusters == 0L) return
        val now = begin()
        actions?.use("paste")
        add("paste_chars", clusters)
        setOrigin("paste", now)
        record("X", now, clusters)
    }

    fun voiceInserted(text: String) {
        resetAttempts()
        val clusters = clusters(text)
        if (clusters == 0L) return
        val now = begin()
        actions?.use("voice")
        add("voice_chars", clusters)
        setOrigin("voice", now)
        record("V", now, clusters)
    }

    /** A word from the suggestion strip went in ([chars] clusters). Counts and a trace event only, never the word. */
    fun suggestionPicked(chars: Int) {
        resetAttempts()
        val now = begin()
        actions?.edit("suggest_pick", "suggest")
        actions?.use("suggest")
        add("suggest_picked")
        setOrigin("suggest", now)
        record("P", now, chars.coerceAtLeast(1).toLong())
    }

    /** The caret was moved by the person: a delete run does not continue across it. */
    fun caretMoved() {
        actions?.moved()
        resetAttempts()
        val now = begin()
        deleteRun = false
        origin = null
        quickLetterMs = -1L
        quickDeleteMs = -1L
        record("C", now)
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
    fun sensitive() {
        actions?.startField()
        reset()
        clearTrace()
    }

    /** True when the behaviour trace holds [QualityConfig.TRACE_MAX_EVENTS] events and should be taken ([takeTrace]). */
    fun traceFull(): Boolean = trace.size >= QualityConfig.TRACE_MAX_EVENTS

    /**
     * The behaviour trace so far (key classes and coarse gaps, never a key identity, spec "kind = trace"), or null when
     * empty. Clears only the trace. The trace has its own lifecycle: [flush] leaves it, [sensitive] discards it.
     */
    fun takeTrace(): QualitySummary? {
        if (trace.isEmpty()) return null
        val summary = QualitySummary(
            kind = "trace",
            id = newId(),
            keyboard = keyboard,
            appVersion = appVersion,
            windowMs = if (traceStartMs >= 0 && traceEndMs >= traceStartMs) traceEndMs - traceStartMs else 0L,
            events = trace.toList(),
        )
        clearTrace()
        return summary
    }

    /** The summary of this period, or null when nothing was counted. Starts the next period. */
    fun flush(partial: Boolean = false): QualitySummary? {
        val now = clock.nowMs()
        settleSwipe(now)
        if (!partial && swipe != null) {
            add("swipe_unknown")
            swipe = null
        }
        val windowMs = if (startMs >= 0 && lastMs >= startMs) lastMs - startMs else 0L
        val summary = if (counts.values.any { it > 0 } || actions?.snapshot()?.isNotEmpty() == true) {
            QualitySummary(
                kind = "typing",
                actions = actions?.snapshot().orEmpty(),
                workMs = actions?.work ?: 0L,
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
        actions?.clearWindow()
        if (partial) {
            counts.clear()
            startMs = now
        } else reset()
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

    /**
     * One behaviour event: class letter, gap digit since the previous event, and a size digit for the sized classes
     * (T, W, X, V, D). Nothing else is kept: no letter, no text, no position.
     */
    private fun record(code: String, now: Long, size: Long = 0) {
        if (!recordTrace || trace.size >= QualityConfig.TRACE_MAX_EVENTS) return
        val gap = if (lastTraceMs < 0) 0 else gapDigit((now - lastTraceMs).coerceAtLeast(0))
        if (traceStartMs < 0) traceStartMs = now
        traceEndMs = now
        lastTraceMs = now
        trace.add(if (code in SIZED) "$code$gap${sizeDigit(size)}" else "$code$gap")
    }

    private fun clearTrace() {
        trace.clear()
        lastTraceMs = -1L
        traceStartMs = -1L
        traceEndMs = -1L
    }

    private fun reset() {
        resetAttempts()
        correction = false
        deletes = 0
        counts.clear()
        startMs = -1L
        lastMs = -1L
        lastKeyMs = null
        deleteRun = false
        lastDeleteMs = -1L
        swipe = null
        sameWordKnown = false
        origin = null
        originMs = -1L
        quickLetterMs = -1L
        quickDeleteMs = -1L
    }

    private fun setOrigin(what: String, now: Long) {
        origin = what
        originMs = now
        // A pick, swipe, paste or dictation between a letter and a backspace is not a slip of the finger.
        if (what != "letter" && what != "space") {
            quickLetterMs = -1L
            quickDeleteMs = -1L
        }
    }

    private fun clusters(text: String): Long = clusterCount(text, breaker)

    companion object {
        private const val SIZED = "TWXVDP"
        private const val QUICK_FIX_MS = 1_500L
        internal const val ORIGIN_MS = 10_000L

        /** Gap since the previous event: 0 under 150 ms, 1 under 400 ms, 2 under 1 s, 3 under 2 s, 4 under 5 s, 5 more. */
        fun gapDigit(ms: Long): Int = when {
            ms < 150 -> 0
            ms < 400 -> 1
            ms < 1_000 -> 2
            ms < 2_000 -> 3
            ms < 5_000 -> 4
            else -> 5
        }

        /** Size in grapheme clusters: 1 up to 3, 2 up to 10, 3 up to 40, 4 more. */
        fun sizeDigit(clusters: Long): Int = when {
            clusters <= 3 -> 1
            clusters <= 10 -> 2
            clusters <= 40 -> 3
            else -> 4
        }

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
