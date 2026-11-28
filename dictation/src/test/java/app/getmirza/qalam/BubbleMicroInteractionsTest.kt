package app.getmirza.qalam

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The floating button's four everyday moves, end to end through the real touch driver, the real tap action
 * ([bubbleTap]) and the real dictation controller; only the microphone, the link and the clean-up are fakes
 * (owner, 21 Nov: "write tests for these micro-interactions and make sure they run fully every time").
 * They run with every build: the release script runs the unit tests before it builds.
 */
class BubbleMicroInteractionsTest {
    private val ports = FakePorts()
    private val controller = DictationController(ports, { true }, {})
    private var menus = 0
    private val secondTaps = mutableListOf<Triple<Long, Long, Boolean>>()

    private val host = object : BubbleHost {
        override fun heardNothing() = controller.heardNothing()
        override fun isIdle() = !controller.cancelPending &&
            (controller.state is DictationState.Idle || controller.state is DictationState.Failed)
        override fun startDictation() = controller.press()
        override fun stopDictation() = controller.release()
        override fun toggle() = bubbleTap(controller) { controller.press() }
        override fun cancelDictation() = controller.cancel()
        override fun openMenu() { menus++ }
        override fun secondTap(gapMs: Long, pressMs: Long, menu: Boolean) { secondTaps += Triple(gapMs, pressMs, menu) }
        override fun dragBy(dx: Float, dy: Float) {}
        override fun endDrag(allowDismiss: Boolean) {}
        override fun scheduleHold(delayMs: Long) {}
        override fun cancelHold() {}
    }
    private val driver = BubbleTouchDriver(8f, host, HOLD_MS)

    private fun tap(downAt: Long, pressMs: Long = 80) { driver.down(downAt); driver.up(downAt + pressMs) }

    /** One microphone frame: 100 ms of 16 kHz mono 16-bit audio, every byte [tag] so its place can be checked. */
    private fun frame(tag: Int) = ByteArray(3200) { tag.toByte() }.also { ports.frameSink!!(it, it.size) }

    private fun speak(vararg m: ServerMessage) = m.forEach { ports.listener!!.onMessage(it) }

    // ---- 1. Tap to start, speak, tap to stop: every sound from the first tap to the second is sent, then cleaned up.

    @Test
    fun `tap, speak, tap - all audio from the first tap to the second is sent, then the cleaned text is typed`() {
        tap(0)
        assertTrue("the first tap starts at once", controller.state is DictationState.Recording)
        assertTrue(ports.micOn)

        // Speech before the link is open (the first seconds) and after it.
        val early = listOf(frame(1), frame(2))
        ports.listener!!.onOpen()
        val late = listOf(frame(3), frame(4), frame(5))

        tap(2_000)
        assertFalse("the second tap stops the microphone", ports.micOn)
        assertTrue("and ends the link", ports.session.ended)
        assertEquals(0, menus)

        val expected = (early + late).fold(ByteArray(0)) { all, f -> all + f }
        assertArrayEquals("every frame, first to last, in order", expected, ports.session.audio.toByteArray())

        speak(ServerMessage.Final("سلام دنیا"), ServerMessage.Finished("t1"))
        assertEquals(DictationState.Cleaning, controller.state)
        ports.cleanupDone!!(Result.success("سلام دنیا."))
        assertEquals(listOf("سلام دنیا."), ports.committed)
        assertEquals(DictationState.Idle, controller.state)
    }

    // ---- 2. Hold to talk: recording while held, sent on release.

    @Test
    fun `hold, speak, let go - the speech is sent and typed`() {
        driver.down(0)
        driver.holdFired()
        assertTrue(controller.state is DictationState.Recording)
        ports.listener!!.onOpen()
        val spoken = listOf(frame(7), frame(8))
        driver.up(3_000)
        assertFalse(ports.micOn)
        assertTrue(ports.session.ended)
        assertArrayEquals(spoken.fold(ByteArray(0)) { a, f -> a + f }, ports.session.audio.toByteArray())

        speak(ServerMessage.Final("یک جمله"), ServerMessage.Finished("t2"))
        ports.cleanupDone!!(Result.success("یک جمله."))
        assertEquals(listOf("یک جمله."), ports.committed)
    }

    // ---- 3. A tap while the text is being cleaned up cancels it (and can be undone for three seconds).

    @Test
    fun `a tap during clean-up cancels it - nothing is typed after the three seconds`() {
        tap(0)
        ports.listener!!.onOpen()
        frame(1)
        tap(2_000)
        speak(ServerMessage.Final("نه این را"), ServerMessage.Finished("t3"))
        assertEquals(DictationState.Cleaning, controller.state)

        tap(4_000)
        assertTrue("cancelled, the undo window is open", controller.cancelPending)
        assertEquals(0, menus)
        ports.cleanupDone!!(Result.success("نه این را."))
        ports.runDelayed() // three seconds pass
        assertTrue(ports.committed.isEmpty())
        assertEquals(DictationState.Idle, controller.state)
    }

    /** Owner, 28 Nov: "three seconds is too long for the cancel; make it one second". */
    @Test
    fun `the cancel can be taken back for one second, not three`() {
        tap(0)
        ports.listener!!.onOpen()
        frame(1)
        tap(2_000)
        speak(ServerMessage.Final("یک ثانیه"), ServerMessage.Finished("t5"))
        ports.delays.clear()
        tap(4_000) // cancel
        assertTrue("cancelled", controller.cancelPending)
        assertEquals("the undo window is one second", listOf(1_000L), ports.delays)
    }

