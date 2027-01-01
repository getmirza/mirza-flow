package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Owner, 1 Jan 2027: dictation always shows the phone's words, and a bad internet is never felt. */
class PhoneFirstSessionTest {
    private class Fake(val to: RealtimeListener, private val local: Boolean) : RealtimeSession() {
        var bytes = 0; var ended = false; var cancelled = false
        override val onDevice get() = local
        override val model get() = if (local) OfflineModelInfo("tiny-fa", "fa") else null
        override fun sendAudio(buffer: ByteArray, length: Int) { bytes += length }
        override fun end() { ended = true }
        override fun cancel() { cancelled = true }
    }

    private val got = mutableListOf<ServerMessage>()
    private var failure: Throwable? = null
    private val heard = object : RealtimeListener {
        override fun onOpen() = Unit
        override fun onMessage(message: ServerMessage) { got += message }
        override fun onFailure(error: Throwable) { failure = error }
    }
    private var clock = 0L
    private val waiting = mutableListOf<Pair<Long, () -> Unit>>()
    private lateinit var phone: Fake
    private val servers = mutableListOf<Fake>()
    private val agains = mutableListOf<Boolean>()
    private val poor = mutableListOf<String>()
    private var outcome: PhoneFirstSession.Outcome? = null
    private var left: PhoneFirstSession.Outcome? = null
    private var phoneFailed = false

    private fun start() = PhoneFirstSession(
        openPhone = { Fake(it, true).also { s -> phone = s } },
        openServer = { to, again -> agains += again; Fake(to, false).also { s -> servers += s } },
        listener = heard,
        later = { ms, run -> if (ms == 0L) run() else waiting += clock + ms to run },
        now = { clock }, serverPoor = { poor += it }, phoneFailed = { phoneFailed = true },
        settled = { outcome = it }, abandoned = { left = it },
    )

    private fun pass(ms: Long) {
        val until = clock + ms
        while (true) {
            val next = waiting.filter { it.first <= until }.minByOrNull { it.first } ?: break
            waiting -= next
            clock = next.first
            next.second()
        }
        clock = until
    }

    private fun PhoneFirstSession.speak(seconds: Int, progress: Boolean = true) = repeat(seconds * 10) {
        sendAudio(ByteArray(3_200), 3_200)
        pass(100)
        if (progress && it % 5 == 0) servers.last().let { s -> s.to.onMessage(ServerMessage.Progress(s.bytes / 32L)) }
    }

    private val written get() = (got.last { it is ServerMessage.Final } as ServerMessage.Final).text
    private val finished get() = got.filterIsInstance<ServerMessage.Finished>()

    @Test fun `the phone's words show while speaking, never the server's`() {
        val session = start()
        session.speak(1)
        phone.to.onMessage(ServerMessage.Final("سلام "))
        servers[0].to.onMessage(ServerMessage.Partial("درود"))
        phone.to.onMessage(ServerMessage.Partial("دنیا"))
        assertEquals(listOf(ServerMessage.Partial("سلام "), ServerMessage.Partial("سلام دنیا")), got)
        assertTrue(session.onDevice)
        assertEquals("both hear all of it", listOf(32_000, 32_000), listOf(phone.bytes, servers[0].bytes))
    }

    @Test fun `the server's text is the result when it comes in time`() {
        val session = start()
        session.speak(1)
        phone.to.onMessage(ServerMessage.Partial("سلم دنیا"))
        session.end()
        phone.to.onMessage(ServerMessage.Finished(null))
        pass(1_500)
        assertTrue("waiting for the better text", finished.isEmpty())
        servers[0].to.onMessage(ServerMessage.Final("سلام، دنیا."))
        servers[0].to.onMessage(ServerMessage.Finished("task-1"))
        assertEquals("سلام، دنیا.", written)
        assertEquals(listOf(ServerMessage.Finished("task-1")), finished)
        assertFalse(session.onDevice)
        assertNull(session.model)
        assertEquals(1_500L, outcome!!.waitedMs)
    }

    @Test fun `the server is first - a slow phone is not waited for`() {
        val session = start()
        session.speak(1)
        session.end()
        servers[0].to.onMessage(ServerMessage.Final("سلام"))
        servers[0].to.onMessage(ServerMessage.Finished("t"))
        assertEquals("سلام", written)
        assertTrue(phone.cancelled)
    }

    @Test fun `a silent server - the phone's text after the wait, once`() {
        val session = start()
        session.speak(1)
        phone.to.onMessage(ServerMessage.Partial("سلام دنیا"))
        session.end()
        phone.to.onMessage(ServerMessage.Finished(null))
        pass(3_900)
        assertTrue(finished.isEmpty())
        pass(300)
        assertEquals("سلام دنیا", written)
        assertTrue(session.onDevice)
        assertEquals("late", outcome!!.why)
        servers[0].to.onMessage(ServerMessage.Final("دیر"))
        servers[0].to.onMessage(ServerMessage.Finished("t"))
        pass(20_000)
        assertEquals(1, finished.size)
    }

