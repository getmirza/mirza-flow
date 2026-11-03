package app.getmirza.qalam

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanSessionTest {
    private val root: File = Files.createTempDirectory("scan").toFile()
    private val corners = listOf(PagePoint(1f, 2f), PagePoint(30f, 2f), PagePoint(31f, 40f), PagePoint(0f, 41f))

    private fun ScanSession.take(withCorners: Boolean = true): ScanPage {
        val photo = nextPhotoFile().apply { writeBytes(byteArrayOf(1, 2, 3)) }
        return addPage(photo, if (withCorners) corners else null)
    }

    @Test
    fun `pages come back in the order they were taken, with their corners`() {
        val session = ScanSession.openOrContinue(root, now = 1)
        session.take()
        session.take(withCorners = false)
        val pages = session.pages()
        assertEquals(listOf("page-01.jpg", "page-02.jpg"), pages.map { it.photo.name })
        assertEquals(corners, pages[0].corners)
        assertNull(pages[1].corners)
    }

    @Test
    fun `an unfinished scan is continued after the app was closed`() {
        val first = ScanSession.openOrContinue(root, now = 1)
        first.take()
        val again = ScanSession.openOrContinue(root, now = 2)
        assertEquals(first.id, again.id)
        assertEquals(1, again.pages().size)
        assertEquals("page-02.jpg", again.nextPhotoFile().name)
    }

    @Test
    fun `an empty scan is not continued`() {
        val empty = ScanSession.openOrContinue(root, now = 1)
        assertNull(ScanSession.unfinished(root))
        assertNotEquals(empty.id, ScanSession.openOrContinue(root, now = 2).id)
    }

    @Test
    fun `a photo without its page record is not counted, and a half-written record never appears`() {
        val session = ScanSession.openOrContinue(root, now = 1)
        session.nextPhotoFile().writeBytes(byteArrayOf(9)) // the camera wrote it, then the app died
        File(session.dir, "page-02.json.tmp").writeText("{") // a record cut off mid-write
        assertTrue(session.pages().isEmpty())
        assertEquals("page-03.jpg", session.nextPhotoFile().name) // numbers already used (01, 02) are skipped
    }

    @Test
    fun `empty folders of scans closed without a photo are cleaned up, a folder with a stray photo is not`() {
        val empty = ScanSession.openOrContinue(root, now = 1)
        val stray = ScanSession.openOrContinue(root, now = 2)
        stray.nextPhotoFile().writeBytes(byteArrayOf(7)) // a photo whose record never got written
        ScanSession.openOrContinue(root, now = 3)
        assertFalse(empty.dir.exists())
        assertTrue(File(stray.dir, "page-01.jpg").isFile)
    }

    @Test
    fun `discard removes the pages and only then`() {
        val session = ScanSession.openOrContinue(root, now = 1)
        session.take()
        assertTrue(session.dir.isDirectory)
        session.discard()
        assertFalse(session.dir.exists())
        assertNull(ScanSession.unfinished(root))
    }
}

class ScanHintsTest {
    private fun square(x0: Float, y0: Float, size: Float) =
        listOf(PagePoint(x0, y0), PagePoint(x0 + size, y0), PagePoint(x0 + size, y0 + size), PagePoint(x0, y0 + size))

    @Test
    fun `no page asks to frame it, or for light when it is dark`() {
        assertEquals(ScanHints.FIND, ScanHints.hint(null, 100, 100, brightness = 120, torchOn = false))
        assertEquals(ScanHints.DARK, ScanHints.hint(null, 100, 100, brightness = 20, torchOn = false))
        assertEquals(ScanHints.FIND, ScanHints.hint(null, 100, 100, brightness = 20, torchOn = true))
    }

    @Test
    fun `a small page asks to come closer, a page on the edge to step back`() {
        assertEquals(ScanHints.CLOSER, ScanHints.hint(square(40f, 40f, 20f), 100, 100, 120, false))
        assertEquals(ScanHints.FARTHER, ScanHints.hint(square(1f, 10f, 60f), 100, 100, 120, false))
        assertEquals(ScanHints.FOUND, ScanHints.hint(square(10f, 10f, 70f), 100, 100, 120, false))
    }

    @Test
    fun `area of a square`() {
        assertEquals(400f, ScanHints.area(square(0f, 0f, 20f)), 1e-3f)
    }
}
