package app.getmirza.qalam

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.TreeMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/** What the packet gateway answers: its messages from number [from] on, and the live link's close code once it ended. */
data class PacketAnswer(val from: Int, val messages: List<String>, val closed: Int?)

/** The gateway's address for one session. Every call is blocking and goes over a connection of its own. */
interface PacketWire {
    /** Packet [seq]; [end] says no sound follows. [ack]: how many messages were read. */
    fun send(seq: Int, body: ByteArray, end: Boolean, ack: Int): PacketAnswer
    /** Only asks for messages after [ack]; the gateway may hold the answer until there is one. */
    fun poll(ack: Int): PacketAnswer
    /** The app gave up: the server's place is free at once. */
    fun close()
}

/**
 * A live dictation without one long connection (owner, 28 Dec 2026): some lines stop after about 64 KB, so the sound is
 * cut into smaller packets, each over a new connection, a few at a time. The gateway (`monitoring/dictation-packets`)
 * puts them in order and speaks to the same server the live link does, so the words come back while talking.
 */
class PacketLink(
    private val listener: RealtimeListener,
    /** The first packet: the session's settings, read when it is sent. */
    private val config: () -> String,
    private val wire: PacketWire,
    private val timer: ScheduledExecutorService = TIMER,
    private val pauseMs: Long = 300,
) : RealtimeSession() {
    private class Packet(val seq: Int, val body: ByteArray, val end: Boolean)

    private val lock = Any()
    private val hear = Any()
    private val sound = ByteArrayOutputStream()
    private val waiting = ArrayDeque<Packet>()
    private var seq = 0
    private var flying = 0
    private var flyingBytes = 0L
    private var ending = false
    private var endCut = false
    private var polling = false
    private var over = false
    private var opened = false
    private var ticker: ScheduledFuture<*>? = null
    private val unread = TreeMap<Int, String>()
    private var nextMessage = 0

    /** When the server last answered, on [System.nanoTime]'s clock in ms. */
    @Volatile var answeredAtMs = nowMs()
        private set

    fun start(): PacketLink {
        synchronized(lock) {
            if (givenUp) return this
            waiting += Packet(seq++, ByteArray(0), false) // its body is written when it leaves
            ticker = timer.scheduleWithFixedDelay({ guarded { tick() } }, 0, TICK_MS, TimeUnit.MILLISECONDS)
        }
        return this
    }

    override fun sendAudio(buffer: ByteArray, length: Int) {
        onAudio?.invoke(buffer, length)
        synchronized(lock) { if (!over && !ending) sound.write(buffer, 0, length) }
    }

    /** What is late: a normal packet or two on the way is not. */
    override fun queuedBytes(): Long = synchronized(lock) {
        (sound.size() + waiting.sumOf { it.body.size.toLong() } + flyingBytes - NORMAL_BYTES).coerceAtLeast(0)
    }

    override val finishGraceMs: Long get() = 5_000
    override val stallMs: Long get() = 5_000

    override fun end() {
        synchronized(lock) { ending = true }
        runCatching { timer.execute { guarded { tick() } } }
        onEnd?.invoke()
    }

    override fun cancel() {
        super.cancel()
        if (stop()) runCatching { SENDERS.execute { runCatching { wire.close() } } }
    }

    private fun stop(): Boolean = synchronized(lock) {
        if (over) return false
        over = true
        ticker?.cancel(false)
        waiting.clear()
        sound.reset()
        true
    }

    private fun guarded(block: () -> Unit) {
        try { block() } catch (t: Throwable) { fail(t) }
    }

    /** Cuts what was recorded into packets and sends as many as may be on the way at once. */
    private fun tick() {
        val go = ArrayList<Packet>()
        var ask = false
        synchronized(lock) {
            if (over) return
            val all = sound.toByteArray()
            sound.reset()
            var at = 0
            while (at < all.size) {
                val to = minOf(at + PACKET_BYTES, all.size)
                waiting += Packet(seq++, all.copyOfRange(at, to), ending && to == all.size)
                if (ending && to == all.size) endCut = true
                at = to
            }
            if (ending && !endCut) {
                waiting += Packet(seq++, ByteArray(0), true)
                endCut = true
            }
            while (flying < AT_ONCE && waiting.isNotEmpty()) {
                val packet = waiting.removeFirst()
                flying++
                flyingBytes += packet.body.size
                go += packet
            }
            if (endCut && flying == 0 && !polling) { polling = true; ask = true }
        }
        go.forEach { SENDERS.execute { guarded { deliver(it) } } }
        if (ask) SENDERS.execute { guarded { listen() } }
    }

    private fun deliver(packet: Packet) {
        val body = if (packet.seq == 0) config().toByteArray() else packet.body
        val answer = trying { wire.send(packet.seq, body, packet.end, read()) }
        synchronized(lock) {
            flying--
            flyingBytes -= packet.body.size
        }
        heard(answer)
        tick()
    }

    /** All the sound is there: the last words are asked for until the server ends the session. */
    private fun listen() {
        while (synchronized(lock) { !over }) heard(trying { wire.poll(read()) })
    }

    private fun read() = synchronized(hear) { nextMessage }

    /** A packet that got lost goes again over a new connection; the gateway knows one it already has. */
    private fun <T> trying(call: () -> T): T {
        var tries = 0
        while (true) {
            try {
                return call()
            } catch (e: IOException) {
                if (++tries >= TRIES || synchronized(lock) { over } || (e is ApiException && e.code in 400..499 && e.code != 429)) throw e
                Thread.sleep(pauseMs)
            }
        }
    }

    /** Answers come back in any order; the listener hears the messages one by one in the server's order. */
    private fun heard(answer: PacketAnswer) = synchronized(hear) {
        if (synchronized(lock) { over }) return
        answeredAtMs = nowMs()
        if (!opened && answer.closed == null) { opened = true; listener.onOpen() }
        answer.messages.forEachIndexed { i, m -> if (answer.from + i >= nextMessage) unread[answer.from + i] = m }
        while (true) {
            val message = unread.remove(nextMessage) ?: break
            nextMessage++
            listener.onMessage(parseServerMessage(message))
        }
        val closed = answer.closed ?: return
        if (nextMessage < answer.from + answer.messages.size || !stop()) return
        when (closed) {
            4401 -> listener.onFailure(ApiException(401, "unauthorized"))
            4403 -> listener.onFailure(ApiException(403, "service unavailable"))
            in 1006..1015 -> listener.onFailure(IOException("the server's link ended with $closed"))
            else -> listener.onClosed()
        }
    }

    private fun fail(error: Throwable) {
        if (stop() && !givenUp) listener.onFailure(error)
    }

    companion object {
        /** 1.25 s of sound; with its headers and the handshake well under the 64 KB where lines stop. */
        const val PACKET_BYTES = 40_000
        const val TICK_MS = 800L
        const val AT_ONCE = 6
        const val TRIES = 3
        private const val NORMAL_BYTES = 64_000L

        fun nowMs() = System.nanoTime() / 1_000_000

        private val TIMER: ScheduledExecutorService by lazy {
            Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "mirza-packets").apply { isDaemon = true } }
        }
        private val SENDERS by lazy { Executors.newCachedThreadPool { r -> Thread(r, "mirza-packet").apply { isDaemon = true } } }
    }
}
