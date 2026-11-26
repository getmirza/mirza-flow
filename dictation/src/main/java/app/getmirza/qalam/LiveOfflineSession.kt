package app.getmirza.qalam

import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** A speech model on the phone that can decode while the user speaks ([LiveStream]). */
interface LiveDecoder {
    fun isLive(): Boolean
    fun openLive(): LiveStream
    /** The language of the loaded model; null when unknown. */
    val modelLanguage: String? get() = null
}

/**
 * Offline dictation with a streaming model (owner, 16 Nov: live text offline too). Unlike [OfflineSession], which
 * decodes each phrase again for every preview, each piece of audio here is decoded once, as it arrives, so the text
 * keeps up with the speaker even on a slow phone, and little is left to decode when the user stops.
 *
 * To the rest of the app it is the same session: audio in, partial and final text out, then "finished". At each
 * pause ([SegmentCutter]) the phrase so far becomes final text and a fresh stream starts, so a long dictation never
 * holds one ever-growing stream. All model calls run on one worker thread, in order.
 */
class LiveOfflineSession(
    private val decoder: LiveDecoder,
    private val listener: RealtimeListener,
    private val worker: ExecutorService = Executors.newSingleThreadExecutor { Thread(it, "mirza-offline-live") },
    // A phrase is closed at a pause; only a very long run of speech without one is closed at a minute, since closing
    // mid-speech can split a word.
    private val cutter: SegmentCutter = SegmentCutter(maxSegmentMs = 60_000),
) : RealtimeSession() {
    @Volatile private var cancelled = false
    @Volatile private var ended = false
    /** Touched only on [worker]. */
    private var live: LiveStream? = null
    private var shown = ""
    /** The language of the model this session's stream runs on (a replaced model ends the stream with an error). */
    @Volatile private var language: String? = null

    init {
        worker.execute {
            try {
                live = decoder.openLive()
                language = decoder.modelLanguage
                if (!cancelled) listener.onOpen()
            } catch (e: Throwable) {
                if (!cancelled) listener.onFailure(e)
            }
        }
    }

    override fun sendAudio(buffer: ByteArray, length: Int) {
        if (cancelled || ended) return
        // The cutter only tells where the pauses are; the audio itself goes to the model as it comes.
        val pause = cutter.feed(buffer, length).isNotEmpty()
        val samples = FloatArray(length / 2) { i ->
            ((buffer[2 * i].toInt() and 0xFF) or (buffer[2 * i + 1].toInt() shl 8)).toShort() / 32768f
        }
        run {
            val stream = live ?: return@run
            stream.accept(samples)
            if (pause) finishPhrase(stream) else showPartial(stream.text())
        }
    }

    override fun end() {
        if (cancelled || ended) return
        ended = true
        worker.execute {
            try {
                live?.let { finishPhrase(it, last = true) }
                if (!cancelled) listener.onMessage(ServerMessage.Finished(null))
            } catch (e: Throwable) {
                if (!cancelled) listener.onFailure(e)
            } finally {
                live?.let { runCatching { it.close() } }
                live = null
            }
            worker.shutdown()
        }
    }

    override fun cancel() {
        cancelled = true
        try {
            worker.execute {
                live?.let { runCatching { it.close() } }
                live = null
            }
            worker.shutdown()
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            // Already finished.
        }
    }

    override fun queuedBytes(): Long = 0

    /** The last words are decoded after the user stops; on a slow phone that can take a moment. */
    override val finishGraceMs: Long get() = 20_000
    override val onDevice: Boolean get() = true
    override val modelLanguage: String? get() = language

    /** Runs [block] on the worker unless the session is over; a model failure ends the dictation with an error. */
    private fun run(block: () -> Unit) {
        try {
            worker.execute {
                if (cancelled) return@execute
                try {
                    block()
                } catch (e: Throwable) {
                    if (!cancelled) listener.onFailure(e)
                }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            // Audio after the end: nothing to do.
        }
    }

    private fun showPartial(raw: String) {
        val text = PersianItn.convert(raw)
        if (text == shown) return
        shown = text
        listener.onMessage(ServerMessage.Partial(text))
    }

    /** Makes the phrase so far final text and, unless it is the [last], opens a fresh stream for the next one. */
    private fun finishPhrase(stream: LiveStream, last: Boolean = false) {
        val text = PersianItn.convert(stream.finish())
        runCatching { stream.close() }
        live = null
        shown = ""
        if (text.isNotEmpty()) listener.onMessage(ServerMessage.Final("$text ")) else listener.onMessage(ServerMessage.Partial(""))
        if (!last && !cancelled) live = decoder.openLive()
    }
}
