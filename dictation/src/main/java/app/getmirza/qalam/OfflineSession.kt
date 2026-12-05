package app.getmirza.qalam

import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/** The fixed facts of one speech model on the phone: they never change once the model is loaded. */
data class OfflineModelInfo(val id: String, val language: String)

/** The text of one decode with the model that ran it ([model] null: not known). */
data class Decoded(val text: String, val model: OfflineModelInfo?)

/** A speech model that runs on the phone. [prepare] loads it once; [decode] turns one utterance into text. */
interface OfflineDecoder {
    fun prepare()
    fun decode(samples: FloatArray): String

    /**
     * [decode] with the model that ran it. The model is read under the same lock as the decode, so a model switched
     * before or after the decode never names it (review 2 A4-3). A decoder that cannot tell gives null.
     */
    fun decodeTagged(samples: FloatArray): Decoded = Decoded(decode(samples), null)
}

/**
 * The one model behind every decode of a session, for [RealtimeSession.model]: null before the first decode, when a
 * decode's model is not known, and for good once two decodes ran on different models. [saw] runs on the worker.
 */
internal class SessionModel {
    @Volatile var model: OfflineModelInfo? = null
        private set
    private var first = true

    fun saw(decodedBy: OfflineModelInfo?) {
        model = if (first || model == decodedBy) decodedBy else null
        first = false
    }
}

/**
 * A dictation session that never touches the network. It looks like the online [RealtimeSession]
 * to the rest of the app (so the dictation state machine is unchanged): audio goes in, partial and
 * final text come out, then "finished". Audio is cut at pauses; each finished phrase is decoded
 * once and typed as final text, and the phrase being spoken is decoded about once a second as a
 * live preview. All decoding happens on one worker thread, in order.
 */
class OfflineSession(
    private val decoder: OfflineDecoder,
    private val listener: RealtimeListener,
    private val worker: ExecutorService = Executors.newSingleThreadExecutor { Thread(it, "mirza-offline-asr") },
    private val clock: () -> Long = System::currentTimeMillis,
    private val cutter: SegmentCutter = SegmentCutter(),
    /** «صدای من» (owner, 4 Dec): a closed phrase that is clearly someone else's is not written. Null: nothing is gated. */
    private val gate: VoiceGate? = null,
) : RealtimeSession() {
    @Volatile private var cancelled = false
    @Volatile private var ended = false
    private val finalsDone = AtomicInteger(0)
    @Volatile private var previewBusy = false
    private var lastPreviewAt = 0L
    private var lastPreviewMs = 0
    private val seen = SessionModel()

    init {
        worker.execute {
            try {
                decoder.prepare()
                if (!cancelled) listener.onOpen()
            } catch (e: Throwable) {
                if (!cancelled) listener.onFailure(e)
            }
        }
    }

    override fun sendAudio(buffer: ByteArray, length: Int) {
        if (cancelled || ended) return
        val finished = cutter.feed(buffer, length)
        finished.forEach { submitFinal(it) }
        if (finished.isEmpty()) maybePreview() else lastPreviewMs = 0
    }

    override fun end() {
        if (cancelled || ended) return
        ended = true
        cutter.flush()?.let { submitFinal(it) }
        worker.execute {
            if (!cancelled) listener.onMessage(ServerMessage.Finished(null))
            worker.shutdown()
        }
    }

    override fun cancel() {
        cancelled = true
        worker.shutdownNow()
    }

    override fun queuedBytes(): Long = 0

    /** The last phrase is decoded after the user stops, and a slow phone may need a while. */
    override val finishGraceMs: Long get() = 20_000
    override val onDevice: Boolean get() = true
    override val model: OfflineModelInfo? get() = seen.model

    /** Decodes on the worker and notes the model that ran this decode, before its text goes anywhere. */
    private fun decode(pcm: ShortArray): String {
        val decoded = decoder.decodeTagged(toFloats(pcm))
        seen.saw(decoded.model)
        return PersianItn.convert(decoded.text.trim())
    }

    private fun submitFinal(segment: ShortArray) {
        worker.execute {
            if (cancelled) return@execute
            try {
                val text = decode(segment)
                finalsDone.incrementAndGet()
                // Someone else's phrase is not written; its preview goes away as an empty phrase's does.
                if (text.isNotEmpty() && !gate.drops(segment)) listener.onMessage(ServerMessage.Final("$text "))
                else listener.onMessage(ServerMessage.Partial(""))
            } catch (e: Throwable) {
                if (!cancelled) listener.onFailure(e)
            }
        }
    }

    /** Decodes the phrase in progress for the live preview, unless the worker is still busy with the last one. */
    private fun maybePreview() {
        val ms = cutter.currentMs()
        val now = clock()
        if (previewBusy || ms < PREVIEW_MIN_MS || now - lastPreviewAt < PREVIEW_EVERY_MS || ms - lastPreviewMs < PREVIEW_MIN_GROWTH_MS) return
        previewBusy = true
        lastPreviewAt = now
        lastPreviewMs = ms
        val snapshot = cutter.current()
        val epoch = finalsDone.get()
        try {
            worker.execute {
                try {
                    if (cancelled) return@execute
                    val text = decode(snapshot)
                    // A phrase that was finalised meanwhile already replaced this preview.
                    if (epoch == finalsDone.get() && text.isNotEmpty()) listener.onMessage(ServerMessage.Partial(text))
                } catch (_: Throwable) {
                    // A failed preview is invisible; the final decode of the phrase reports real problems.
                } finally {
                    previewBusy = false
                }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            previewBusy = false
        }
    }

    private fun toFloats(pcm: ShortArray) = FloatArray(pcm.size) { pcm[it] / 32768f }

    private companion object {
        const val PREVIEW_MIN_MS = 800
        const val PREVIEW_EVERY_MS = 1_000L
        const val PREVIEW_MIN_GROWTH_MS = 400
    }
}
