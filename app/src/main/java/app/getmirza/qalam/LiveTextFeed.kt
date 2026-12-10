package app.getmirza.qalam

import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Sends the audio of a recording to the live transcription, so the recording page can show a
 * draft of what is being said.
 *
 * It is a draft and nothing more. Whatever goes wrong here (no network, no credit, the server
 * closing the connection) only stops the draft. The recording is written to disk by another
 * path and is never touched by this class. That is why every call is guarded and why a link that
 * cannot keep up is left behind.
 *
 * The server may make the final text from these links (owner, 15 Nov). So each socket is one
 * unbroken stretch of the recording with its own id, and [onLink] is told where it began. Whatever
 * falls between two links is transcribed from the uploaded file.
 */
class LiveTextFeed internal constructor(
    /** Opens one live link: the listener, the recording's attempt id, its mode and the link's id. */
    private val open: (RealtimeListener, String?, String?, String?) -> RealtimeSession,
    /**
     * The recording's attempt id (owner, 13 Nov): sent on every live link, also after a reconnect, and on the file
     * transcription, so the server charges the recording once. A reconnect sends only new audio, so the links are
     * [ATTEMPT_SEGMENTS]. Null: charged as before.
     */
    private val attemptId: String?,
    private val backoff: (Int) -> Long = ::backoffMs,
    /** A link opened and has audio: its id and where in the recording that audio begins. */
    private val onLink: (linkId: String, startMs: Long) -> Unit = { _, _ -> },
    /** Called from a background thread: the draft so far, and a short note when the draft cannot continue (else null). */
    private val onUpdate: (text: String, note: String?) -> Unit,
) {
    constructor(
        api: MirzaApi,
        languageHints: List<String>,
        attemptId: String?,
        onLink: (linkId: String, startMs: Long) -> Unit,
        onUpdate: (text: String, note: String?) -> Unit,
    ) : this(
        open = { listener, id, mode, linkId -> api.openRealtime(MicRecorder.SAMPLE_RATE, listener, languageHints, id, mode, linkId = linkId) },
        attemptId = attemptId,
        onLink = onLink,
        onUpdate = onUpdate,
    )

    private val words = TranscriptAccumulator()
    private val timer = Executors.newSingleThreadScheduledExecutor { Thread(it, "mirza-live-text").apply { isDaemon = true } }

    /** One socket. [startMs] is set by its first audio; it is journaled once the socket has also opened. */
    private inner class Link(val number: Int) {
        val id: String? = attemptId?.let { UUID.randomUUID().toString() }
        @Volatile var session: RealtimeSession? = null
        private var opened = false
        private var startMs: Long? = null
        private var told = false

        @Synchronized fun opened() { opened = true; tell() }

        @Synchronized fun sent(atMs: Long) { if (startMs == null) { startMs = atMs; tell() } }

        @Synchronized fun hasOpened() = opened

        private fun tell() {
            val at = startMs ?: return
            val linkId = id ?: return
            if (!opened || told) return
            told = true
            runCatching { onLink(linkId, at) }
        }
    }

    @Volatile private var link: Link? = null
    @Volatile private var stopped = false
    @Volatile private var gaveUp = false

    // Both are guarded by `this`. Each connection gets a number; a message from an older one (for
    // example the "cancelled" report after we closed it ourselves) is ignored.
    private var failures = 0
    private var connection = 0

    fun start() = connect()

    /** Called for every block of microphone audio, [startMs] into the recording. Never blocks and never throws. */
    fun feed(pcm: ByteArray, size: Int, startMs: Long) {
        val current = link ?: return
        val session = current.session ?: return
        runCatching {
            // A block that is skipped would move everything after it, so a slow link ends and a new one begins.
            if (session.queuedBytes() > MAX_QUEUED_BYTES) return retire(current)
            session.sendAudio(pcm, size)
            current.sent(startMs)
        }
    }

    /** Ends the draft: asks the server for the last words, then closes. */
    fun stop() {
        stopped = true
        val current = link?.session
        if (current == null) {
            timer.shutdown()
            return
        }
        runCatching { current.end() }
        timer.schedule({ runCatching { current.cancel() } }, CLOSE_AFTER_MS, TimeUnit.MILLISECONDS)
        timer.shutdown() // the delayed close above still runs
    }

    // ---- Connection -------------------------------------------------------------------------

    private fun connect() {
        if (stopped || gaveUp) return
        val mine = Link(synchronized(this) { ++connection })
        val listener = object : RealtimeListener {
            override fun onOpen() {
                mine.opened()
                if (!isCurrent(mine.number)) return
                synchronized(this@LiveTextFeed) { failures = 0 }
                publish(null)
            }

            override fun onMessage(message: ServerMessage) {
                if (!isCurrent(mine.number)) return
                if (message is ServerMessage.Error) return lost(mine.number, ApiException(if (message.noCredit) 402 else 0, message.detail))
                synchronized(words) { words.apply(message) }
                publish(null)
            }

            override fun onFailure(error: Throwable) = lost(mine.number, error)

            override fun onClosed() = lost(mine.number, java.io.IOException("connection closed"))
        }
        mine.session = open(listener, attemptId, attemptId?.let { ATTEMPT_SEGMENTS }, mine.id)
        link = mine
        // stop() may have run while the connection was being opened; then this one must not stay open.
        if (stopped) { runCatching { mine.session?.cancel() }; link = null }
    }

    @Synchronized private fun isCurrent(id: Int) = id == connection

    private fun lost(id: Int, error: Throwable) {
        val attempt = synchronized(this) {
            if (stopped || gaveUp || id != connection) return
            connection++ // from now on, anything the old connection still reports is ignored
            ++failures
        }
        runCatching { link?.session?.cancel() }
        link = null
        val fatal = giveUpNote(error)
        if (fatal != null) {
            gaveUp = true
            publish(fatal)
            return
        }
        reconnect(attempt)
    }

    /** The network cannot keep up: let this link send what it has, and carry on with a new one. */
    private fun retire(old: Link) {
        synchronized(this) {
            if (stopped || gaveUp || old.number != connection) return
            connection++
        }
        link = null
        val session = old.session ?: return
        if (old.hasOpened()) {
            runCatching { session.end() }
            runCatching { timer.schedule({ runCatching { session.cancel() } }, RETIRE_CLOSE_MS, TimeUnit.MILLISECONDS) }
        } else {
            runCatching { session.cancel() }
        }
        reconnect(1)
    }

    private fun reconnect(attempt: Int) {
        // A space marks the gap, so the words before and after the break do not run together.
        synchronized(words) { words.apply(ServerMessage.Final(" ")) }
        publish(tr("در حال اتصال دوباره…", "Reconnecting…"))
        runCatching { timer.schedule({ runCatching { connect() } }, backoff(attempt), TimeUnit.MILLISECONDS) }
    }

    private fun publish(note: String?) {
        val draft = synchronized(words) { words.liveText }
        onUpdate(tail(draft), note)
    }

    companion object {
        internal const val MAX_QUEUED_BYTES = 4_000_000L
        private const val RETIRE_CLOSE_MS = 60_000L
        private const val CLOSE_AFTER_MS = 2_000L
        private const val TAIL_CHARS = 1_200

        /** Wait before the n-th reconnect: 2 s, 4 s, 8 s … never more than 30 s. */
        fun backoffMs(failures: Int): Long = minOf(30_000L, 2_000L shl (failures - 1).coerceIn(0, 4))

        /** A note for errors that retrying cannot fix (sign-in, credit, service off); null when a retry makes sense. */
        fun giveUpNote(error: Throwable): String? = when ((error as? ApiException)?.code) {
            401 -> tr("برای متن زنده دوباره وارد حساب میرزا شوید؛ ضبط ادامه دارد.", "Sign in to Mirza again for live text; the recording continues.")
            402 -> tr("اعتبار برای متن زنده کافی نیست؛ ضبط ادامه دارد.", "Not enough credit for live text; the recording continues.")
            403 -> tr("متن زنده فعلاً در دسترس نیست؛ ضبط ادامه دارد.", "Live text isn't available right now; the recording continues.")
            else -> null
        }

        /** The page shows only the end of the draft; the whole text comes after the recording. */
        fun tail(draft: String): String =
            if (draft.length <= TAIL_CHARS) draft else "…" + draft.takeLast(TAIL_CHARS).substringAfter(' ')
    }
}
