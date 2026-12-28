package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DictationSpoolTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var store: DictationSpoolStore
    private lateinit var ports: FakePorts
    private lateinit var controller: DictationController

    @Before fun setUp() {
        store = DictationSpoolStore(tmp.newFolder("spool"))
        ports = FakePorts()
        controller = DictationController(ports, { false }, { }, store)
    }

    private fun files() = tmp.root.resolve("spool").listFiles().orEmpty().toList()

    private fun speakFrame() = ports.frameSink!!(ByteArray(3200) { 1 }, 3200)

    @Test fun `audio reaches the disk from the first frame, before any connection`() {
        controller.press()
        speakFrame()
        assertEquals(1, files().size)
        assertEquals(3200L, files().single().length())
    }

    @Test fun `delivered text removes the audio file`() {
        controller.press()
        ports.listener!!.onOpen()
        speakFrame()
        ports.listener!!.onMessage(ServerMessage.Final("سلام"))
        controller.release()
        ports.listener!!.onMessage(ServerMessage.Finished(null))
        assertEquals(listOf("سلام"), ports.committed)
        assertTrue(files().isEmpty())
    }

    @Test fun `cancelled dictation keeps its audio for recovery`() {
        controller.press()
        speakFrame()
        controller.cancel()
        assertEquals(1, files().size)
        assertEquals(3200L, files().single().length())
    }

    // Review of 19214b52: after a new link the words on the screen may be the lost link's, part of the recording only.
    @Test fun `a server error after a new link writes the words shown and keeps the audio for recovery`() {
        controller.press()
        ports.listener!!.onOpen()
        repeat(6) { speakFrame() }
        ports.listener!!.onMessage(ServerMessage.Final("سلام دنیا "))
        ports.listener!!.onFailure(RuntimeException("Connection reset"))
        ports.listener!!.onOpen()
        controller.release()
        ports.listener!!.onMessage(ServerMessage.Error("boom"))
        assertEquals(listOf("سلام دنیا"), ports.committed)
        assertEquals("the audio stays", 1, files().size)
    }

    @Test fun `a server error on the first link writes its words and removes the audio, as before`() {
        controller.press()
        ports.listener!!.onOpen()
        repeat(6) { speakFrame() }
        ports.listener!!.onMessage(ServerMessage.Final("سلام دنیا "))
        controller.release() // while the person speaks an error only moves the recording to another link
        ports.listener!!.onMessage(ServerMessage.Error("boom"))
        assertEquals(listOf("سلام دنیا"), ports.committed)
        assertTrue(files().isEmpty())
    }

    @Test fun `failed dictation keeps its audio for recovery`() {
        controller.press()
        ports.listener!!.onOpen()
        speakFrame()
        controller.release()
        ports.listener!!.onMessage(ServerMessage.Error("boom"))
        assertTrue(controller.state is DictationState.Failed)
        assertEquals(1, files().size)
    }

    @Test fun `silence that produced no text is not kept`() {
        controller.press()
        ports.listener!!.onOpen()
        speakFrame()
        controller.release()
        ports.listener!!.onMessage(ServerMessage.Finished(null))
        assertTrue(controller.state is DictationState.Failed)
        assertTrue(files().isEmpty())
    }

    // ---- Protected attempts (C2 review 2, finding 1): private mode or a sensitive field, bound when recording starts ----

    private var kept = 0
    private fun protectedController(protectedNow: () -> Boolean) {
        controller = DictationController(ports, { false }, { }, store, onAudioKept = { kept++ }, protectedNow = protectedNow)
    }

    @Test fun `a protected attempt writes no audio to the disk`() {
        protectedController { true }
        controller.press()
        repeat(10) { speakFrame() }
        assertTrue(controller.attemptProtected)
        assertTrue(files().isEmpty())
    }

    @Test fun `a cancelled protected attempt leaves nothing behind and asks for no later try`() {
        protectedController { true }
        controller.press()
        repeat(10) { speakFrame() }
        controller.cancel()
        assertTrue(files().isEmpty())
        assertEquals(0, kept)
    }

    @Test fun `a failed protected attempt leaves nothing behind and does not promise text later`() {
        protectedController { true }
        controller.press()
        ports.listener!!.onOpen()
        repeat(10) { speakFrame() }
        ports.clockMs = 1 // the controller reads 0 as "not let go yet"
        controller.release()
        ports.clockMs = 10 * 60_000L
        repeat(3) { ports.runDelayed() }
        val failed = controller.state as DictationState.Failed
        assertFalse(failed.message, failed.message.contains("بعداً") || failed.message.contains("later"))
        assertTrue(files().isEmpty())
        assertEquals(0, kept)
    }

    @Test fun `the attempt keeps the privacy it started with when private mode ends while it records`() {
        var private = true
        protectedController { private }
        controller.press()
        private = false
        repeat(10) { speakFrame() }
        controller.cancel()
        assertTrue(files().isEmpty())
        assertEquals(0, kept)
    }

    @Test fun `private mode turned on while recording drops the audio already on the disk`() {
        protectedController { false }
        controller.press()
        repeat(10) { speakFrame() }
        assertEquals(1, files().size)
        controller.protect()
        assertTrue(files().isEmpty())
        repeat(10) { speakFrame() }
        controller.cancel()
        assertTrue(files().isEmpty())
        assertEquals(0, kept)
    }

    @Test fun `audio kept by an earlier ordinary attempt stays when private mode comes later`() {
        protectedController { false }
        controller.press()
        repeat(10) { speakFrame() }
        controller.cancel()
        controller.protect() // nothing is recording: the kept audio belongs to an attempt made in an ordinary field
        assertEquals(1, files().size)
        assertEquals(1, kept)
    }

    @Test fun `the next ordinary attempt after a protected one is kept again`() {
        var private = true
        protectedController { private }
        controller.press()
        controller.cancel()
        private = false
        controller.press()
        repeat(10) { speakFrame() }
        assertFalse(controller.attemptProtected)
        controller.cancel()
        assertEquals(1, files().size)
        assertEquals(1, kept)
    }

    // ---- An attempt on the phone's own engine never goes to the server (finding 1) ----

    @Test fun `an attempt on the phone writes no audio to the disk and asks for no later try`() {
        protectedController { false }
        ports.onDevice = true
        controller.press()
        repeat(10) { speakFrame() }
        controller.cancel()
        assertTrue(files().isEmpty())
        assertEquals(0, kept)
    }

    @Test fun `an attempt on the phone that gets no text is not sent to the server`() {
        protectedController { false }
        ports.onDevice = true
        controller.press()
        ports.listener!!.onOpen()
        repeat(10) { speakFrame() }
        controller.release()
        repeat(3) { ports.runDelayed() } // the wait for the end passes with no text
        assertEquals(null, ports.asyncAudio)
        assertTrue(controller.state is DictationState.Failed)
    }

    @Test fun `an attempt on the phone whose engine closes with no text is not sent to the server`() {
        protectedController { false }
        ports.onDevice = true
        controller.press()
        ports.listener!!.onOpen()
        repeat(10) { speakFrame() }
        controller.release()
        ports.listener!!.onClosed()
        assertEquals(null, ports.asyncAudio)
    }

    @Test fun `an attempt on the phone released before its engine is ready is not sent to the server`() {
        protectedController { false }
        ports.onDevice = true
        controller.press()
        repeat(10) { speakFrame() }
        controller.release()
        repeat(3) { ports.runDelayed() }
        assertEquals(null, ports.asyncAudio)
    }

    /** PR #87 review, 1: the engine on the phone loads for some seconds; a short dictation let go before that is not lost. */
    @Test fun `an attempt on the phone released before its engine is ready waits for the engine and its text is written`() {
        protectedController { false }
        ports.onDevice = true
        controller.press()
        repeat(10) { speakFrame() }
        controller.release()
        assertTrue("the engine is told the audio is complete", ports.session.ended)
        assertFalse("no give-up after two seconds: ${ports.delays}", DictationController.OPEN_AFTER_RELEASE_MS in ports.delays)
        assertTrue("the wait is the engine's own: ${ports.delays}", ports.delays.any { it >= 20_000 })
        // Three seconds later the model is loaded; the engine decodes what it was given.
        ports.listener!!.onOpen()
        ports.listener!!.onMessage(ServerMessage.Final("سلام"))
        ports.listener!!.onMessage(ServerMessage.Finished(null))
        assertEquals(listOf("سلام"), ports.committed)
        assertEquals(DictationState.Idle, controller.state)
        assertEquals(null, ports.asyncAudio)
    }

    @Test fun `an attempt on the phone that ends with no text says the on-phone dictation failed, not that nothing was heard`() {
        for (end in listOf<() -> Unit>({ repeat(3) { ports.runDelayed() } }, { ports.listener!!.onClosed() })) {
            ports = FakePorts()
            protectedController { false }
            ports.onDevice = true
            controller.press()
            ports.listener!!.onOpen()
            repeat(10) { speakFrame() }
            controller.release()
            end()
            val message = (controller.state as DictationState.Failed).message
            assertTrue(message, message.contains("داخل گوشی") || message.contains("On-phone"))
        }
    }

    // ---- On the phone only because the phone was offline or signed out: recovery as before (orchestrator decision) ----

    @Test fun `an attempt on the phone that the person did not choose keeps its audio for the later try`() {
        protectedController { false }
        ports.onDevice = true
        ports.onPhoneChosen = false
        controller.press()
        repeat(10) { speakFrame() }
        assertEquals(1, files().size)
        controller.cancel()
        assertEquals(1, files().size)
        assertEquals(1, kept)
    }

    @Test fun `such an attempt goes to the server when its engine gives no text, as before`() {
        protectedController { false }
        ports.onDevice = true
        ports.onPhoneChosen = false
        controller.press()
        ports.listener!!.onOpen()
        repeat(10) { speakFrame() }
        controller.release()
        ports.listener!!.onClosed()
        assertEquals(32_000, ports.asyncAudio?.size)
        ports.asyncDone!!(Result.failure(java.io.IOException("offline")))
        assertTrue(controller.state is DictationState.Failed)
        assertEquals("kept for the later try", 1, files().size)
        assertEquals(1, kept)
    }

    @Test fun `a protected attempt on the phone that the person did not choose is not sent to the server`() {
        protectedController { true }
        ports.onDevice = true
        ports.onPhoneChosen = false
        controller.press()
        ports.listener!!.onOpen()
        repeat(10) { speakFrame() }
        controller.release()
        ports.listener!!.onClosed()
        assertEquals(null, ports.asyncAudio)
        assertTrue(files().isEmpty())
    }

    @Test fun `a protected attempt on the phone that the person did not choose keeps nothing`() {
        protectedController { true }
        ports.onDevice = true
        ports.onPhoneChosen = false
        controller.press()
        repeat(10) { speakFrame() }
        controller.cancel()
        assertTrue(files().isEmpty())
        assertEquals(0, kept)
    }

    @Test fun `an attempt on the phone whose engine fails does not go on with the server`() {
        protectedController { false }
        ports.onDevice = true
        controller.press()
        repeat(10) { speakFrame() }
        // The engine fails; from now the app would pick the server.
        ports.onDevice = false
        val opened = ports.openCount
        ports.listener!!.onFailure(java.io.IOException("model"))
        assertTrue("state: ${controller.state}", controller.state is DictationState.Failed)
        assertEquals("no server link took the audio", 0, if (ports.openCount > opened) ports.session.frames else 0)
        controller.release()
        repeat(3) { ports.runDelayed() }
        assertEquals(null, ports.asyncAudio)
    }

    @Test fun `an attempt with the server still sends its whole audio when the live link gives no text`() {
        protectedController { true }
        controller.press()
        ports.listener!!.onOpen()
        repeat(10) { speakFrame() }
        controller.release()
        ports.listener!!.onClosed()
        assertEquals("the person's own online dictation goes on in the same attempt", 32_000, ports.asyncAudio?.size)
    }

    @Test fun `only files old enough to be abandoned are orphans`() {
        val old = tmp.newFile("spool/old.pcm").apply { setLastModified(1_000) }
        tmp.newFile("spool/fresh.pcm").apply { setLastModified(999_000) }
        tmp.newFile("spool/note.txt").apply { setLastModified(1_000) }
        val found = store.orphans(now = 1_000_000, minAgeMs = 120_000)
        assertEquals(listOf(old), found)
        assertFalse(found.any { it.name.endsWith(".txt") })
    }

    @Test fun `operation id is sanitised into a file name`() {
        store.open("../evil/id").append(byteArrayOf(1), 1)
        assertTrue(files().all { it.parentFile == tmp.root.resolve("spool") })
    }
}
