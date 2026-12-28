package app.getmirza.qalam

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Card 141: a recording ends by itself once the speaker has finished ([EndOfSpeech]). Made-up sound only. */
class DictationEndOfSpeechTest {
    private lateinit var ports: FakePorts
    private lateinit var controller: DictationController

    @Before
    fun setUp() {
        ports = FakePorts()
        ports.clockMs = 100_000
        controller = DictationController(ports, { false }, {})
    }

    @After
    fun tearDown() {
        RemoteFlags.values = emptyMap()
    }

    private fun sound(ms: Int, level: Int) {
        val frame = ByteArray(640)
        for (i in 0 until 320) {
            val s = if (i % 2 == 0) level else -level
            frame[2 * i] = (s and 0xFF).toByte()
            frame[2 * i + 1] = (s shr 8).toByte()
        }
        repeat(ms / 20) { if (ports.micOn) ports.frameSink!!(frame, 640); ports.clockMs += 20 }
    }

    private fun speech(ms: Int) = sound(ms, 3_000)
    private fun silence(ms: Int) = sound(ms, 0)

    private fun start() {
        controller.press()
        ports.listener!!.onOpen()
    }

    @Test
    fun `a long silence after speech ends the recording as a stop does`() {
        start()
        speech(2_000)
        ports.listener!!.onMessage(ServerMessage.Final("سلام."))
        silence(1_800)
        assertTrue("still listening before the wait is over", controller.state is DictationState.Recording)
        silence(200)
        assertEquals(DictationState.Finishing("سلام."), controller.state)
        assertFalse(ports.micOn)
        assertTrue(ports.session.ended)
        ports.listener!!.onMessage(ServerMessage.Finished(null))
        assertEquals(listOf("سلام."), ports.committed)
        val t = ports.timings.single { it["ended_by"] == "silence" }
        assertEquals(1_880, t["end_silence_ms"])
        assertEquals(3L, t["recorded_s"])
    }

    @Test
    fun `a thinking pause does not end the recording`() {
        start()
        speech(2_000)
        silence(1_900)
        speech(1_000)
        assertTrue(controller.state is DictationState.Recording)
        assertTrue(ports.micOn)
    }

    @Test
    fun `silence with no speech never ends the recording`() {
        start()
        silence(60_000)
        assertTrue(controller.state is DictationState.Recording)
    }

    @Test
    fun `words still coming hold the end back until the text is quiet`() {
        start()
        speech(2_000)
        silence(2_400)
        // Sound too quiet for the energy rule, but the recogniser still writes words: the person is speaking.
        ports.listener!!.onMessage(ServerMessage.Partial("سلام دنیا."))
        silence(900)
        assertTrue(controller.state is DictationState.Recording)
        silence(200)
        assertTrue(controller.state is DictationState.Finishing)
    }

    @Test
    fun `no new word for long ends the recording in a room that never goes quiet`() {
        start()
        speech(2_000)
        ports.listener!!.onMessage(ServerMessage.Partial("سلام دنیا."))
        speech(DictationController.WORDS_QUIET_END_MS.toInt() - 200)
        assertTrue(controller.state is DictationState.Recording)
        speech(400)
        assertTrue("the server has not said it hears: it may be the link, not the person", controller.state is DictationState.Recording)
        ports.listener!!.onMessage(ServerMessage.Progress(8_200))
        speech(100)
        assertTrue(controller.state is DictationState.Finishing)
        assertEquals("words_quiet", ports.timings.single { it["ended_by"] != null }["ended_by"])
    }

    // Owner, 28 Dec 2026: «قرار بود اگر وسط جمله باشد، قطع نکند».
    @Test
    fun `a long pause in the middle of a sentence does not end the recording`() {
        start()
        speech(3_000)
        ports.listener!!.onMessage(ServerMessage.Partial("فردا می‌خواهم این کتاب را"))
        silence(15_000)
        assertTrue(controller.state is DictationState.Recording)
        speech(2_000)
        ports.listener!!.onMessage(ServerMessage.Partial("فردا می‌خواهم این کتاب را بخوانم"))
        silence(8_000)
        assertTrue("no closing mark yet", controller.state is DictationState.Recording)
        ports.listener!!.onMessage(ServerMessage.Final("فردا می‌خواهم این کتاب را بخوانم."))
        silence(3_000)
        assertTrue("the sentence is closed", controller.state is DictationState.Finishing)
    }

    @Test
    fun `a forgotten microphone still ends`() {
        start()
        speech(3_000)
        ports.listener!!.onMessage(ServerMessage.Partial("فردا می‌خواهم این کتاب را"))
        silence(31_000)
        assertTrue(controller.state is DictationState.Finishing)
    }

    @Test
    fun `a held button is never ended by silence`() {
        start()
        controller.fingerHeld = true
        speech(2_000)
        silence(10_000)
        assertTrue(controller.state is DictationState.Recording)
        controller.fingerHeld = false
        controller.release()
        assertTrue(controller.state is DictationState.Finishing)
        assertTrue(ports.timings.none { it["ended_by"] == "silence" })
    }

    @Test
    fun `a tap just after the silence end is the stop the person meant, not a cancel`() {
        start()
        speech(2_000)
        ports.listener!!.onMessage(ServerMessage.Final("سلام."))
        silence(2_000)
        assertTrue(controller.state is DictationState.Finishing)
        ports.clockMs += 300
        assertFalse(controller.cancelProcessing())
        assertFalse(controller.cancelPending)
        ports.clockMs += DictationController.SILENCE_END_TAP_MS
        assertTrue("later it is a cancel again", controller.cancelProcessing())
        assertTrue(controller.cancelPending)
    }

    @Test
    fun `a silence end is not the person's stop - what was said is written, never run as a command`() {
        controller = DictationController(ports, { false }, {}, matchCommand = { VoiceCommand.PERIOD })
        start()
        speech(2_000)
        ports.listener!!.onMessage(ServerMessage.Final("نقطه"))
        silence(11_000)
        ports.listener!!.onMessage(ServerMessage.Finished(null))
        assertTrue(ports.commands.isEmpty())
        assertEquals(listOf("نقطه"), ports.committed)
    }

    @Test
    fun `a new recording soon after a silence end is counted`() {
        start()
        speech(2_000)
        ports.listener!!.onMessage(ServerMessage.Final("سلام."))
        silence(3_000)
        ports.listener!!.onMessage(ServerMessage.Finished(null))
        assertEquals(DictationState.Idle, controller.state)
        ports.clockMs += 1_500
        controller.press()
        val t = ports.timings.single { "restart_after_silence_end_ms" in it }
        // The end came with the frame that began 1860 ms into the silence: 1140 ms of it were left, then 1500 ms.
        assertEquals(2_640L, t["restart_after_silence_end_ms"])
    }

    @Test
    fun `with the switch off nothing ends by itself`() {
        RemoteFlags.values = mapOf(RemoteFlags.DICTATION_END_ON_SILENCE.key to false)
        start()
        speech(2_000)
        silence(20_000)
        assertTrue(controller.state is DictationState.Recording)
    }
}
