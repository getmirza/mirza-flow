package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.sin

class LiveOfflineSessionTest {
    /** Runs every task at once, on the caller's thread, so the test sees the session's order exactly. */
    private class Inline : AbstractExecutorService() {
        private var down = false
        override fun execute(command: Runnable) {
            if (down) throw java.util.concurrent.RejectedExecutionException()
            command.run()
        }
        override fun shutdown() { down = true }
        override fun shutdownNow(): MutableList<Runnable> { down = true; return mutableListOf() }
        override fun isShutdown() = down
        override fun isTerminated() = down
        override fun awaitTermination(timeout: Long, unit: TimeUnit) = true
    }

    /** A model that "hears" one word per 100 ms of loud audio. */
    private class FakeModel : LiveDecoder {
        val opened = mutableListOf<Stream>()
        var failOnAccept = false
        override fun isLive() = true
        override fun openLive(): LiveStream = Stream().also { opened += it }

        inner class Stream : LiveStream {
            val words = mutableListOf<String>()
            var closed = false
            var finished = false
            override fun accept(samples: FloatArray) {
                check(!failOnAccept) { "model failed" }
                if (samples.maxOf { kotlin.math.abs(it) } > 0.1f) words += "w${words.size + 1}"
            }
            override fun text() = words.joinToString(" ")
            override fun finish(): String { finished = true; return text() }
            override fun close() { closed = true }
        }
    }

    private class Heard : RealtimeListener {
        val messages = mutableListOf<ServerMessage>()
        var opened = false
        var failure: Throwable? = null
        override fun onOpen() { opened = true }
        override fun onMessage(message: ServerMessage) { messages += message }
        override fun onFailure(error: Throwable) { failure = error }
    }

    /** 100 ms of 16 kHz s16le audio: a loud tone or silence. */
    private fun chunk(loud: Boolean): ByteArray {
        val out = ByteArray(3200)
        for (i in 0 until 1600) {
            val v = if (loud) (sin(2 * PI * 440 * i / 16000) * 8000).toInt() else 0
            out[2 * i] = (v and 0xFF).toByte()
            out[2 * i + 1] = (v shr 8).toByte()
        }
        return out
    }

    private fun send(session: LiveOfflineSession, loud: Boolean, times: Int) = repeat(times) { chunk(loud).let { session.sendAudio(it, it.size) } }

    @Test fun `text shows while speaking, before any pause`() {
        val model = FakeModel(); val heard = Heard()
        val session = LiveOfflineSession(model, heard, Inline())
        assertTrue(heard.opened)
        send(session, loud = true, times = 3)
        assertEquals(listOf(ServerMessage.Partial("w1"), ServerMessage.Partial("w1 w2"), ServerMessage.Partial("w1 w2 w3")), heard.messages)
    }

    @Test fun `a pause makes the phrase final and starts a fresh stream`() {
        val model = FakeModel(); val heard = Heard()
        val session = LiveOfflineSession(model, heard, Inline())
        send(session, loud = true, times = 3)
        send(session, loud = false, times = 10) // 1 s of silence: the cutter closes the phrase
        assertTrue(heard.messages.contains(ServerMessage.Final("w1 w2 w3 ")))
        assertEquals(2, model.opened.size)
        assertTrue(model.opened[0].finished && model.opened[0].closed)
        send(session, loud = true, times = 2)
        assertEquals(ServerMessage.Partial("w1 w2"), heard.messages.last())
    }

    @Test fun `stopping decodes the last words, then says finished, and closes the stream`() {
        val model = FakeModel(); val heard = Heard()
        val session = LiveOfflineSession(model, heard, Inline())
        send(session, loud = true, times = 2)
        session.end()
        assertEquals(ServerMessage.Final("w1 w2 "), heard.messages[heard.messages.size - 2])
        assertEquals(ServerMessage.Finished(null), heard.messages.last())
        assertTrue(model.opened.last().closed)
        assertEquals(1, model.opened.size)
    }

    @Test fun `cancel closes the stream and nothing more is said`() {
        val model = FakeModel(); val heard = Heard()
        val session = LiveOfflineSession(model, heard, Inline())
        send(session, loud = true, times = 2)
        val before = heard.messages.size
        session.cancel()
        send(session, loud = true, times = 2)
        session.end()
        assertTrue(model.opened.single().closed)
        assertEquals(before, heard.messages.size)
    }

    @Test fun `a model failure during dictation is reported, not swallowed`() {
        val model = FakeModel(); val heard = Heard()
        val session = LiveOfflineSession(model, heard, Inline())
        model.failOnAccept = true
        send(session, loud = true, times = 1)
        assertTrue(heard.failure is IllegalStateException)
    }
}