    @Test
    fun `a second tap within three seconds of the cancel takes it back and the text is typed`() {
        tap(0)
        ports.listener!!.onOpen()
        frame(1)
        tap(2_000)
        speak(ServerMessage.Final("بماند"), ServerMessage.Finished("t4"))
        tap(4_000) // cancel
        ports.cleanupDone!!(Result.success("بماند."))
        tap(5_000) // undo
        assertEquals(listOf("بماند."), ports.committed)
    }

    // ---- Owner, 28 Nov: Enter during a dictation takes the words as they are and goes on; no tidy, nothing wiped.

    @Test
    fun `Enter during the tidy writes the words as said and the late tidy is dropped`() {
        tap(0)
        ports.listener!!.onOpen()
        frame(1)
        tap(2_000)
        speak(ServerMessage.Final("سلام خوبی"), ServerMessage.Finished("t6"))
        assertEquals(DictationState.Cleaning, controller.state)
        assertTrue("taken", controller.acceptNow())
        assertEquals(listOf("سلام خوبی"), ports.committed)
        assertEquals(DictationState.Idle, controller.state)
        ports.cleanupDone!!(Result.success("سلام، خوبی؟"))
        ports.runDelayed()
        assertEquals("the tidy that came late is not written", listOf("سلام خوبی"), ports.committed)
    }

    @Test
    fun `Enter while the last words are awaited writes what was heard and later words are dropped`() {
        tap(0)
        ports.listener!!.onOpen()
        frame(1)
        speak(ServerMessage.Final("تا اینجا"))
        tap(2_000)
        assertTrue("still waiting: ${controller.state}", controller.state is DictationState.Finishing)
        assertTrue(controller.acceptNow())
        assertEquals(listOf("تا اینجا"), ports.committed)
        assertEquals(DictationState.Idle, controller.state)
    }

    @Test
    fun `Enter with nothing under way or nothing heard leaves Enter alone`() {
        assertFalse("idle", controller.acceptNow())
        tap(0)
        ports.listener!!.onOpen()
        frame(1)
        assertFalse("nothing heard yet", controller.acceptNow())
        assertTrue(ports.committed.isEmpty())
    }

    /** Review of 28 Nov, finding 1: words that clean to nothing are not taken; the recording goes on, mic and link. */
    @Test
    fun `Enter with only a blank-audio tag heard leaves the recording running`() {
        tap(0)
        ports.listener!!.onOpen()
        frame(1)
        speak(ServerMessage.Final("[BLANK_AUDIO]"))
        assertFalse(controller.acceptNow())
        assertTrue("still recording: ${controller.state}", controller.state is DictationState.Recording)
        assertTrue(ports.committed.isEmpty())
    }

    /** Review of 28 Nov, findings 2 and 3: moved on with no words shown yet, the late answer is kept, never written. */
    @Test
    fun `moving on before any words show sends the late answer to the recent list, not the field`() {
        tap(0)
        ports.listener!!.onOpen()
        frame(1)
        tap(2_000) // let go before any words came
        assertTrue("waiting: ${controller.state}", controller.state is DictationState.Finishing)
        assertFalse("nothing to take yet", controller.acceptNow())
        assertTrue(controller.leaveField())
        speak(ServerMessage.Final("دیر رسید"), ServerMessage.Finished("t7"))
        ports.cleanupDone?.invoke(Result.success("دیر رسید."))
        ports.runDelayed()
        assertTrue("not written: ${ports.committed}", ports.committed.isEmpty())
        assertTrue("kept: ${ports.heard}", ports.heard.any { "دیر رسید" in it })
        // The next dictation writes again.
        tap(10_000)
        ports.listener!!.onOpen()
        frame(11)
        tap(12_000)
        speak(ServerMessage.Final("بعدی"), ServerMessage.Finished("t8"))
        ports.cleanupDone?.invoke(Result.success("بعدی."))
        assertEquals(listOf("بعدی."), ports.committed)
    }

    // ---- 4. Double tap opens the list of recent dictations; nothing is recorded or typed.

    @Test
    fun `double tap opens the recent list and drops the just-started dictation`() {
        tap(0)
        tap(80 + 250) // 250 ms after the first lift
        assertEquals(1, menus)
        assertFalse(ports.micOn)
        assertEquals("not a failed dictation («صدایی شنیده نشد»)", DictationState.Idle, controller.state)
        assertTrue(ports.committed.isEmpty())
        assertEquals(listOf(Triple(250L, 80L, true)), secondTaps)
    }

    @Test
    fun `a slower double tap, up to half a second between the taps, still opens the list`() {
        tap(0)
        tap(80 + 480)
        assertEquals(1, menus)
        assertEquals(DictationState.Idle, controller.state)
    }

    @Test
    fun `the owner's double taps on 0_3_30 (835 and 1018 ms apart, nothing said yet) open the list`() {
        for (gap in listOf(835L, 1_018L)) {
            menus = 0
            tap(0)
            ports.listener!!.onOpen()
            tap(80 + gap)
            assertEquals("gap $gap ms", 1, menus)
            assertEquals(DictationState.Idle, controller.state)
            assertTrue(ports.committed.isEmpty())
        }
    }

    @Test
    fun `two taps a second apart after speech was heard are start and stop, not the list`() {
        tap(0)
        ports.listener!!.onOpen()
        ports.listener!!.onMessage(ServerMessage.Partial("سلام"))
        tap(1_100)
        assertEquals(0, menus)
        assertTrue(controller.state is DictationState.Finishing)
        assertEquals(false, secondTaps.single().third)
    }

    @Test
    fun `a second tap long after the start is a stop, even with nothing heard`() {
        tap(0)
        ports.listener!!.onOpen()
        tap(3_000)
        assertEquals(0, menus)
    }

    private companion object {
        const val HOLD_MS = 350L
    }
}
