package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P0 (owner, 27 Nov 2026, on 1.0.27): a long dictation went into cleanup and came back with almost nothing left. Spec
 * principle 3: the person's words are never lost. Whatever the cleanup server answers, the text written is the whole
 * raw text or the whole cleaned text, and the raw text is always handed over to be kept ([DictationPorts.heard]).
 */
class LostDictationTest {
    private val ports = FakePorts()
    private val controller = DictationController(ports, { true }, {})

    /** About 2,400 characters and 400 words: a dictation of several minutes. */
    private val raw = (1..80).joinToString(" ") { "خب جملهٔ شمارهٔ $it را گفتم" }
    private val cleaned = (1..80).joinToString(" ") { "جملهٔ شمارهٔ $it را گفتم." }

    private fun speak(vararg m: ServerMessage) = m.forEach { ports.listener!!.onMessage(it) }

    private fun dictateToCleanup() {
        controller.press()
        ports.listener!!.onOpen()
        speak(ServerMessage.Final(raw))
        controller.release()
        speak(ServerMessage.Finished("tr1"))
        assertEquals(DictationState.Cleaning, controller.state)
    }

    @Test
    fun `the raw text is handed over to be kept before cleanup starts`() {
        dictateToCleanup()
        assertEquals(listOf(raw), ports.heard)
    }

    @Test
    fun `a normal cleanup answer is written whole`() {
        dictateToCleanup()
        ports.cleanupDone!!(Result.success(cleaned))
        assertEquals(listOf(cleaned), ports.committed)
        assertEquals(DictationState.Idle, controller.state)
    }

    @Test
    fun `a cleanup answer cut short is not written - the whole raw text is`() {
        dictateToCleanup()
        ports.cleanupDone!!(Result.success(cleaned.take(cleaned.length / 3))) // the server ran out of answer tokens
        assertEquals(listOf(raw), ports.committed)
        assertTrue("the person is told", controller.state is DictationState.Failed)
    }

    @Test
    fun `a cleanup answer that summarises is not written - the whole raw text is`() {
        dictateToCleanup()
        ports.cleanupDone!!(Result.success("هشتاد جمله گفته شد."))
        assertEquals(listOf(raw), ports.committed)
    }

    @Test
    fun `an empty cleanup answer is not written - the raw text is, also for a short dictation`() {
        controller.press()
        ports.listener!!.onOpen()
        speak(ServerMessage.Final("سلام دنیا"))
        controller.release()
        speak(ServerMessage.Finished("tr1"))
        ports.cleanupDone!!(Result.success("  "))
        assertEquals(listOf("سلام دنیا"), ports.committed)
    }

    @Test
    fun `a short dictation may lose half its words to a self-correction`() {
        controller.press()
        ports.listener!!.onOpen()
        speak(ServerMessage.Final("ساعت سه نه ببخشید ساعت چهار"))
        controller.release()
        speak(ServerMessage.Finished("tr1"))
        ports.cleanupDone!!(Result.success("ساعت چهار."))
        assertEquals(listOf("ساعت چهار."), ports.committed)
    }

    @Test
    fun `a cleanup error writes the whole raw text`() {
        dictateToCleanup()
        ports.cleanupDone!!(Result.failure(ApiException(502, "cleanup failed")))
        assertEquals(listOf(raw), ports.committed)
    }

    @Test
    fun `a late cleanup answer - the raw text is written at the deadline and the late answer changes nothing`() {
        ports.clockMs = 1_000 // a clock at zero reads as "not let go yet"
        dictateToCleanup()
        val done = ports.cleanupDone!!
        ports.clockMs += DictationController.answerDeadlineMs(0) + 1
        ports.runDelayed() // the deadline check
        assertEquals(listOf(raw), ports.committed)
        done(Result.success(cleaned.take(50)))
        assertEquals(listOf(raw), ports.committed)
    }

    @Test
    fun `the whole-audio path - a cut cleanup answer is not written, and the raw text is kept`() {
        controller.press()
        ports.listener!!.onOpen()
        ports.frameSink!!(ByteArray(64_000), 64_000)
        controller.release()
        ports.runDelayed() // no end from the link: the whole audio goes as one file
        ports.asyncDone!!(Result.success(raw))
        assertEquals(listOf(raw), ports.heard)
        ports.cleanupDone!!(Result.success(cleaned.take(cleaned.length / 4)))
        assertEquals(listOf(raw), ports.committed)
    }

    @Test
    fun `a cancel that stands writes nothing, and the words heard are still handed over to be kept`() {
        controller.press()
        ports.listener!!.onOpen()
        speak(ServerMessage.Final(raw))
        controller.release()
        controller.cancelProcessing() // a stray tap on the button while the last words are awaited
        ports.runDelayed() // the three seconds to undo pass
        assertTrue(ports.committed.isEmpty())
        assertEquals(listOf(raw), ports.heard)
    }

    @Test
    fun `half-space joins and punctuation do not count as lost words`() {
        val said = (1..30).joinToString(" ") { "می خوام کتاب ها رو بیارم" }
        val tidy = (1..30).joinToString(" ") { "می‌خوام کتاب‌ها رو بیارم." }
        assertTrue(KeptWords.enough(said, tidy))
        assertFalse(KeptWords.enough(said, tidy.take(tidy.length / 2)))
        assertFalse(KeptWords.enough(said, ""))
    }
}
