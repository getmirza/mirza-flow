package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The person moved to another field before the answer came (Enter, a new field, the keyboard restarted). The text is
 * kept in Recent Dictations, whichever path delivers it: never written into the field the person is in now.
 */
class DictationLeftFieldTest {
    private var ports = FakePorts()
    private var controller = DictationController(ports, { true }, {})

    @Before fun setUp() {
        ports = FakePorts()
        controller = DictationController(ports, { true }, {})
    }

    private fun fresh(cleanup: Boolean = true, commands: Boolean = false) {
        ports = FakePorts()
        controller = DictationController(ports, { cleanup }, {}, matchCommand = if (commands) VoiceCommands::match else { _ -> null })
    }

    private fun speak(vararg m: ServerMessage) = m.forEach { ports.listener!!.onMessage(it) }

    private fun recordAndLetGo(vararg before: ServerMessage) {
        controller.press()
        ports.listener!!.onOpen()
        speak(*before)
        controller.release()
    }

    @Test fun `a dictation the person left is kept in recent, not written into the new field`() {
        fresh(cleanup = false)
        recordAndLetGo(ServerMessage.Final("سلام دنیا"))
        assertTrue(controller.state is DictationState.Finishing)
        assertTrue(controller.leaveField())
        speak(ServerMessage.Finished("tr1"))
        assertTrue("nothing written", ports.committed.isEmpty())
        assertEquals(listOf("سلام دنیا"), ports.heard)
        assertEquals(DictationState.Idle, controller.state)
    }

    @Test fun `a dictation the person left, tidied by cleanup, is kept in recent and never written`() {
        fresh()
        recordAndLetGo(ServerMessage.Final("سلام دنیا"))
        controller.leaveField()
        speak(ServerMessage.Finished("tr1"))
        ports.cleanupDone!!(Result.success("سلام دنیا."))
        assertTrue("nothing written", ports.committed.isEmpty())
        assertTrue(ports.heard.contains("سلام دنیا."))
    }

    @Test fun `a batch send that fails after the person left keeps its partial text in recent`() {
        fresh()
        controller.press()
        ports.listener!!.onOpen()
        speak(ServerMessage.Final("سلام"))
        ports.frameSink!!(ByteArray(64_000), 64_000)
        ports.session.unsent = DictationController.LAGGING_LINK_BYTES
        controller.release()
        controller.leaveField()
        ports.asyncDone!!(Result.failure(ApiException(500, "x")))
        assertTrue("nothing written", ports.committed.isEmpty())
        assertEquals(listOf("سلام"), ports.heard)
    }

    @Test fun `a voice command after the person left is kept in recent and not run`() {
        fresh(commands = true)
        recordAndLetGo(ServerMessage.Final("خط بعد."))
        controller.leaveField()
        speak(ServerMessage.Finished("tr1"))
        assertTrue("command not run", ports.commands.isEmpty())
        assertTrue("kept in recent", ports.heard.isNotEmpty())
    }

    @Test fun `a cancel undone after the person left writes nothing into the new field`() {
        fresh(cleanup = false)
        recordAndLetGo(ServerMessage.Final("سلام"))
        controller.cancelProcessing()
        controller.leaveField()
        speak(ServerMessage.Finished("tr1"))
        controller.undoCancel()
        assertTrue("nothing written", ports.committed.isEmpty())
    }
}
