package app.getmirza.qalam

import java.util.concurrent.Executor

/**
 * «صدای من» in online dictation too (owner, 15 Dec 2026: «اگه مدلش موجود بود هم رو آنلاین اعمال شه و هم رو آفلاین»).
 *
 * The audio still goes to the server as it is. Beside it, the phone cuts the same audio at pauses and asks [gate],
 * off the audio's thread ([judge]), whether each phrase is someone else's. The server's final text carries each piece's
 * time ([ServerMessage.Final.pieces], ms from the link's first audio); a word whose middle falls in a phrase of someone
 * else is left out. Nothing of the voice leaves the phone.
 *
 * A final waits for the answer on its time, at most [waitMs]; then it goes with what is known, and a word with no answer
 * is kept (as offline: a missed word of the owner is worse than a TV word written). Partials are not held: the live
 * line shows the held text and the partial, so speaking is still seen at once. Messages leave in the order they came.
 * When words were left out, the end's task id is dropped, so the cleanup cleans the text the person sees and not the
 * server's whole raw text.
 */
class OnlineVoiceFilter(
    private val gate: VoiceGate,
    private val judge: Executor,
    private val out: (ServerMessage) -> Unit,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
    /** Runs [pump] again after the given ms, so a held final leaves by [waitMs] even when nothing else comes. */
    private val later: (Long, () -> Unit) -> Unit,
    private val waitMs: Long = WAIT_MS,
    /** The end waits less: the dictation's own end wait must not run out first (review, 15 Dec 2026). */
    private val endWaitMs: Long = END_WAIT_MS,
    private val sampleRate: Int = 16_000,
) {
    private val cutter = SegmentCutter(sampleRate)
    private val lock = Any()

    /** Phrases of someone else, in ms. */
    private val others = ArrayList<LongRange>()
    /** Starts (ms) of phrases cut and not yet answered. */
    private val asked = sortedSetOf<Long>()
    private val held = ArrayDeque<Pair<ServerMessage, Long>>()
    private var ended = false

    var judged = 0; private set
    var droppedPhrases = 0; private set
    var droppedWords = 0; private set

    /** On the audio's thread: every piece the link sends. */
    fun feed(buffer: ByteArray, length: Int) {
        val phrases = synchronized(lock) { if (ended) emptyList() else cutter.feedTimed(buffer, length) }
        phrases.forEach { (start, pcm) -> ask(start, pcm) }
    }

    private fun ask(startSample: Long, pcm: ShortArray) {
        val start = startSample * 1000 / sampleRate
        val end = start + pcm.size * 1000L / sampleRate
        synchronized(lock) { asked += start }
        judge.execute {
            val other = gate.drops(pcm)
            synchronized(lock) {
                asked -= start
                judged++
                if (other) { others += start..end; droppedPhrases++ }
            }
            pump()
        }
    }

    /** On the link's thread: every message from the server. */
    fun onMessage(message: ServerMessage) {
        // How much audio the server heard: about the link, not the words, so it is never held.
        if (message is ServerMessage.Progress) return out(message)
        if (message is ServerMessage.Finished) {
            // The open phrase is the last one: it is asked now.
            val last = synchronized(lock) { ended = true; cutter.flushTimed() }
            last?.let { (start, pcm) -> ask(start, pcm) }
        }
        synchronized(lock) {
            if (message is ServerMessage.Partial && held.isNotEmpty()) {
                // The live line: what waits, then what is being said. Sent under the lock, so a final released by an
                // answer cannot come between (review, 15 Dec 2026: the held text was shown twice).
                out(ServerMessage.Partial(held.joinToString("") { (it.first as? ServerMessage.Final)?.text.orEmpty() } + message.text))
                return
            }
            held.addLast(message to now())
        }
        pump()
        if (synchronized(lock) { held.isNotEmpty() }) later(if (message is ServerMessage.Finished) endWaitMs else waitMs) { pump() }
    }

    /**
     * The link closed right after its end (the server closes at once): [then] runs once everything held has left, or
     * after [endWaitMs]; the last phrase's answer is not cut off (review, 15 Dec 2026).
     */
    fun closeAfter(then: () -> Unit) {
        val now = synchronized(lock) { if (held.isEmpty()) true else { closing = then; false } }
        if (now) then() else later(endWaitMs) { release() }
    }

    private var closing: (() -> Unit)? = null

    /** ms up to which every phrase is answered. */
    private fun answeredUntil(): Long {
        val open = cutter.openStart()?.let { it * 1000 / sampleRate }
        val fed = if (ended) Long.MAX_VALUE else cutter.fed() * 1000 / sampleRate
        return minOf(open ?: fed, asked.firstOrNull() ?: Long.MAX_VALUE)
    }

    /** Sends every held message whose answer is in, or that waited [waitMs]; in order. */
    fun pump() {
        synchronized(lock) {
            while (true) {
                val (message, at) = held.firstOrNull() ?: return drained()
                val waited = now() - at >= if (message is ServerMessage.Finished) endWaitMs else waitMs
                val ready = when (message) {
                    is ServerMessage.Final -> message.pieces == null || (message.pieces.maxOfOrNull { it.endMs } ?: 0) <= answeredUntil()
                    is ServerMessage.Finished -> asked.isEmpty()
                    else -> true
                }
                if (!ready && !waited) return
                held.removeFirst()
                out(filtered(message))
            }
        }
    }

    /** The link failed or closed: everything held leaves now, with what is known. */
    fun release() {
        synchronized(lock) {
            while (true) out(filtered(held.removeFirstOrNull()?.first ?: break))
            drained()
        }
    }

    /** Under the lock, nothing held: a close that waited goes on. */
    private fun drained() { closing?.let { closing = null; it() } }

    private fun filtered(message: ServerMessage): ServerMessage = when (message) {
        is ServerMessage.Final -> {
            val pieces = message.pieces
            if (pieces == null || others.isEmpty()) message
            else {
                val words = words(pieces)
                val kept = words.filterNot { w -> val mid = (w.first().startMs + w.last().endMs) / 2; others.any { mid in it } }
                if (kept.size == words.size) message
                else {
                    droppedWords += words.size - kept.size
                    ServerMessage.Final(clean(kept.joinToString("") { w -> w.joinToString("") { it.text } }), kept.flatten().ifEmpty { null })
                }
            }
        }
        // The cleanup would otherwise clean the server's whole text, the left-out words too.
        is ServerMessage.Finished -> if (droppedWords > 0) ServerMessage.Finished(null) else message
        else -> message
    }

    companion object {
        /** Long enough for a phrase to close at a pause (0.7 s) and be answered; short enough not to be felt much. */
        const val WAIT_MS = 2_500L
        const val END_WAIT_MS = 1_000L

        /** The pieces in words: a piece that starts with a space starts a word. */
        fun words(pieces: List<TimedPiece>): List<List<TimedPiece>> {
            val out = ArrayList<MutableList<TimedPiece>>()
            for (p in pieces) if (out.isEmpty() || p.text.startsWith(" ")) out += mutableListOf(p) else out.last() += p
            return out
        }

        /** As the server cleans Soniox text: control tokens out. */
        fun clean(text: String): String = text.replace(Regex("<[^>]+>|\\[[^\\]]+\\]"), "")
    }
}
