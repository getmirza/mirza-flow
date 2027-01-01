package app.getmirza.qalam

/**
 * Online dictation that never waits for the internet (owner, 1 Jan 2027: «همیشه مسیر پیاده‌سازی صوتی لوکال را فعال کنیم و
 * ازش استفاده کنیم. تجربه‌ی کاری وقتی اینترنت اختلال دارد خیلی بد است»).
 *
 * The phone's live model and the server hear the same recording. The words the person sees come from the phone. After
 * the stop the server's text is the result when it comes in time; else the phone's is. Nothing that goes wrong with
 * the server reaches the person: a lost or stalled link is opened again from the last word heard for sure, and then left.
 *
 * To [DictationController] it is a session on the phone ([onDevice]) until the server's text was taken. The phone's text is
 * sent as one growing partial text, and the text taken as the only final one, so the two are never mixed.
 */
class PhoneFirstSession(
    openPhone: (RealtimeListener) -> RealtimeSession,
    /** [again]: an earlier link of this recording failed. */
    private val openServer: (listener: RealtimeListener, again: Boolean) -> RealtimeSession,
    private val listener: RealtimeListener,
    /**
     * Runs a block after some ms on one thread of its own, in order. The server's events come through it too: a link may
     * hold a lock of its own while it tells one, and this session calls the link with [lock] held.
     */
    private val later: (Long, () -> Unit) -> Unit,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
    /** The server's link stalled: the next one should go another way. */
    private val serverPoor: (String) -> Unit = {},
    /** The phone's engine failed. */
    private val phoneFailed: () -> Unit = {},
    /** Called once, just before the text taken is sent. */
    private val settled: (Outcome) -> Unit = {},
    /** Called once instead of [settled] when it ends with no text taken: cancelled, or neither side had one. */
    private val abandoned: (Outcome) -> Unit = {},
) : RealtimeSession() {
    /** How a dictation ended: whose text was taken and why. Numbers and the app's own words, never text. */
    class Outcome(
        val server: Boolean, val why: String, val waitedMs: Long, val phoneMs: Long?, val serverMs: Long?,
        val phoneWords: Int, val serverWords: Int, val links: Int, val noCredit: Boolean,
    )

    private enum class Side { RUNNING, DONE, DEAD }

    private val lock = Any()
    private val phoneText = TranscriptAccumulator()
    private var phoneState = Side.RUNNING
    private var phoneDoneAt = 0L
    private var serverText = TranscriptAccumulator()
    private var serverState = Side.RUNNING
    private var serverDoneAt = 0L
    private var serverWhy = ""
    private var serverTask: String? = null
    private var noCredit = false
    private var server: RealtimeSession? = null
    /** A late call of an earlier link is not heard. */
    private var link = 0
    private var aliveAt = now()
    private var answered = false
    private var heardMs = 0L

    /** The recording from [soundFrom] (bytes) on, for a new link; null once it is too long to send again. */
    private var sound: MutableList<ByteArray>? = mutableListOf()
    private var soundFrom = 0L
    private var soundBytes = 0L

    /**
     * What earlier links heard for sure, the word after it, and the ms it begins at. The recogniser takes sound at the
     * speed of speech, so a new link goes on from there ([DictationController] does the same); the whole recording
     * again would be far too late.
     */
    private var carried = ""
    private var carriedWord = ""
    private var fromMs = 0L
    /** Where in the recording the audio of the link in use begins. */
    private var linkFromMs = 0L
    /** The last cut the sound was trimmed at ([trim]), in ms of the recording: the link may give none later. */
    private var sure: TranscriptAccumulator.Cut? = null
    private var ended = false
    private var endedAt = 0L
    private var hurried = false
    private var over = false
    @Volatile private var serverTaken = false

    private val phone: RealtimeSession

    init {
        synchronized(lock) { openLink() }
        phone = openPhone(object : RealtimeListener {
            override fun onOpen() = listener.onOpen()
            override fun onMessage(message: ServerMessage) = synchronized(lock) { fromPhone(message) }
            override fun onFailure(error: Throwable) = synchronized(lock) { phoneLost(error) }
        })
    }

    override val onDevice: Boolean get() = !serverTaken
    override val model: OfflineModelInfo? get() = if (serverTaken) null else phone.model
    override val finishGraceMs: Long get() = phone.finishGraceMs
    override val betterTextFollows: Boolean get() = true
    override fun queuedBytes(): Long = 0

    override fun sendAudio(buffer: ByteArray, length: Int) {
        phone.sendAudio(buffer, length)
        synchronized(lock) {
            if (over || ended) return
            soundBytes += length
            val kept = sound
            if (kept != null) {
                kept += buffer.copyOf(length)
                if (soundBytes - soundFrom > DictationController.REPLAY_LIMIT_BYTES) trim()
            }
            if (serverState != Side.RUNNING) return
            server?.sendAudio(buffer, length)
            if (stalled()) {
                serverPoor("stalled")
                serverLost("stalled")
            }
        }
    }

    override fun end() {
        phone.end()
        synchronized(lock) {
            if (over || ended) return
            ended = true
            endedAt = now()
            if (serverState == Side.RUNNING) {
                if (server == null) openLink() // a lost link's pause: the little that is left may still come in time
                server?.end()
            }
            sound = null
            settle()
            if (!over) look()
        }
    }

    /** The person sees no text in the field while they wait ([DictationController]): the wait for the better one is short. */
    override fun hurry() = synchronized(lock) { hurried = true }

    override fun cancel() {
        synchronized(lock) {
            if (!over) abandoned(outcome(false, if (ended) "cancelled_waiting" else "cancelled"))
            over = true
            sound = null
            server?.cancel()
        }
        phone.cancel()
    }

    private fun fromPhone(message: ServerMessage) {
        if (over || phoneState != Side.RUNNING) return
        when (message) {
            is ServerMessage.Partial, is ServerMessage.Final -> {
                phoneText.apply(message)
                listener.onMessage(ServerMessage.Partial(phoneText.liveText))
            }
            is ServerMessage.Finished -> {
                phoneState = Side.DONE
                phoneDoneAt = now()
                settle()
            }
            else -> Unit
        }
    }

    private fun phoneLost(error: Throwable) {
        if (over || phoneState != Side.RUNNING) return
        phoneState = Side.DEAD
        phoneDoneAt = now()
        phoneFailed()
        // While the person speaks, the controller goes on with the server alone and the whole recording.
        if (!ended) giveUp("phone_failed", error) else settle()
    }

    private fun openLink() {
        val from = (fromMs - DictationController.WARM_MS).coerceAtLeast(0)
        // The sound from there on is gone: a link without it would give a part of the text for the whole.
        if (link > 0 && (sound == null || bytesAt(from) < soundFrom)) {
            serverState = Side.DEAD
            return settle()
        }
        sure = null
        val mine = ++link
        aliveAt = now()
        answered = false
        heardMs = 0L
        linkFromMs = from
        serverText = TranscriptAccumulator().apply { startFrom(carried, fromMs - linkFromMs) }
        fun heard(block: () -> Unit) = later(0) { synchronized(lock) { if (mine == link && server != null && !over && serverState == Side.RUNNING) block() } }
        val fresh = openServer(object : RealtimeListener {
            override fun onOpen() = heard { aliveAt = now() }
            override fun onMessage(message: ServerMessage) = heard { fromServer(message) }
            override fun onFailure(error: Throwable) = heard { serverLost(UserErrors.code(error)) }
            override fun onClosed() = heard { serverLost("closed") }
        }, mine > 1)
        server = fresh
        soundAfter(linkFromMs).forEach { fresh.sendAudio(it, it.size) }
    }

    private fun soundAfter(ms: Long): List<ByteArray> {
        var skip = (bytesAt(ms) - soundFrom).coerceAtLeast(0)
        return sound.orEmpty().mapNotNull { piece ->
            val from = minOf(skip, piece.size.toLong()).toInt()
            skip -= from
            if (from == 0) piece else if (from == piece.size) null else piece.copyOfRange(from, piece.size)
        }
    }

    private fun bytesAt(ms: Long) = ms * DictationController.BYTES_PER_SECOND / 1000 / 2 * 2

    /** What the link in use heard for sure is kept: the next one goes on after it. */
    private fun carry() {
        (cutNow() ?: sure)?.let {
            carried = it.text
            carriedWord = it.word
            fromMs = it.atMs
        }
    }

    private fun cutNow() = serverText.cut()?.let { TranscriptAccumulator.Cut(it.text, it.word, linkFromMs + it.atMs) }

    /** A long recording: only the sound a new link would need stays. */
    private fun trim() {
        cutNow()?.let { sure = it }
        val fromHere = ((sure?.atMs ?: fromMs) - DictationController.WARM_MS).coerceAtLeast(0)
        val from = bytesAt(fromHere)
        if (soundBytes - from > DictationController.REPLAY_LIMIT_BYTES / 2) { sound = null; return }
        sound = soundAfter(fromHere).toMutableList()
        soundFrom = maxOf(soundFrom, from)
    }

    /** The server's text: what earlier links heard, then this one's; nothing more heard: the last word was there all the same. */
    private fun better() = if (carried.isEmpty() || serverText.hasNew) serverText.liveText else "$carried $carriedWord"

    private fun fromServer(message: ServerMessage) {
        aliveAt = now()
        when (message) {
            is ServerMessage.Partial, is ServerMessage.Final -> {
                serverText.apply(message)
                // Without times the words of the warm-up cannot be told from the new ones ([TranscriptAccumulator.untimed]).
                if (serverText.untimed) {
                    carried = ""
                    fromMs = 0L
                    serverText.reset()
                    if (soundFrom > 0) sound = null
                    serverLost("untimed")
                }
            }
            is ServerMessage.Progress -> {
                answered = true
                heardMs = message.receivedMs
            }
            // How it is paid: the person is told as in any online dictation.
            is ServerMessage.Session -> listener.onMessage(message)
            is ServerMessage.Finished -> if (!ended) serverLost("ended") else {
                serverState = Side.DONE
                serverDoneAt = aliveAt
                // The task has the tidied parts of its own link only.
                serverTask = message.taskUid.takeIf { carried.isEmpty() }
                settle()
            }
            is ServerMessage.Error -> {
                noCredit = message.noCredit
                serverLost(if (message.noCredit) "no_credit" else "error")
            }
            ServerMessage.Unknown -> Unit
        }
    }

    /** The same rule as [DictationController]'s: the server says nothing while the sound goes on. */
    private fun stalled(): Boolean {
        val stallMs = server?.stallMs ?: return false
        val limit = if (answered) stallMs else maxOf(stallMs, DictationController.FIRST_PROGRESS_MS)
        return now() - aliveAt > limit && soundBytes * 1000 / DictationController.BYTES_PER_SECOND - linkFromMs - heardMs > stallMs
    }

    private fun serverLost(why: String) {
        server?.cancel()
        serverWhy = why
        // No credit and no account are answers, not faults of the link.
        server = null
        if (!ended && link < LINKS && sound != null && !noCredit && why != "http_401") {
            carry()
            val lost = link
            // A change of network takes a moment: three links at once would all be lost in it.
            later(RELINK_MS * link) { synchronized(lock) { if (!over && !ended && link == lost && server == null) openLink() } }
            return
        }
        serverState = Side.DEAD
        settle()
    }

    private fun look() {
        later(LOOK_MS) {
            synchronized(lock) {
                if (!over) {
                    settle()
                    if (!over) look()
                }
            }
        }
    }

    /** The server had its time after the stop: it is silent, or it is at work and still took too long. */
    private fun late(): Boolean {
        val wait = RemoteFlags.number(RemoteFlags.BETTER_TEXT_MS).toLong()
        val waited = now() - endedAt
        return if (hurried) waited >= wait / 2 else waited >= wait * 2 || (waited >= wait && now() - aliveAt >= SILENT_MS)
    }

    /** Sends the result once it is known which text is taken. */
    private fun settle() {
        if (over || !ended) return
        // A text pieced together over more than one link that has under half the phone's words lost a part of them.
        val better = better().let { it.isNotBlank() && (link == 1 || phoneState == Side.DEAD || KeptWords.count(it) * 2 >= KeptWords.count(phoneText.liveText)) }
        if (serverState == Side.DONE && better) return take(true, "server")
        if (phoneState == Side.RUNNING) return
        val hasText = phoneState == Side.DONE && phoneText.liveText.isNotBlank()
        when (serverState) {
            Side.DONE -> if (phoneState == Side.DONE) take(false, if (better().isBlank()) "server_empty" else "server_short") else giveUp("no_text", java.io.IOException("no text from either"))
            Side.DEAD -> if (hasText) take(false, serverWhy) else giveUp("no_text", java.io.IOException("no text on the phone; server $serverWhy"))
            Side.RUNNING -> if (late()) {
                if (hasText) take(false, "late") else giveUp("no_text", java.io.IOException("no text on the phone; server late"))
            }
        }
    }

    private fun take(fromServer: Boolean, why: String) {
        over = true
        serverTaken = fromServer
        val text = if (fromServer) better() else phoneText.liveText
        settled(outcome(fromServer, why))
        if (fromServer) { if (phoneState == Side.RUNNING) phone.cancel() } else server?.cancel()
        listener.onMessage(ServerMessage.Final(text))
        listener.onMessage(ServerMessage.Finished(serverTask.takeIf { fromServer }))
    }

    private fun outcome(fromServer: Boolean, why: String) = Outcome(
        fromServer, why, if (ended) now() - endedAt else 0,
        phoneMs = (phoneDoneAt - endedAt).takeIf { ended && phoneState == Side.DONE }?.coerceAtLeast(0),
        serverMs = (serverDoneAt - endedAt).takeIf { serverState == Side.DONE },
        phoneWords = KeptWords.count(phoneText.liveText), serverWords = KeptWords.count(better()), links = link, noCredit = noCredit,
    )

    /** Neither has a text: the controller's own ways take the recording ([DictationController] sends it whole). */
    private fun giveUp(why: String, error: Throwable) {
        over = true
        abandoned(outcome(false, why))
        server?.cancel()
        listener.onFailure(error)
    }

    companion object {
        /** Links to the server in one recording. */
        const val LINKS = 3
        private const val LOOK_MS = 250L
        /** The pause before the second link; twice as long before the third. */
        private const val RELINK_MS = 1_000L
        /** After the stop: a server that said nothing for this long is not about to answer. */
        private const val SILENT_MS = 2_000L
    }
}
