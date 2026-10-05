package ir.getmirza.flow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DictationControllerTest {
    private lateinit var ports: FakePorts
    private lateinit var states: MutableList<DictationState>
    private var cleanupOn = true
    private lateinit var controller: DictationController

    @Before
    fun setUp() {
        ports = FakePorts()
        states = mutableListOf()
        cleanupOn = true
        controller = DictationController(ports, { cleanupOn }, { states.add(it) })
    }

    private fun speak(vararg messages: ServerMessage) = messages.forEach { ports.listener!!.onMessage(it) }

    @Test
    fun `happy path commits cleaned text`() {
        controller.press()
        ports.listener!!.onOpen()
        assertTrue(ports.micOn)
        speak(ServerMessage.Final("خب سلام "), ServerMessage.Partial("دنیا"))
        assertEquals(DictationState.Recording("خب سلام دنیا"), controller.state)

        controller.release()
        assertTrue(!ports.micOn)
        assertTrue(ports.session.ended)
        speak(ServerMessage.Final("دنیا"), ServerMessage.Finished("tr1"))

        assertEquals(DictationState.Cleaning, controller.state)
        assertEquals("خب سلام دنیا" to "tr1", ports.cleanupArgs)
        ports.cleanupDone!!(Result.success("سلام دنیا."))

        assertEquals(listOf("سلام دنیا."), ports.committed)
        assertEquals(DictationState.Idle, controller.state)
    }

    @Test
    fun `cleanup failure still inserts raw text`() {
        controller.press()
        ports.listener!!.onOpen()
        speak(ServerMessage.Final("سلام"))
        controller.release()
        speak(ServerMessage.Finished(null))
        ports.cleanupDone!!(Result.failure(ApiException(402, "اعتبار کافی نیست")))

        assertEquals(listOf("سلام"), ports.committed)
        assertTrue(controller.state is DictationState.Failed)
    }

    @Test
    fun `cleanup disabled inserts raw text directly`() {
        cleanupOn = false
        controller.press()
        ports.listener!!.onOpen()
        speak(ServerMessage.Final("سلام"))
        controller.release()
        speak(ServerMessage.Finished("tr1"))

        assertEquals(null, ports.cleanupArgs)
        assertEquals(listOf("سلام"), ports.committed)
        assertEquals(DictationState.Idle, controller.state)
    }

    @Test
    fun `release while connecting stops right after open`() {
        controller.press()
        controller.release()
        assertEquals(DictationState.Connecting, controller.state)
        ports.listener!!.onOpen()

        assertTrue(ports.session.ended)
        assertTrue(!ports.micOn)
        assertTrue(controller.state is DictationState.Finishing)
    }

    @Test
    fun `empty transcript fails without committing`() {
        controller.press()
        ports.listener!!.onOpen()
        controller.release()
        speak(ServerMessage.Finished("tr1"))

        assertTrue(ports.committed.isEmpty())
        assertEquals(DictationState.Failed("صدایی شنیده نشد"), controller.state)
    }

    @Test
    fun `mic failure fails and cancels socket`() {
        ports.micAvailable = false
        controller.press()
        ports.listener!!.onOpen()

        assertTrue(controller.state is DictationState.Failed)
        assertTrue(ports.session.cancelled)
    }

    @Test
    fun `unauthorized socket asks to sign in again`() {
        controller.press()
        ports.listener!!.onFailure(ApiException(401, "unauthorized"))
        assertEquals(DictationState.Failed("دوباره وارد حساب میرزا شوید"), controller.state)
    }

    @Test
    fun `server error message fails session`() {
        controller.press()
        ports.listener!!.onOpen()
        speak(ServerMessage.Error("Audio buffer exceeds limit"))
        assertEquals(DictationState.Failed("Audio buffer exceeds limit"), controller.state)
        assertTrue(!ports.micOn)
    }

    @Test
    fun `cancel during cleaning drops late result`() {
        controller.press()
        ports.listener!!.onOpen()
        speak(ServerMessage.Final("سلام"))
        controller.release()
        speak(ServerMessage.Finished(null))
        controller.cancel()
        ports.cleanupDone!!(Result.success("سلام."))

        assertTrue(ports.committed.isEmpty())
        assertEquals(DictationState.Idle, controller.state)
    }

    @Test
    fun `press is ignored while busy and allowed after failure`() {
        controller.press()
        val first = ports.openCount
        controller.press()
        assertEquals(first, ports.openCount)

        ports.listener!!.onFailure(RuntimeException("net"))
        controller.press()
        assertEquals(first + 1, ports.openCount)
    }

    @Test
    fun `audio frames go to the session`() {
        controller.press()
        ports.listener!!.onOpen()
        ports.frameSink!!(ByteArray(4), 4)
        assertEquals(1, ports.session.frames)
    }
}

private class FakeSession {
    var ended = false
    var cancelled = false
    var frames = 0
}

private class FakePorts : DictationPorts {
    var listener: RealtimeListener? = null
    var session = FakeSession()
    var openCount = 0
    var micOn = false
    var micAvailable = true
    var frameSink: ((ByteArray, Int) -> Unit)? = null
    var cleanupArgs: Pair<String, String?>? = null
    var cleanupDone: ((Result<String>) -> Unit)? = null
    val committed = mutableListOf<String>()

    override fun openSession(listener: RealtimeListener): RealtimeSession {
        openCount++
        this.listener = listener
        session = FakeSession()
        val s = session
        return object : RealtimeSession() {
            override fun sendAudio(buffer: ByteArray, length: Int) { s.frames++ }
            override fun end() { s.ended = true }
            override fun cancel() { s.cancelled = true }
        }
    }

    override fun startMic(onFrame: (ByteArray, Int) -> Unit): Boolean {
        if (!micAvailable) return false
        micOn = true
        frameSink = onFrame
        return true
    }

    override fun stopMic() {
        micOn = false
    }

    override fun cleanup(raw: String, taskUid: String?, done: (Result<String>) -> Unit) {
        cleanupArgs = raw to taskUid
        cleanupDone = done
    }

    override fun commit(text: String) {
        committed.add(text)
    }

    override fun post(block: () -> Unit) = block()
}
