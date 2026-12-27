package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * An output asked for before its file's text exists waits for the text: it is saved, is not started by the
 * scheduler, and starts once the text arrives (and only then).
 */
class WaitForTextTest {
    @get:Rule val folder = TemporaryFolder()

    private fun store(): OutputJobStore = OutputJobStore(File(folder.root, "outputs"))

    @Test
    fun `an ask made without text waits, one made with text does not`() {
        assertTrue(WaitForText.waits(hasText = false))
        assertFalse(WaitForText.waits(hasText = true))
    }

    @Test
    fun `a waiting ask is saved and comes back still waiting`() {
        val s = store()
        s.put(7, PendingOutput("minutes", asked = 5, waitingText = true))
        assertEquals(listOf(PendingOutput("minutes", asked = 5, waitingText = true)), s.load(7))
    }

    @Test
    fun `a waiting ask is not started by the scheduler, a normal one is`() {
        val s = store()
        s.put(7, PendingOutput("minutes", asked = 5, waitingText = true))
        s.put(8, PendingOutput("booklet", asked = 6))
        assertEquals(listOf(8L to "booklet"), s.waiting())
        assertEquals(listOf(7L), s.waitingForText())
    }

    @Test
    fun `when the text arrives only the asks waiting for it start`() {
        val pending = listOf(
            PendingOutput("minutes", asked = 1, waitingText = true),
            PendingOutput("booklet", asked = 2),
            PendingOutput("translate-en", asked = 3, waitingText = true, error = "stopped"),
        )
        assertEquals(listOf("minutes"), WaitForText.waiting(pending).map { it.key })
    }

    @Test
    fun `an ask that stopped while waiting is not started`() {
        val pending = listOf(PendingOutput("minutes", error = "no credit", waitingText = true))
        assertTrue(WaitForText.waiting(pending).isEmpty())
    }

    @Test
    fun `starting an ask clears its wait, so it is not started twice`() {
        val s = store()
        s.put(7, PendingOutput("minutes", asked = 5, waitingText = true))
        s.put(7, s.load(7).single().copy(waitingText = false))
        assertTrue(s.waitingForText().isEmpty())
        assertEquals(listOf(7L to "minutes"), s.waiting())
    }

    @Test
    fun `a file written before this rule has no waiting ask`() {
        val dir = File(folder.root, "outputs").apply { mkdirs() }
        File(dir, "9.json").writeText("""{"minutes":{"asked":3}}""")
        assertEquals(listOf(PendingOutput("minutes", asked = 3)), store().load(9))
        assertEquals(listOf(9L to "minutes"), store().waiting())
    }

    @Test
    fun `back in the app, a cut-off output is tried again but not one being made or stopped`() {
        val s = store()
        s.put(7, PendingOutput("minutes", asked = 1))
        s.put(8, PendingOutput("minutes", asked = 2))
        s.put(9, PendingOutput("minutes", asked = 3, error = "no credit"))
        s.put(10, PendingOutput("minutes", asked = 4, waitingText = true))
        assertEquals(listOf(7L to "minutes"), s.idle(running = setOf("8/minutes")))
    }

    @Test
    fun `the server's task is kept for its own ask only, and a new ask starts without it`() {
        val s = store()
        s.put(7, PendingOutput("minutes", asked = 1))
        s.setTask(7, "minutes", asked = 1, task = "t1")
        assertEquals("t1", s.load(7).single().task)
        s.put(7, PendingOutput("minutes", asked = 2))
        s.setTask(7, "minutes", asked = 1, task = "t1")
        assertEquals(null, s.load(7).single().task)
    }
}