    @Test fun `a server still at work gets twice the wait, and no more`() {
        val session = start()
        phone.to.onMessage(ServerMessage.Partial("سلام"))
        session.end()
        phone.to.onMessage(ServerMessage.Finished(null))
        repeat(7) { pass(1_000); servers[0].to.onMessage(ServerMessage.Partial("س$it")) }
        assertTrue(finished.isEmpty())
        pass(1_100)
        assertEquals(1, finished.size)
        assertEquals("سلام", written)
    }

    @Test fun `with nothing in the field the wait is half`() {
        val session = start()
        phone.to.onMessage(ServerMessage.Partial("سلام"))
        session.end(); session.hurry()
        phone.to.onMessage(ServerMessage.Finished(null))
        pass(2_100)
        assertEquals("سلام", written)
    }

    @Test fun `a lost link is opened again with the whole recording, then left without a word to the person`() {
        val session = start()
        session.speak(2)
        phone.to.onMessage(ServerMessage.Partial("سلام"))
        servers[0].to.onFailure(java.io.IOException("reset"))
        assertEquals("a pause first: the network may be changing", 1, servers.size)
        pass(1_000)
        assertEquals(64_000, servers[1].bytes)
        servers[1].to.onFailure(java.io.IOException("reset"))
        pass(2_000)
        servers[2].to.onClosed()
        assertEquals("no more links", 3, servers.size)
        assertEquals("a second link sends no hints", listOf(false, true, true), agains)
        session.speak(1)
        assertNull(failure)
        session.end()
        phone.to.onMessage(ServerMessage.Finished(null))
        assertEquals("no wait for a server that is gone", 0L, outcome!!.waitedMs)
        assertEquals("سلام", written)
        assertEquals("closed", outcome!!.why)
    }

    @Test fun `a stalled link goes another way`() {
        val session = start()
        session.speak(2)
        session.speak(7, progress = false)
        assertEquals(listOf("stalled"), poor)
        assertEquals(2, servers.size)
        assertTrue(servers[0].cancelled)
        assertEquals("the new link has all of it", 9 * 32_000, servers[1].bytes)
    }

    @Test fun `a new link goes on from the last word heard for sure`() {
        val session = start()
        session.speak(10)
        servers[0].to.onMessage(ServerMessage.Final("سلام دنیا خوبی", listOf(
            TimedPiece("سلام", 0, 500), TimedPiece(" دنیا", 7_000, 7_400), TimedPiece(" خوبی", 8_000, 8_500))))
        servers[0].to.onFailure(java.io.IOException("reset"))
        pass(1_000)
        assertEquals("3 s before the last word, not all 10 s", 5_100 * 32, servers[1].bytes)
        session.end()
        servers[1].to.onMessage(ServerMessage.Final(" دنیا خوبی هستی", listOf(
            TimedPiece(" دنیا", 2_100, 2_500), TimedPiece(" خوبی", 3_100, 3_600), TimedPiece(" هستی", 4_000, 4_400))))
        servers[1].to.onMessage(ServerMessage.Finished("t"))
        assertEquals("سلام دنیا خوبی هستی", written)
        assertNull("the task has only its own part tidied", finished.single().taskUid)
    }

    @Test fun `a stop in the pause after a lost link opens the new one at once`() {
        val session = start()
        session.speak(1)
        servers[0].to.onFailure(java.io.IOException("reset"))
        session.end()
        assertEquals(2, servers.size)
        assertTrue(servers[1].ended)
        assertEquals(32_000, servers[1].bytes)
        pass(5_000)
        assertEquals("the pause's own link is not opened too", 2, servers.size)
    }

    @Test fun `a long recording keeps only the sound a new link needs`() {
        val session = start()
        session.speak(120)
        servers[0].to.onMessage(ServerMessage.Final("الف ب پ", listOf(
            TimedPiece("الف", 0, 500), TimedPiece(" ب", 110_000, 110_400), TimedPiece(" پ", 118_000, 118_400))))
        session.speak(20)
        servers[0].to.onFailure(java.io.IOException("reset"))
        pass(1_000)
        assertEquals(140_000 * 32 - 114_900 * 32, servers[1].bytes)
    }

    private fun trimmed(session: PhoneFirstSession) {
        session.speak(120)
        servers[0].to.onMessage(ServerMessage.Final("الف ب پ", listOf(
            TimedPiece("الف", 0, 500), TimedPiece(" ب", 110_000, 110_400), TimedPiece(" پ", 118_000, 118_400))))
        session.speak(20)
        servers[0].to.onMessage(ServerMessage.Final(" ت")) // the backup recogniser: no times, so no cut any more
    }

