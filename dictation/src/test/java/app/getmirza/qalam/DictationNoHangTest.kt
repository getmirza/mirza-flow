package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * A slow or broken link must never leave the button without an answer (owner, 16 Nov 2026: «مدام هنگ می‌کنه؛ اگه
 * نتونه وصل شه هیچ واکنشی نمی‌ده»). Seen on his phone (VPN over mobile data): the link took 10–13 s to open and then
 * carried audio slower than speech, so the text came 17–22 s after letting go.
 */
class DictationNoHangTest {
    private lateinit var ports: FakePorts
    private lateinit var controller: DictationController
    private var kept = 0

    @Before
    fun setUp() {
        ports = FakePorts()
        kept = 0
        controller = DictationController(ports, { false }, {}, onAudioKept = { kept++ })
    }

    private fun talk(seconds: Int) = repeat(seconds) { ports.frameSink!!(ByteArray(32_000), 32_000) }

    @Test
    fun `letting go before the link opens stops the microphone and says so at once`() {
        controller.press()
        talk(3)
        controller.release()

        assertFalse(ports.micOn)
        val state = controller.state
        assertTrue(state is DictationState.Finishing)
        assertEquals("در حال اتصال…", (state as DictationState.Finishing).live)
    }

    @Test
    fun `a link that does not open soon after letting go is skipped and the recording is sent whole`() {
        controller.press()
        talk(3)
        controller.release()
        ports.runDelayed() // the short wait for the link is over; it never opened

        assertNotNull(ports.asyncAudio)
        assertEquals(3 * 32_000, ports.asyncAudio!!.size)
        assertTrue(ports.session.cancelled)
        ports.asyncDone!!(Result.success("سلام"))
        assertEquals(listOf("سلام"), ports.committed)
        assertEquals(DictationState.Idle, controller.state)
    }

    @Test
    fun `a link that opens within the short wait is used as before`() {
        controller.press()
        talk(2)
        controller.release()
        ports.listener!!.onOpen()

        assertTrue(ports.session.ended)
        ports.listener!!.onMessage(ServerMessage.Final("سلام"))
        ports.listener!!.onMessage(ServerMessage.Finished("tr1"))
        ports.runDelayed() // the short wait ends after the link opened: nothing more happens
        assertNull(ports.asyncAudio)
        assertEquals(listOf("سلام"), ports.committed)
    }

    @Test
    fun `a link far behind the microphone at release is left and the recording is sent whole`() {
        controller.press()
        ports.listener!!.onOpen()
        talk(10)
        ports.session.unsent = 8 * 32_000L // eight seconds still waiting to go out
        controller.release()

        assertNotNull(ports.asyncAudio)
        assertTrue(ports.session.cancelled)
        assertFalse(ports.session.ended)
    }

    @Test
    fun `a link that keeps up is waited for as before`() {
        controller.press()
        ports.listener!!.onOpen()
        talk(10)
        ports.session.unsent = 3_200 // a tenth of a second
        controller.release()

        assertNull(ports.asyncAudio)
        assertTrue(ports.session.ended)
    }

    @Test
    fun `no answer by the deadline ends the wait with a message and keeps the audio for later`() {
        ports.clockMs = 1_000
        controller.press()
        talk(3)
        controller.release()
        ports.runDelayed() // whole recording is being sent ...
        assertNotNull(ports.asyncDone)
        ports.clockMs = 1_000 + DictationController.answerDeadlineMs(3 * 32_000L)
        ports.runDelayed() // ... and never answers

        val state = controller.state
        assertTrue(state is DictationState.Failed)
        // No audio file on this phone in the test: the message does not promise a later text.
        assertTrue((state as DictationState.Failed).message.contains("دوباره بگو"))
        // No audio file on the phone: no later try is asked for (review of alpha64).
        assertEquals(0, kept)
        ports.asyncDone!!(Result.success("دیر")) // a late answer does not insert twice
        assertTrue(ports.committed.isEmpty())
    }

    @Test
    fun `a rewrite that is too slow inserts the plain text at the deadline`() {
        controller = DictationController(ports, { true }, {}, onAudioKept = { kept++ })
        ports.clockMs = 1_000
        controller.press()
        ports.listener!!.onOpen()
        ports.listener!!.onMessage(ServerMessage.Final("سلام دنیا"))
        controller.release()
        ports.listener!!.onMessage(ServerMessage.Finished("tr1"))
        assertEquals(DictationState.Cleaning, controller.state)
        ports.clockMs = 1_000 + DictationController.answerDeadlineMs(0)
        ports.runDelayed()

        assertEquals(listOf("سلام دنیا"), ports.committed)
        ports.cleanupDone!!(Result.success("سلام دنیا.")) // late: ignored
        assertEquals(listOf("سلام دنیا"), ports.committed)
    }

    @Test
    fun `before the deadline the wait goes on`() {
        ports.clockMs = 1_000
        controller.press()
        talk(3)
        controller.release()
        ports.runDelayed()
        ports.clockMs = 1_000 + DictationController.answerDeadlineMs(3 * 32_000L) - 1
        ports.runDelayed()

        assertTrue(controller.state is DictationState.Finishing)
    }

    @Test
    fun `an answer for an earlier dictation never lands in the next one`() {
        ports.clockMs = 1_000
        controller.press()
        talk(3)
        controller.release()
        ports.runDelayed() // A goes as one file
        val lateA = ports.asyncDone!!
        ports.clockMs = 1_000 + DictationController.answerDeadlineMs(3 * 32_000L)
        ports.runDelayed() // A is given up

        controller.press() // B
        talk(3)
        controller.release()
        ports.runDelayed() // B goes as one file too
        lateA(Result.success("متن الف"))

        assertTrue(ports.committed.isEmpty())
        assertTrue(controller.state is DictationState.Finishing)
        ports.asyncDone!!(Result.success("متن ب"))
        assertEquals(listOf("متن ب"), ports.committed)
    }

    @Test
    fun `a network link that never confirms the end sends the whole recording instead of half the words`() {
        controller.press()
        ports.listener!!.onOpen()
        talk(5)
        ports.listener!!.onMessage(ServerMessage.Final("نصف "))
        controller.release()
        ports.runDelayed() // no end from the server
        ports.runDelayed() // nor within the longer wait for a link that already gave words

        assertNotNull(ports.asyncAudio)
        ports.asyncDone!!(Result.success("نصف جمله و بقیه‌اش"))
        assertEquals(listOf("نصف جمله و بقیه‌اش"), ports.committed)
    }
}
