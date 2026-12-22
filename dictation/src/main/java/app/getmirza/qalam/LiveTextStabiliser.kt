package app.getmirza.qalam

/**
 * The live text the person is shown while a dictation runs (owner, 22 Dec 2026: «متنی که نوشته شده یک‌دفعه پاک می‌شود
 * و می‌پرد؛ تا مطمئن نشدی پاکش نکن، مثلاً دو بسته از سونیکس صبر کن»).
 *
 * Words shown are taken out only when a second answer of the recogniser in a row has them gone too. New words and a
 * changed word show at once, as before. [shown] is always a text the recogniser sent, whole: never a mix of two.
 *
 * What made words go and come back (read in the code and replayed in DictationStableTextTest):
 * - One answer of the recogniser reaches the app as a «final» and then a «partial» message (toolkit
 *   app/apps/transcribe/realtime.py, normalize_soniox_message), and the final one empties the words not yet final
 *   ([TranscriptAccumulator.apply]): between the two, those words were out of the field. So a partial right after a
 *   final is the same answer, and a final is never the one that takes words out: its partial may still come.
 * - The recogniser drops its last words not yet final for one answer and sends them again in the next.
 * - A new link ([restarted]) hears the recording again from its start: the field was cut back to its first words.
 */
internal class LiveTextStabiliser {
    /** What the person sees. */
    var shown = ""
        private set

    /** How often shorter text was held back when it came, and how often it was shown in the end: counts, never text. */
    var held = 0
        private set
    var applied = 0
        private set

    /** The recogniser's text now; [shown] when nothing is held back. */
    private var latest = ""
    private var pending = false
    private var pendingAnswer = 0L
    private var pendingAtMs = 0L
    private var answer = 0L
    private var lastWasFinal = false
    private var catchUpUntilMs = 0L
    /** The longest text the new link has sent ([restarted]): while it still grows, its time starts again. */
    private var catchUpBest = 0

    /** The counts were sent: they start again. */
    fun counted() {
        held = 0
        applied = 0
    }

    fun reset() {
        counted()
        shown = ""
        latest = ""
        pending = false
        lastWasFinal = false
        catchUpUntilMs = 0L
    }

    /**
     * The recogniser's whole text is [text] after a message ([partial]: a «partial» one). Returns what to show.
     */
    fun offer(text: String, partial: Boolean, nowMs: Long): String {
        if (!(partial && lastWasFinal)) answer++
        lastWasFinal = !partial
        latest = text
        if (!shrinks(shown, text)) return show(text)
        if (!pending) {
            hold(nowMs)
            return shown
        }
        if (catchUpUntilMs != 0L && text.trimEnd().length > catchUpBest) {
            // The new link is still on its way through the recording: the time alone never cuts the words.
            catchUpBest = text.trimEnd().length
            catchUpUntilMs = nowMs + CATCH_UP_MS
        }
        if (answer == pendingAnswer || !partial || nowMs < catchUpUntilMs) return shown
        applied++
        return show(text)
    }

    /**
     * The link is alive and sent no other words ([ServerMessage.Progress]; the server sends no message for an answer of
     * the recogniser with no words in it): shorter text held back for [SETTLE_MS] stands. True when [shown] changed.
     * Never an empty text: a new link that has sent no words yet has nothing to show.
     */
    fun tick(nowMs: Long): Boolean {
        if (!pending || latest.isBlank() || nowMs < catchUpUntilMs || nowMs - pendingAtMs < SETTLE_MS) return false
        applied++
        show(latest)
        return true
    }

    /**
     * A new link takes the recording and hears it again from its start: the words shown stay until its text is as long,
     * or has not grown for [CATCH_UP_MS]. Its shorter text shown then counts in [applied].
     */
    fun restarted(nowMs: Long) {
        lastWasFinal = false
        latest = ""
        catchUpBest = 0
        if (shown.isBlank()) return
        if (!pending) hold(nowMs)
        catchUpUntilMs = nowMs + CATCH_UP_MS
    }

    private fun hold(nowMs: Long) {
        pending = true
        pendingAnswer = answer
        pendingAtMs = nowMs
        held++
    }

    private fun show(text: String): String {
        shown = text
        pending = false
        catchUpUntilMs = 0L
        return text
    }

    companion object {
        /** A link that stays alive this long with shorter text held back has confirmed it ([tick]). */
        const val SETTLE_MS = 800L

        /** How long the words of a lost link stay after the new one's text last grew ([restarted]). */
        const val CATCH_UP_MS = 8_000L

        /**
         * [to] has fewer words than [from], or is [from] with letters cut from its end. Spaces at the end do not count.
         * A changed word, of more or fewer letters, is no shrink.
         */
        fun shrinks(from: String, to: String): Boolean {
            val a = from.trimEnd()
            val b = to.trimEnd()
            return words(b) < words(a) || (b.length < a.length && a.startsWith(b))
        }

        private fun words(text: String): Int {
            var n = 0
            var inWord = false
            for (c in text) {
                val space = c.isWhitespace()
                if (!space && !inWord) n++
                inWord = !space
            }
            return n
        }
    }
}
