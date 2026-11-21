package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The owner can stop the wait after letting go: nothing is written (owner, 2026-11-20). */
class CancelProcessingTest {
    private val ports = FakePorts()
    private val controller = DictationController(ports, { true }, {})

    private fun speak(vararg m: ServerMessage) = m.forEach { ports.listener!!.onMessage(it) }

    private fun recordAndLetGo() {
        controller.press()
        ports.listener!!.onOpen()
        speak(ServerMessage.Final("سلام دنیا"))
        controller.release()
    }

    @Test
    fun `cancel while the text is being finished writes nothing, even when the text arrives later`() {
        recordAndLetGo()
        assertTrue(controller.state is DictationState.Finishing)

        controller.cancelProcessing()
        assertTrue(controller.cancelPending)
        ports.runDelayed() // the three seconds to undo pass
        assertEquals(DictationState.Idle, controller.state)

        speak(ServerMessage.Final("سلام دنیا"), ServerMessage.Finished("tr1"))
        assertTrue(ports.committed.isEmpty())
        assertEquals(DictationState.Idle, controller.state)
    }

    @Test
    fun `cancel while the text is being tidied writes nothing, even when tidying finishes later`() {
        recordAndLetGo()
        speak(ServerMessage.Finished("tr1"))
        assertEquals(DictationState.Cleaning, controller.state)

        controller.cancelProcessing()
        ports.cleanupDone!!(Result.success("سلام دنیا."))
        ports.runDelayed()

        assertTrue(ports.committed.isEmpty())
        assertEquals(DictationState.Idle, controller.state)
    }

    @Test
    fun `cancel does nothing while listening, so a stray tap never loses a recording`() {
        controller.press()
        ports.listener!!.onOpen()
        controller.cancelProcessing()
        assertTrue(controller.state is DictationState.Recording)
        assertTrue(ports.micOn)
    }

    @Test
    fun `a new dictation works right after a cancel`() {
        recordAndLetGo()
        controller.cancelProcessing()
        recordAndLetGo()
        speak(ServerMessage.Finished("tr2"))
        ports.cleanupDone!!(Result.success("سلام دنیا."))
        assertEquals(listOf("سلام دنیا."), ports.committed)
    }

    @Test
    fun `a cancel is recorded with how long the person waited`() {
        ports.clockMs = 1_000
        recordAndLetGo()
        ports.clockMs = 4_000
        controller.cancelProcessing()
        ports.runDelayed()
        val t = ports.timings.single()
        assertEquals(true, t["cancelled"])
        assertEquals("finishing", t["cancelled_during"])
        assertEquals(3_000L, t["release_to_cancel_ms"])
    }

    // Owner, 21 Nov: a cancel can be taken back for three seconds.
    @Test
    fun `undo within three seconds writes the text that arrived meanwhile`() {
        recordAndLetGo()
        speak(ServerMessage.Finished("tr1"))
        controller.cancelProcessing()
        ports.cleanupDone!!(Result.success("سلام دنیا."))
        assertTrue(ports.committed.isEmpty()) // held, not written
        controller.undoCancel()
        assertEquals(listOf("سلام دنیا."), ports.committed)
        assertTrue(!controller.cancelPending)
        ports.runDelayed() // the old timer must not cancel anything now
        assertEquals(listOf("سلام دنیا."), ports.committed)
    }

    @Test
    fun `undo before the text arrives lets the wait go on and writes it when it comes`() {
        recordAndLetGo()
        controller.cancelProcessing()
        controller.undoCancel()
        ports.runDelayed()
        speak(ServerMessage.Finished("tr1"))
        ports.cleanupDone!!(Result.success("سلام دنیا."))
        assertEquals(listOf("سلام دنیا."), ports.committed)
    }

    @Test
    fun `a new dictation inside the undo window confirms the cancel`() {
        recordAndLetGo()
        speak(ServerMessage.Finished("tr1"))
        controller.cancelProcessing()
        ports.cleanupDone!!(Result.success("قبلی"))
        assertEquals(DictationState.Idle, controller.state)
        recordAndLetGo()
        controller.undoCancel() // nothing to undo any more
        assertTrue(ports.committed.isEmpty())
    }

    @Test
    fun `closing the keyboard inside the undo window keeps the cancel and drops the recording`() {
        recordAndLetGo()
        controller.cancelProcessing()
        controller.cancel()
        assertTrue(!controller.cancelPending)
        speak(ServerMessage.Finished("tr1"))
        assertTrue(ports.committed.isEmpty())
    }
}
