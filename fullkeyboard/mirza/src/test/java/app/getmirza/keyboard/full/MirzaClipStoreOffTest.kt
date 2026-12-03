package app.getmirza.keyboard.full

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Review of the main merge (3 Dec): switching the history off saves «off» at once and removes the file on the store's
 * worker a moment later. Both halves are checked here, so the window cannot leave a file behind: a store started while
 * the history is off removes the file, and clearing removes it.
 */
class MirzaClipStoreOffTest {
    private val dir = Files.createTempDirectory("clipoff").toFile()
    private val file = File(dir, "history.txt")

    private fun store(on: Boolean) = MirzaClipStore(file, { it.run() }, { it.run() }, historyOn = { on })

    @Test fun `a store started while the history is off removes a file left from before`() {
        val on = store(on = true)
        on.add("یک متن", System.currentTimeMillis(), false)
        assertTrue("the history was written", file.isFile)
        // The process died between «off» and the clear: the next start finds the file and removes it.
        val off = store(on = false)
        assertFalse("the file is gone at start", file.exists())
        assertTrue(off.loaded)
        assertEquals(emptyList<Any>(), off.items)
    }

    @Test fun `clearing removes the file and the items`() {
        val s = store(on = true)
        s.add("یک متن", System.currentTimeMillis(), false)
        assertTrue(file.isFile)
        var after = false
        s.clearAll { after = true }
        assertFalse("clearAll removes the file", file.exists())
        assertEquals(emptyList<Any>(), s.items)
        assertTrue(after)
    }

    @Test fun `with the history off nothing new is written`() {
        val s = store(on = false)
        s.add("یک متن", System.currentTimeMillis(), false)
        assertFalse(file.exists())
    }
}