    @Test fun `after a trim the words before it are never lost with the link`() {
        val session = start()
        trimmed(session)
        servers[0].to.onFailure(java.io.IOException("reset"))
        pass(1_000)
        assertEquals(140_000 * 32 - 114_900 * 32, servers[1].bytes)
        session.end()
        servers[1].to.onMessage(ServerMessage.Final(" پ ت", listOf(TimedPiece(" پ", 3_100, 3_500), TimedPiece(" ت", 5_000, 5_500))))
        servers[1].to.onMessage(ServerMessage.Finished("t"))
        assertEquals("الف ب پ ت", written)
    }

    @Test fun `sound given up in the pause after a lost link opens no new one`() {
        val session = start()
        session.speak(131)
        servers[0].to.onFailure(java.io.IOException("reset"))
        phone.to.onMessage(ServerMessage.Partial("همه‌ی حرف"))
        session.sendAudio(ByteArray(64_000), 64_000)
        pass(1_000)
        session.end()
        phone.to.onMessage(ServerMessage.Finished(null))
        assertEquals(1, servers.size)
        assertEquals("همه‌ی حرف", written)
    }

    @Test fun `a pieced text that lost most words does not take the phone's place`() {
        val session = start()
        session.speak(2)
        phone.to.onMessage(ServerMessage.Partial("یک دو سه چهار پنج"))
        servers[0].to.onFailure(java.io.IOException("reset"))
        pass(1_000)
        session.end()
        phone.to.onMessage(ServerMessage.Finished(null))
        servers[1].to.onMessage(ServerMessage.Final("پنج"))
        servers[1].to.onMessage(ServerMessage.Finished("t"))
        assertEquals("یک دو سه چهار پنج", written)
    }

    @Test fun `a dictation that ends with no text is counted too`() {
        val session = start()
        session.speak(1)
        session.cancel()
        assertEquals("cancelled", left!!.why)
        assertNull(outcome)
    }

    @Test fun `no credit - one link, and the phone writes`() {
        val session = start()
        servers[0].to.onMessage(ServerMessage.Error("x", "insufficient_quota"))
        session.speak(1)
        phone.to.onMessage(ServerMessage.Partial("سلام"))
        session.end()
        phone.to.onMessage(ServerMessage.Finished(null))
        assertEquals(1, servers.size)
        assertTrue(outcome!!.noCredit)
        assertEquals("سلام", written)
        assertTrue(got.none { it is ServerMessage.Error })
    }

    @Test fun `the server heard no words but the phone did - the phone's stay`() {
        val session = start()
        phone.to.onMessage(ServerMessage.Partial("سلام"))
        session.end()
        phone.to.onMessage(ServerMessage.Finished(null))
        servers[0].to.onMessage(ServerMessage.Finished("t"))
        assertEquals("سلام", written)
        assertEquals("server_empty", outcome!!.why)
        assertNull("the phone's text is not the server's task", finished.single().taskUid)
    }

    @Test fun `neither heard words - it ends as silence, not as a failure`() {
        val session = start()
        session.end()
        phone.to.onMessage(ServerMessage.Finished(null))
        servers[0].to.onMessage(ServerMessage.Finished("t"))
        assertEquals("", written)
        assertNull(failure)
    }

    @Test fun `no words on the phone and no server - the controller's other ways take it`() {
        val session = start()
        session.end()
        phone.to.onMessage(ServerMessage.Finished(null))
        servers[0].to.onFailure(java.io.IOException("reset"))
        assertTrue(failure != null)
        assertTrue(finished.isEmpty())
    }

    @Test fun `the phone's engine fails while speaking - the controller goes on without it`() {
        val session = start()
        session.speak(1)
        phone.to.onFailure(IllegalStateException("model"))
        assertTrue(phoneFailed)
        assertTrue(failure != null)
        assertTrue(servers[0].cancelled)
    }

    @Test fun `the phone's engine fails after the stop - the server's text is waited for`() {
        val session = start()
        session.end()
        phone.to.onFailure(IllegalStateException("model"))
        assertNull(failure)
        servers[0].to.onMessage(ServerMessage.Final("سلام"))
        servers[0].to.onMessage(ServerMessage.Finished("t"))
        assertEquals("سلام", written)
    }

    @Test fun `a cancel ends both, and nothing comes after`() {
        val session = start()
        session.cancel()
        assertTrue(phone.cancelled && servers[0].cancelled)
        phone.to.onMessage(ServerMessage.Finished(null))
        servers[0].to.onFailure(java.io.IOException("closed"))
        pass(20_000)
        assertTrue(got.isEmpty())
        assertNull(failure)
    }
}
