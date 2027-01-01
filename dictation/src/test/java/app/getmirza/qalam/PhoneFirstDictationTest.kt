package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The whole dictation with [PhoneFirstSession]: what the person has in the field, and when. */
class PhoneFirstDictationTest {
    private val base = FakePorts().apply { earlyOn = true; onPhoneChosen = false }
    private lateinit var phone: RealtimeListener
    private lateinit var server: RealtimeListener
    private val waiting = mutableListOf<() -> Unit>()
    private var offline = false
    private var commands: (String) -> VoiceCommand? = { null }
    private var opened = 0
    private var failed = false
    private val stayed = mutableListOf<String>()

    private inner class Link(private val local: Boolean) : RealtimeSession() {
        override val onDevice get() = local
        override val model get() = if (local) OfflineModelInfo("tiny-fa", "fa") else null
        override fun sendAudio(buffer: ByteArray, length: Int) = Unit
        override fun end() = Unit
        override fun cancel() = Unit
    }

    private val ports = object : DictationPorts by base {
        override fun earlyStays(text: String, origin: TextOrigin) { stayed += text }
        override fun openSession(listener: RealtimeListener, attemptId: String): RealtimeSession {
            opened++
            base.listener = listener
            if (failed) return Link(false)
            return PhoneFirstSession({ phone = it; Link(true) }, { to, _ -> server = to; Link(false) }, listener,
                phoneFailed = { failed = true },
                later = { ms, run -> if (ms == 0L) run() else waiting += run }, now = base::nowMs, settled = { offline = !it.server })
        }
    }
    private var private = false
    private val controller = DictationController(ports, { !offline }, {}, protectedNow = { private }, matchCommand = { commands(it) })

    private fun pass(ms: Long) { repeat((ms / 250).toInt()) { base.clockMs += 250; waiting.toList().also { waiting.clear() }.forEach { it() } } }

    @Before fun record() {
        controller.press()
        phone.onOpen()
        base.frameSink!!(ByteArray(32_000), 32_000)
        phone.onMessage(ServerMessage.Partial("سلم دنیا"))
    }

    @Test fun `the words are in the field at the stop, and the tidied server text takes their place`() {
        assertEquals(DictationState.Recording("سلم دنیا"), controller.state)
        controller.release()
        assertEquals("سلم دنیا", base.field)
        phone.onMessage(ServerMessage.Final("سلم دنیا خوبی "))
        phone.onMessage(ServerMessage.Finished(null))
        assertEquals("the phone's last words", "سلم دنیا خوبی", base.field)
        assertEquals("the keyboard is free", DictationState.Idle, controller.state)
        server.onMessage(ServerMessage.Final("سلام دنیا خوبی"))
        server.onMessage(ServerMessage.Finished("task-1"))
        assertEquals("سلام دنیا خوبی" to "task-1", base.cleanupArgs)
        base.cleanupDone!!(Result.success("سلام دنیا، خوبی؟"))
        assertEquals("سلام دنیا، خوبی؟", base.field)
        assertEquals("live", base.links.single()["path"])
    }

    @Test fun `the phone's engine fails in a private field - the online link goes on as before`() {
        controller.cancel()
        private = true
        record()
        phone.onFailure(IllegalStateException("model"))
        assertTrue(controller.state is DictationState.Recording)
        base.listener!!.onOpen()
        controller.release()
        base.listener!!.onMessage(ServerMessage.Final("سلام دنیا"))
        base.listener!!.onMessage(ServerMessage.Finished("t"))
        base.cleanupDone!!(Result.success("سلام دنیا."))
        assertTrue("$base.field", "سلام دنیا." in base.committed || base.field == "سلام دنیا.")
    }

    @Test fun `a new press in the wait - the phone's words stay and are kept in the history`() {
        controller.release()
        phone.onMessage(ServerMessage.Finished(null))
        controller.press()
        assertEquals(listOf("سلم دنیا"), stayed)
        assertEquals("سلم دنیا", base.field)
    }

    @Test fun `the internet goes away - the phone's words stay, no failure, no cleanup`() {
        repeat(3) { server.onFailure(java.io.IOException("reset")); pass(2_000) }
        controller.release()
        phone.onMessage(ServerMessage.Finished(null))
        assertEquals("سلم دنیا", base.field)
        assertEquals(DictationState.Idle, controller.state)
        assertEquals(null, base.cleanupArgs)
        assertEquals("phone", base.links.single()["path"])
        assertEquals("one session, no whole sound sent", 1 to null, opened to base.asyncAudio)
    }

    @Test fun `a server that never answers is left after a while`() {
        controller.release()
        phone.onMessage(ServerMessage.Finished(null))
        assertTrue(controller.awaitingBetterText)
        pass(4_250)
        assertFalse(controller.awaitingBetterText)
        assertEquals("سلم دنیا", base.field)
    }

    @Test fun `words the person changed are not replaced`() {
        controller.release()
        phone.onMessage(ServerMessage.Finished(null))
        base.type("!")
        server.onMessage(ServerMessage.Final("سلام دنیا"))
        server.onMessage(ServerMessage.Finished("t"))
        base.cleanupDone!!(Result.success("سلام دنیا."))
        assertEquals("سلم دنیا!", base.field)
    }

    @Test fun `a field that takes no early words gets one text, soon`() {
        base.earlyOn = false
        controller.release()
        phone.onMessage(ServerMessage.Finished(null))
        pass(2_250)
        assertEquals(listOf("سلم دنیا"), base.committed)
        assertEquals(listOf(TextOrigin(true, OfflineModelInfo("tiny-fa", "fa"))), base.origins)
    }

    @Test fun `no words on the phone and a dead server - the whole sound is sent as before`() {
        phone.onMessage(ServerMessage.Partial(""))
        phone.onMessage(ServerMessage.Partial(""))
        controller.release()
        phone.onMessage(ServerMessage.Finished(null))
        pass(4_250)
        assertEquals(32_000, base.asyncAudio?.size)
    }
}
