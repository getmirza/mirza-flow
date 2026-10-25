package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Crash-cause regressions: nothing on a background thread may throw out of the app. */
class ResilienceTest {
    // ——— Mic capture loop ———

    @Test
    fun `negative read ends the loop and reports instead of spinning`() {
        var reads = 0
        val errors = mutableListOf<Throwable>()
        runCaptureLoop(ByteArray(4), { true }, { reads++; -3 }, { _, _ -> }, { errors.add(it) })
        assertEquals(1, reads)
        assertEquals(1, errors.size)
    }

    @Test
    fun `frames are delivered until stopped`() {
        var running = true
        val got = mutableListOf<Int>()
        runCaptureLoop(ByteArray(4), { running }, { 4 }, { _, n -> got.add(n); if (got.size == 3) running = false }, { })
        assertEquals(listOf(4, 4, 4), got)
    }

    @Test
    fun `exception in the frame consumer is reported not thrown`() {
        val errors = mutableListOf<Throwable>()
        runCaptureLoop(ByteArray(4), { true }, { 4 }, { _, _ -> error("boom") }, { errors.add(it) })
        assertEquals(1, errors.size)
    }

    @Test
    fun `exception while reading is reported not thrown`() {
        val errors = mutableListOf<Throwable>()
        runCaptureLoop(ByteArray(4), { true }, { throw IllegalStateException("revoked") }, { _, _ -> }, { errors.add(it) })
        assertEquals(1, errors.size)
    }

    @Test
    fun `no error is reported on a normal stop`() {
        val errors = mutableListOf<Throwable>()
        runCaptureLoop(ByteArray(4), { false }, { 4 }, { _, _ -> }, { errors.add(it) })
        assertTrue(errors.isEmpty())
    }

    // ——— Connector thread guard ———

    private class Recording : RealtimeListener {
        val failures = mutableListOf<Throwable>()
        override fun onOpen() = Unit
        override fun onMessage(message: ServerMessage) = Unit
        override fun onFailure(error: Throwable) { failures.add(error) }
    }

    @Test
    fun `connector exception becomes a listener failure`() {
        val l = Recording()
        connectGuarded(l) { throw IllegalArgumentException("bad url") }
        assertEquals(1, l.failures.size)
        assertEquals("bad url", l.failures[0].message)
    }

    @Test
    fun `connector success reports nothing`() {
        val l = Recording()
        var ran = false
        connectGuarded(l) { ran = true }
        assertTrue(ran)
        assertFalse(l.failures.isNotEmpty())
    }

    // ——— Segment link (meeting recording) ———

    private class Fake : RealtimeSession() {
        val audio = java.io.ByteArrayOutputStream()
        var ended = false
        var cancelled = false
        override fun sendAudio(buffer: ByteArray, length: Int) { audio.write(buffer, 0, length) }
        override fun end() { ended = true }
        override fun cancel() { cancelled = true }
    }

    private class Rig(maxAttempts: Int = 3) {
        val sessions = mutableListOf<Fake>()
        val listeners = mutableListOf<RealtimeListener>()
        val messages = mutableListOf<ServerMessage>()
        var restarts = 0
        var localOnlyCalls = 0
        val spool = MemorySpool()
        val link = SegmentLink(
            open = { l -> listeners.add(l); Fake().also { sessions.add(it) } },
            spool = spool,
            post = { it() },
            onMessage = { messages.add(it) },
            onRestart = { restarts++ },
            onLocalOnly = { localOnlyCalls++ },
            maxAttempts = maxAttempts,
        )
        fun fail() = listeners.last().onFailure(RuntimeException("net"))
        fun bytes(s: Fake) = s.audio.toByteArray().toList()
    }

    @Test
    fun `segment retries replay everything recorded so far`() {
        val r = Rig()
        r.link.start()
        r.link.send(byteArrayOf(1, 2), 2)
        r.fail()
        r.link.send(byteArrayOf(3), 1)

        assertEquals(2, r.sessions.size)
        assertEquals(1, r.restarts)
        assertEquals(listOf<Byte>(1, 2, 3), r.bytes(r.sessions[1]))
        assertFalse(r.link.localOnly)
    }

    @Test
    fun `three failures in total switch to local only and keep spooling`() {
        val r = Rig()
        r.link.start()
        r.link.send(byteArrayOf(1), 1)
        repeat(3) { r.fail() }

        assertEquals(3, r.sessions.size)
        assertTrue(r.link.localOnly)
        assertEquals(1, r.localOnlyCalls)
        r.link.send(byteArrayOf(2), 1)
        assertEquals(2L, r.spool.size)
        assertEquals(listOf<Byte>(1), r.bytes(r.sessions[2])) // nothing sent to a dead link
    }

    @Test
    fun `late failure from a replaced session is ignored`() {
        val r = Rig()
        r.link.start()
        val old = r.listeners.last()
        r.fail()
        old.onFailure(RuntimeException("late"))
        assertEquals(2, r.sessions.size)
        assertFalse(r.link.localOnly)
    }

    @Test
    fun `failure while waiting for the tail goes to local only without reconnecting`() {
        val r = Rig()
        r.link.start()
        r.link.send(byteArrayOf(1), 1)
        r.link.end()
        r.fail()

        assertEquals(1, r.sessions.size)
        assertTrue(r.link.localOnly)
        assertEquals(1, r.localOnlyCalls)
    }

    @Test
    fun `unauthorized goes to local only without retrying`() {
        val r = Rig()
        r.link.start()
        r.listeners.last().onFailure(ApiException(401, "unauthorized"))
        assertEquals(1, r.sessions.size)
        assertTrue(r.link.localOnly)
    }

    @Test
    fun `oversized spool is not replayed over a new socket`() {
        val r = Rig()
        r.link.start()
        r.link.send(ByteArray(SegmentLink.REPLAY_LIMIT_BYTES.toInt() + 1), SegmentLink.REPLAY_LIMIT_BYTES.toInt() + 1)
        r.fail()
        assertEquals(1, r.sessions.size)
        assertTrue(r.link.localOnly)
    }

    @Test
    fun `messages pass through only from the current session`() {
        val r = Rig()
        r.link.start()
        val old = r.listeners.last()
        r.fail()
        old.onMessage(ServerMessage.Final("قدیمی"))
        r.listeners.last().onMessage(ServerMessage.Final("جدید"))
        assertEquals(listOf<ServerMessage>(ServerMessage.Final("جدید")), r.messages)
    }

    @Test
    fun `cancel drops later callbacks`() {
        val r = Rig()
        r.link.start()
        val l = r.listeners.last()
        r.link.cancel()
        l.onFailure(RuntimeException("x"))
        l.onMessage(ServerMessage.Final("x"))
        assertTrue(r.messages.isEmpty())
        assertEquals(1, r.sessions.size)
        assertTrue(r.sessions[0].cancelled)
    }
}

internal class MemorySpool : AudioSpool {
    private val chunks = mutableListOf<ByteArray>()
    override val size: Long get() = chunks.sumOf { it.size.toLong() }
    override fun append(bytes: ByteArray, len: Int) { chunks.add(bytes.copyOf(len)) }
    override fun replay(sink: (ByteArray, Int) -> Unit) = chunks.forEach { sink(it, it.size) }
    override fun close() = Unit
    override fun clear() = chunks.clear()
}
