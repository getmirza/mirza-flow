package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sin

/**
 * «صدای من» in online dictation (owner, 15 Dec 2026): the words of someone else's phrase are left out of the server's
 * final text, by the pieces' times; nothing waits longer than the limit, and the order of messages is kept.
 */
class OnlineVoiceFilterTest {
    private var clock = 0L
    private val sent = ArrayList<ServerMessage>()
    private val timers = ArrayList<() -> Unit>()

    /** The owner speaks softly in these tests, the other voice loudly: the gate tells them by loudness. */
    private val gate = VoiceGate { phrase -> phrase.map { abs(it.toInt()) }.average() > 4000 }

    private fun filter(wait: Long = 2500) = OnlineVoiceFilter(gate, judge = { it.run() }, out = { sent += it }, now = { clock },
        later = { _, run -> timers += run }, waitMs = wait)

    private fun tone(ms: Int, amp: Int) = ByteArray(ms * 32).also { b ->
        for (i in 0 until ms * 16) { val v = (amp * sin(i * 0.3)).toInt(); b[2 * i] = v.toByte(); b[2 * i + 1] = (v shr 8).toByte() }
    }

    private fun OnlineVoiceFilter.say(vararg parts: ByteArray) = parts.forEach { feed(it, it.size) }

    private fun piece(text: String, start: Long, end: Long) = TimedPiece(text, start, end)

    // Owner 0–1 s, a pause, the TV 2–3 s, a pause.
    private fun OnlineVoiceFilter.ownerThenTv() = say(tone(1000, 3000), tone(1000, 0), tone(1000, 12000), tone(1000, 0))

    @Test fun `the words said in someone else's phrase are left out, the owner's stay`() {
        val f = filter()
        f.ownerThenTv()
        f.onMessage(ServerMessage.Final("سلام خوبی اخبار امروز", listOf(
            piece("سلام", 100, 400), piece(" خو", 500, 700), piece("بی", 700, 900),
            piece(" اخبار", 2100, 2500), piece(" امروز", 2500, 2900),
        )))
        val kept = listOf(piece("سلام", 100, 400), piece(" خو", 500, 700), piece("بی", 700, 900))
        assertEquals("the words that stay keep their times", listOf<ServerMessage>(ServerMessage.Final("سلام خوبی", kept)), sent)
        assertEquals(2, f.droppedWords)
        f.onMessage(ServerMessage.Finished("task-1"))
        assertNull("the cleanup must not clean the server's whole text", (sent.last() as ServerMessage.Finished).taskUid)
    }

    @Test fun `with only the owner nothing changes, not even the task id`() {
        val f = filter()
        f.say(tone(1000, 3000), tone(1000, 0))
        val final = ServerMessage.Final("سلام", listOf(piece("سلام", 100, 900)))
        f.onMessage(final)
        f.onMessage(ServerMessage.Finished("task-1"))
        assertEquals(listOf(final, ServerMessage.Finished("task-1")), sent)
    }

    @Test fun `a final waits for its phrase's answer while the live line still shows it`() {
        val f = filter()
        f.say(tone(1000, 3000)) // still speaking: the phrase is open
        f.onMessage(ServerMessage.Final("سلام", listOf(piece("سلام", 100, 900))))
        assertTrue("held", sent.isEmpty())
        f.onMessage(ServerMessage.Partial(" دوباره"))
        assertEquals(ServerMessage.Partial("سلام دوباره"), sent.single())
        f.say(tone(1000, 0)) // the pause closes the phrase; its answer releases the final
        assertEquals(ServerMessage.Final("سلام", listOf(piece("سلام", 100, 900))), sent.last())
    }

    @Test fun `a final never waits longer than the limit, and keeps its words then`() {
        val f = filter(wait = 2500)
        f.say(tone(1000, 12000)) // open phrase, never answered here
        val final = ServerMessage.Final("اخبار", listOf(piece("اخبار", 100, 900)))
        f.onMessage(final)
        assertTrue(sent.isEmpty())
        clock += 2500
        timers.forEach { it() }
        assertEquals(listOf<ServerMessage>(final), sent)
    }

    @Test fun `text without times passes at once`() {
        val f = filter()
        f.say(tone(1000, 12000))
        f.onMessage(ServerMessage.Final("بدون زمان"))
        assertEquals(listOf<ServerMessage>(ServerMessage.Final("بدون زمان")), sent)
    }

    @Test fun `the end asks about the last open phrase before it goes`() {
        val f = filter()
        f.say(tone(1000, 12000)) // the TV, still open when the person stops
        f.onMessage(ServerMessage.Final("اخبار", listOf(piece("اخبار", 100, 900))))
        f.onMessage(ServerMessage.Finished("task-1"))
        assertEquals(listOf(ServerMessage.Final(""), ServerMessage.Finished(null)), sent)
    }

    @Test fun `a failed link lets everything held go`() {
        val f = filter()
        f.say(tone(1000, 3000))
        val final = ServerMessage.Final("سلام", listOf(piece("سلام", 100, 900)))
        f.onMessage(final)
        f.release()
        assertEquals(listOf<ServerMessage>(final), sent)
    }

    @Test fun `pieces join into words at their spaces`() {
        val words = OnlineVoiceFilter.words(listOf(piece("سل", 0, 1), piece("ام", 1, 2), piece(" خوب", 2, 3)))
        assertEquals(listOf(2, 1), words.map { it.size })
    }

    @Test fun `a close right after the end waits for the last phrase's answer`() {
        val queued = ArrayList<Runnable>()
        val f = OnlineVoiceFilter(gate, judge = { queued += it }, out = { sent += it }, now = { clock }, later = { _, run -> timers += run })
        f.say(tone(1000, 12000)) // the TV, still open at the end
        f.onMessage(ServerMessage.Final("اخبار", listOf(piece("اخبار", 100, 900))))
        f.onMessage(ServerMessage.Finished("task-1"))
        var closed = false
        f.closeAfter { closed = true }
        assertTrue("nothing leaves before the answer", sent.isEmpty() && !closed)
        queued.forEach { it.run() }
        assertEquals(listOf(ServerMessage.Final(""), ServerMessage.Finished(null)), sent)
        assertTrue(closed)
    }

    @Test fun `the live line never shows a released final twice`() {
        val queued = ArrayList<Runnable>()
        val f = OnlineVoiceFilter(gate, judge = { queued += it }, out = { sent += it }, now = { clock }, later = { _, run -> timers += run })
        f.say(tone(1000, 3000), tone(1000, 0))
        f.onMessage(ServerMessage.Final("سلام", listOf(piece("سلام", 100, 900))))
        queued.forEach { it.run() } // the answer releases the final
        f.onMessage(ServerMessage.Partial(" دوباره"))
        val acc = TranscriptAccumulator().apply { sent.forEach { apply(it) } }
        assertEquals("سلام دوباره", acc.liveText)
    }

    @Test fun `control pieces carry no word and do not hide the times`() {
        val m = parseServerMessage("""{"type":"final","text":"سلام","tokens":[{"text":"سلام","start_ms":100,"end_ms":900,"is_final":true},{"text":"<end>","is_final":true}]}""") as ServerMessage.Final
        assertEquals(listOf(piece("سلام", 100, 900)), m.pieces)
    }

    @Test fun `progress passes at once, also while a final waits for its answer`() {
        val f = filter()
        f.ownerThenTv()
        f.onMessage(ServerMessage.Final("صبح بخیر ", listOf(piece("صبح بخیر ", 2100, 2900))))
        f.onMessage(ServerMessage.Progress(4000))
        assertEquals(ServerMessage.Progress(4000), sent.last())
    }
}
