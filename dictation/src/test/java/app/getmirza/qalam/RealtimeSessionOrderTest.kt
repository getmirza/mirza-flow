package app.getmirza.qalam

import okhttp3.Request
import okhttp3.WebSocket
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The server ignores audio that comes before the config (realtime.py `_read_client_config`). Audio spoken while the
 * link was opening reached the server first and was dropped: the first one or two seconds were lost (owner, 2026-11-20).
 */
class RealtimeSessionOrderTest {
    private class FakeSocket : WebSocket {
        val sent = mutableListOf<String>()
        override fun send(text: String): Boolean { sent += "text:$text"; return true }
        override fun send(bytes: ByteString): Boolean { sent += "audio:${bytes.utf8()}"; return true }
        override fun request(): Request = Request.Builder().url("https://example.invalid/").build()
        override fun queueSize(): Long = 0
        override fun close(code: Int, reason: String?): Boolean = true
        override fun cancel() = Unit
    }

    private fun RealtimeSession.say(s: String) = s.toByteArray().let { sendAudio(it, it.size) }

    @Test
    fun `audio spoken while the link opens reaches the server after the config, all of it, in order`() {
        val session = RealtimeSession()
        val ws = FakeSocket()
        session.say("a")          // before the socket exists (token refresh)
        session.attach(ws)
        session.say("b")          // socket made, handshake not finished
        session.ready(ws, "CONFIG")
        session.say("c")          // live
        assertEquals(listOf("text:CONFIG", "audio:a", "audio:b", "audio:c"), ws.sent)
    }

    @Test
    fun `an end said before the link is open goes after the audio`() {
        for (attached in listOf(false, true)) {
            val session = RealtimeSession()
            val ws = FakeSocket()
            if (attached) session.attach(ws)
            session.say("a")
            session.end()
            session.attach(ws)
            session.ready(ws, "CONFIG")
            assertEquals(listOf("text:CONFIG", "audio:a", "text:{\"type\":\"end\"}"), ws.sent)
        }
    }

    @Test
    fun `nothing is sent after a cancel`() {
        val session = RealtimeSession()
        val ws = FakeSocket()
        session.attach(ws)
        session.say("a")
        session.cancel()
        session.ready(ws, "CONFIG")
        assertEquals(emptyList<String>(), ws.sent)
    }
}
