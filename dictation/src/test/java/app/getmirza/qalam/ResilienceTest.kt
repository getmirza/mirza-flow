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
    fun `audio still inside the microphone when it is stopped is delivered before the end`() {
        var running = true
        val got = mutableListOf<Int>()
        val waiting = ArrayDeque(listOf(4, 4, 2)) // what the device had already captured when the user pressed stop
        runCaptureLoop(
            ByteArray(4), { running }, { 4 },
            { _, n -> got.add(n); running = false },
            { },
            drain = { waiting.removeFirstOrNull() ?: 0 },
        )
        assertEquals(listOf(4, 4, 4, 2), got)
    }

    @Test
    fun `a failed read does not drain`() {
        var drained = 0
        runCaptureLoop(ByteArray(4), { true }, { -3 }, { _, _ -> }, { }, drain = { drained++; 0 })
        assertEquals(0, drained)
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

}

internal class MemorySpool : AudioSpool {
    private val chunks = mutableListOf<ByteArray>()
    override val size: Long get() = chunks.sumOf { it.size.toLong() }
    override fun append(bytes: ByteArray, len: Int) { chunks.add(bytes.copyOf(len)) }
    override fun replay(sink: (ByteArray, Int) -> Unit) = chunks.forEach { sink(it, it.size) }
    override fun close() = Unit
    override fun clear() = chunks.clear()
}
