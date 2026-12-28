package app.getmirza.qalam

import app.getmirza.qalam.BubbleGesture.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BubbleLogicTest {
    private fun gesture() = BubbleGesture(slop = 8f)

    /**
     * Owner, 24 Nov: two dictations in the full keyboard 1.0.8 were cut at exactly 29.9 s of audio and sent again as a
     * file later. The owner's phone sleeps after 30 s without a touch; the sleeping screen closed the keyboard, which cancels
     * the dictation. The keyboard holds the screen on from the tap until the words are written.
     */
    @Test
    fun `keyboard holds the screen on for the whole dictation`() {
        for (s in listOf(DictationState.Connecting, DictationState.Recording("سلام"), DictationState.AsyncRecording("…"),
            DictationState.Finishing("سلام"), DictationState.Cleaning)) {
            assertTrue(s.toString(), keyboardKeepsScreenAwake(s))
        }
        assertFalse(keyboardKeepsScreenAwake(DictationState.Idle))
        assertFalse(keyboardKeepsScreenAwake(DictationState.Failed("x")))
    }

    // ——— Gestures ———

    @Test
    fun `quick tap is a tap`() {
        val g = gesture()
        g.down(canHold = true)
        assertEquals(Action.TAP, g.up())
    }

    @Test
    fun `hold past the timeout starts dictation and release stops it`() {
        val g = gesture()
        g.down(canHold = true)
        assertEquals(Action.START_HOLD, g.holdElapsed())
        assertEquals(Action.STOP_HOLD, g.up())
    }

    @Test
    fun `hold does not arm while dictation is already running so a tap can stop it`() {
        val g = gesture()
        g.down(canHold = false)
        assertFalse(g.holdArmed)
        assertEquals(Action.NONE, g.holdElapsed())
        assertEquals(Action.TAP, g.up())
    }

    @Test
    fun `movement within slop stays a tap`() {
        val g = gesture()
        g.down(canHold = true)
        assertEquals(Action.NONE, g.move(3f, -4f))
        assertEquals(Action.TAP, g.up())
    }

    @Test
    fun `movement beyond slop becomes a drag and release ends the drag without a tap`() {
        val g = gesture()
        g.down(canHold = true)
        assertEquals(Action.DRAG_MOVE, g.move(20f, 0f))
        assertEquals(Action.NONE, g.holdElapsed()) // timeout fires late: must not start dictation
        assertEquals(Action.DRAG_MOVE, g.move(30f, 5f))
        assertEquals(Action.DRAG_END, g.up())
    }

    @Test
    fun `moving while holding does not turn into a drag`() {
        val g = gesture()
        g.down(canHold = true)
        g.holdElapsed()
        assertEquals(Action.NONE, g.move(100f, 100f))
        assertEquals(Action.STOP_HOLD, g.up())
    }

    @Test
    fun `cancel before hold fires does nothing and is never a tap`() {
        val g = gesture()
        g.down(canHold = true)
        assertEquals(Action.NONE, g.cancel())
        assertEquals(Action.NONE, g.holdElapsed())
        assertEquals(Action.NONE, g.up())
    }

    @Test
    fun `cancel while holding ends the recording so speech is kept`() {
        val g = gesture()
        g.down(canHold = true)
        g.holdElapsed()
        assertEquals(Action.STOP_HOLD, g.cancel())
        assertEquals(Action.NONE, g.up())
    }

    @Test
    fun `cancel while dragging settles the drag without dismissing`() {
        val g = gesture()
        g.down(canHold = true)
        g.move(50f, 50f)
        assertEquals(Action.DRAG_ABORT, g.cancel())
        assertEquals(Action.NONE, g.up())
    }

    @Test
    fun `a new gesture starts clean after a cancelled one`() {
        val g = gesture()
        g.down(canHold = true)
        g.move(50f, 0f)
        g.cancel()
        g.down(canHold = true)
        assertEquals(Action.TAP, g.up())
    }

    // ——— Keep screen on ———

    @Test
    fun `screen stays awake only while connecting or recording`() {
        assertTrue(keepsScreenAwake(DictationState.Connecting))
        assertTrue(keepsScreenAwake(DictationState.Recording("")))
        assertTrue(keepsScreenAwake(DictationState.AsyncRecording("x")))
        assertFalse(keepsScreenAwake(DictationState.Idle))
        assertFalse(keepsScreenAwake(DictationState.Finishing("")))
        assertFalse(keepsScreenAwake(DictationState.Cleaning))
        assertFalse(keepsScreenAwake(DictationState.Failed("x")))
    }

    @Test
    fun `keep awake flag is set and cleared without touching other flags`() {
        val base = 0x28
        val on = withKeepScreenOn(base, true)
        assertEquals(base or android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON, on)
        assertEquals(base, withKeepScreenOn(on, false))
        assertEquals(base, withKeepScreenOn(base, false))
    }

    // ——— Keep-awake flags lifecycle ———

    private class Window(initial: Int = 0x28) {
        val writes = mutableListOf<Int>()
        val flags = KeepAwakeFlags(initial) { writes.add(it) }
        val awake get() = flags.flags and android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0
    }

    @Test
    fun `flag is set when recording starts and cleared when it stops`() {
        val w = Window()
        w.flags.update(DictationState.Idle)
        assertFalse(w.awake)
        assertTrue(w.writes.isEmpty()) // no needless window updates
        w.flags.update(DictationState.Recording(""))
        assertTrue(w.awake)
        w.flags.update(DictationState.Recording("live text")) // live transcript updates
        assertEquals(1, w.writes.size)
        w.flags.update(DictationState.Finishing(""))
        assertFalse(w.awake)
        assertEquals(2, w.writes.size)
    }

    @Test
    fun `flag is cleared on error and on cancel to idle`() {
        val w = Window()
        w.flags.update(DictationState.Connecting)
        assertTrue(w.awake)
        w.flags.update(DictationState.Failed("x"))
        assertFalse(w.awake)
        w.flags.update(DictationState.AsyncRecording("x"))
        assertTrue(w.awake)
        w.flags.update(DictationState.Idle)
        assertFalse(w.awake)
    }

    @Test
    fun `release clears the flag for destroy and detach and keeps other flags`() {
        val w = Window(0x28)
        w.flags.update(DictationState.Recording(""))
        w.flags.release()
        assertFalse(w.awake)
        assertEquals(0x28, w.flags.flags)
        w.flags.release() // idempotent
        assertEquals(2, w.writes.size)
    }

    // ——— Touch driver against the real dictation controller ———

    private class Host(val controller: DictationController) : BubbleHost {
        var moves = 0
        var dragEnds = mutableListOf<Boolean>()
        var holdScheduled = false
        override fun isIdle() = controller.state is DictationState.Idle || controller.state is DictationState.Failed
        override fun startDictation() = controller.press()
        override fun stopDictation() = controller.release()
        override fun toggle() {
            when (controller.state) {
                DictationState.Idle, is DictationState.Failed -> controller.press()
                is DictationState.Recording, is DictationState.AsyncRecording -> controller.release()
                else -> Unit
            }
        }
        var menus = 0
        override fun cancelDictation() = controller.cancel()
        override fun openMenu() { menus++ }
        override fun dragBy(dx: Float, dy: Float) { moves++ }
        override fun endDrag(allowDismiss: Boolean) { dragEnds.add(allowDismiss) }
        override fun scheduleHold(delayMs: Long) { holdScheduled = true }
        override fun cancelHold() { holdScheduled = false }
    }

    /**
     * Touch events carry their own times: a press goes down at [now] and lifts [PRESS_MS] later; the next press comes
     * [tapGapMs] after that lift (a second apart unless a test is about double taps).
     */
    private class Rig(var tapGapMs: Long = 1_000) {
        var now = 0L
        val ports = TouchPorts()
        val controller = DictationController(ports, { false }, { })
        val host = Host(controller)
        val driver = BubbleTouchDriver(8f, host, 350)
        fun down() = driver.down(now)
        fun up() { now += PRESS_MS; driver.up(now); now += tapGapMs }
        fun cancel() { now += PRESS_MS; driver.cancel(now); now += tapGapMs }
    }

    // Owner, 16 Nov: double tap opens the menu of recent dictations.
    @Test
    fun `a double tap drops the just-started dictation and opens the menu`() {
        val r = Rig(tapGapMs = 150)
        r.down(); r.up()
        assertTrue(r.controller.state is DictationState.Recording) // the first tap starts at once, no waiting
        r.down(); r.up()
        assertEquals(1, r.host.menus)
        assertTrue(r.controller.state is DictationState.Idle)
        assertFalse(r.ports.micOn)
    }

    // Owner, 21 Nov: the menu stopped opening. Starting the microphone on the first tap can hold the phone for a
    // moment, so the second tap is handled late; only the touch times decide, not when the taps are handled.
    @Test
    fun `a double tap opens the menu even when the first tap is handled slowly`() {
        val r = Rig()
        r.driver.down(0); r.driver.up(90) // the first tap starts dictation; the phone is busy for a while
        r.driver.down(330); r.driver.up(420) // a normal double tap: 240 ms between lift and the next press
        assertEquals(1, r.host.menus)
        assertTrue(r.controller.state is DictationState.Idle)
    }

    @Test
    fun `a second press well after the lift is a stop, not a double tap`() {
        val r = Rig()
        r.driver.down(0); r.driver.up(90)
        r.ports.listener!!.onOpen()
        r.driver.down(700); r.driver.up(790)
        assertEquals(0, r.host.menus)
        assertTrue(r.controller.state is DictationState.Finishing)
    }

    @Test
    fun `a long second press soon after the first tap stops and keeps the speech`() {
        val r = Rig()
        r.driver.down(0); r.driver.up(90)
        r.ports.listener!!.onOpen()
        r.driver.down(250); r.driver.up(2_250) // pressed for two seconds
        assertEquals(0, r.host.menus)
        assertTrue(r.controller.state is DictationState.Finishing)
    }

    @Test
    fun `a drag between two taps ends the double tap window`() {
        val r = Rig()
        r.driver.down(0); r.driver.up(90)
        r.ports.listener!!.onOpen()
        r.driver.down(150); r.driver.move(40f, 0f); r.driver.up(250) // moves the bubble
        r.driver.down(400); r.driver.up(460)
        assertEquals(0, r.host.menus)
        assertTrue(r.controller.state is DictationState.Finishing)
    }

    @Test
    fun `two slow taps are start and stop, not a double tap`() {
        val r = Rig(tapGapMs = 1_000)
        r.down(); r.up()
        r.ports.listener!!.onOpen()
        r.down(); r.up()
        assertEquals(0, r.host.menus)
        assertTrue(r.controller.state is DictationState.Finishing)
    }

    @Test
    fun `a quick tap after a tap that stopped dictation starts a new one, not the menu`() {
        val r = Rig(tapGapMs = 1_000)
        r.down(); r.up() // start
        r.ports.listener!!.onOpen()
        r.tapGapMs = 100
        r.down(); r.up() // stop, a second later
        r.down(); r.up() // quick tap after the stop
        assertEquals(0, r.host.menus)
    }

    @Test
    fun `press and hold starts recording and release stops it`() {
        val r = Rig()
        r.down()
        assertTrue(r.host.holdScheduled)
        assertEquals(0, r.ports.opened) // nothing before the hold timeout
        r.driver.holdFired()
        assertTrue(r.controller.state is DictationState.Recording)
        assertTrue(r.ports.micOn)
        r.ports.listener!!.onOpen()
        r.up()
        assertTrue(r.controller.state is DictationState.Finishing)
        assertFalse(r.ports.micOn)
    }

    @Test
    fun `tap toggles on then off`() {
        val r = Rig()
        r.down(); r.up()
        assertTrue(r.controller.state is DictationState.Recording)
        r.ports.listener!!.onOpen()
        r.down(); r.up()
        assertTrue(r.controller.state is DictationState.Finishing)
    }

    @Test
    fun `holding while already recording is a tap to stop not a new hold`() {
        val r = Rig()
        r.down(); r.up()
        r.ports.listener!!.onOpen()
        r.down()
        assertFalse(r.host.holdScheduled)
        r.driver.holdFired()
        assertTrue(r.controller.state is DictationState.Recording)
        r.up()
        assertTrue(r.controller.state is DictationState.Finishing)
    }

    @Test
    fun `drag never starts recording even if the hold timer fires late`() {
        val r = Rig()
        r.down()
        r.driver.move(30f, 0f)
        assertFalse(r.host.holdScheduled)
        r.driver.holdFired()
        r.driver.move(60f, 0f)
        r.up()
        assertEquals(DictationState.Idle, r.controller.state)
        assertEquals(0, r.ports.opened)
        assertEquals(listOf(true), r.host.dragEnds)
        assertEquals(2, r.host.moves)
    }

    @Test
    fun `cancelled drag settles without dismissal and without recording`() {
        val r = Rig()
        r.down(); r.driver.move(30f, 0f); r.cancel()
        assertEquals(listOf(false), r.host.dragEnds)
        assertEquals(0, r.ports.opened)
    }

    @Test
    fun `cancel while holding ends the recording`() {
        val r = Rig()
        r.down(); r.driver.holdFired()
        r.ports.listener!!.onOpen()
        r.cancel()
        assertTrue(r.controller.state is DictationState.Finishing)
    }

    @Test
    fun `cancel before the hold fires does not start or toggle`() {
        val r = Rig()
        r.down(); r.cancel(); r.driver.holdFired()
        assertEquals(DictationState.Idle, r.controller.state)
    }
}

private class TouchPorts : DictationPorts {
    var listener: RealtimeListener? = null
    var opened = 0
    var micOn = false
    override fun openSession(listener: RealtimeListener, attemptId: String): RealtimeSession {
        opened++
        this.listener = listener
        return RealtimeSession()
    }
    override fun startMic(onFrame: (ByteArray, Int) -> Unit, onError: (Throwable) -> Unit): Boolean { micOn = true; return true }
    override fun stopMic() { micOn = false }
    override fun cleanup(raw: String, taskUid: String?, done: (Result<String>) -> Unit) = Unit
    override fun commit(text: String) = Unit
    override fun post(block: () -> Unit) = block()
    override fun postDelayed(delayMs: Long, block: () -> Unit) = Unit
    override fun transcribeAsync(audio: ByteArray, attemptId: String, warmMs: Long, done: (Result<String>) -> Unit) = Unit
}

/** How long a finger stays down on a tap in these tests. */
private const val PRESS_MS = 60L
