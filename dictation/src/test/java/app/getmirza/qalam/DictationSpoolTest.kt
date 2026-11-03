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

    @Test fun `failed dictation keeps its audio for recovery`() {
        controller.press()
        ports.listener!!.onOpen()
        speakFrame()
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
