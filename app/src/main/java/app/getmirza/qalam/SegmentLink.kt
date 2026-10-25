package app.getmirza.qalam

import java.io.File
import java.io.FileOutputStream

/** Local copy of recorded PCM; the source of truth when the socket is gone. */
interface AudioSpool {
    val size: Long
    fun append(bytes: ByteArray, len: Int)
    fun replay(sink: (ByteArray, Int) -> Unit)
    /** Flushes and closes; the recorded audio stays on disk. */
    fun close()
    fun clear()
}

/** Append-only file on disk, so a long meeting never has to fit in memory. */
class FileSpool(val file: File) : AudioSpool {
    private var out: FileOutputStream? = null

    override val size: Long get() = file.length()

    @Synchronized
    override fun append(bytes: ByteArray, len: Int) {
        val stream = out ?: FileOutputStream(file, true).also { out = it }
        stream.write(bytes, 0, len)
    }

    @Synchronized
    override fun replay(sink: (ByteArray, Int) -> Unit) {
        if (!file.exists()) return
        file.inputStream().use { input ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                sink(buf, n)
            }
        }
    }

    @Synchronized
    override fun close() {
        out?.run { flush(); fd.sync(); close() }
        out = null
    }

    @Synchronized
    override fun clear() {
        out?.close()
        out = null
        file.delete()
    }
}

/**
 * One realtime socket with local recording underneath, for long segments.
 *
 * Every frame is written to the [spool] first. On socket failure the link
 * reconnects and replays the spool, up to [maxAttempts] connection failures in
 * total; then it stays [localOnly] and keeps spooling so the caller can send the
 * audio for batch transcription. Callbacks from replaced sessions are dropped.
 * [post] must run its block on the thread that owns this link's state.
 */
class SegmentLink(
    private val open: (RealtimeListener) -> RealtimeSession,
    private val spool: AudioSpool,
    private val post: (() -> Unit) -> Unit,
    private val onMessage: (ServerMessage) -> Unit,
    private val onRestart: () -> Unit,
    private val onLocalOnly: () -> Unit,
    private val maxAttempts: Int = 3,
) {
    private val lock = Any()
    @Volatile var localOnly = false
        private set
    @Volatile private var session: RealtimeSession? = null
    @Volatile private var ending = false
    private var generation = 0
    private var attempts = 0

    fun start() {
        synchronized(lock) { session = openSession() }
    }

    /** Any thread (microphone). */
    fun send(frame: ByteArray, len: Int) {
        synchronized(lock) {
            spool.append(frame, len)
            if (!localOnly) session?.sendAudio(frame, len)
        }
    }

    /** Asks the server to finish; a failure after this falls back to batch instead of reconnecting. */
    fun end() {
        ending = true
        session?.end()
    }

    fun cancel() {
        synchronized(lock) {
            generation++
            session?.cancel()
            session = null
        }
    }

    private fun openSession(): RealtimeSession {
        val mine = ++generation
        return open(object : RealtimeListener {
            override fun onOpen() = Unit
            override fun onMessage(message: ServerMessage) {
                post { if (mine == generation) this@SegmentLink.onMessage(message) }
            }
            override fun onFailure(error: Throwable) {
                post { if (mine == generation) handleFailure(error) }
            }
        })
    }

    private fun handleFailure(error: Throwable) {
        attempts++
        session?.cancel()
        val giveUp = ending || attempts >= maxAttempts || spool.size > REPLAY_LIMIT_BYTES ||
            (error is ApiException && error.code == 401)
        if (giveUp) {
            synchronized(lock) {
                generation++
                session = null
                localOnly = true
            }
            onLocalOnly()
            return
        }
        onRestart()
        synchronized(lock) {
            val fresh = openSession()
            session = fresh
            spool.replay { b, n -> fresh.sendAudio(b.copyOf(n), n) }
        }
    }

    companion object {
        /** About two minutes of 16 kHz PCM16; OkHttp drops a socket whose send queue passes 16 MiB. */
        const val REPLAY_LIMIT_BYTES = 4L * 1024 * 1024
    }
}
