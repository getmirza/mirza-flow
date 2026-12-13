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
    fun `order, rotation, corners and filter are remembered`() {
        val session = ScanSession.openOrContinue(root, now = 1)
        repeat(3) { session.take() }
        session.setOrder(listOf("page-03", "page-01", "page-02"))
        session.rotate("page-01"); session.rotate("page-01")
        val moved = corners.map { PagePoint(it.x + 1, it.y) }
        session.setCorners("page-02", moved)
        session.filter = ScanFilter.GRAY
        val again = ScanSession.at(session.dir)
        assertEquals(listOf("page-03", "page-01", "page-02"), again.pages().map { it.name })
        assertEquals(180, again.pages()[1].rotation)
        assertEquals(moved, again.pages()[2].corners)
        assertEquals(corners, again.pages()[2].autoCorners) // what the finder found stays for «خودکار»
        assertEquals(ScanFilter.GRAY, again.filter)
        session.take() // a page added later goes last
        assertEquals("page-04", again.pages().last().name)
    }

    @Test
    fun `the default filter is clean colour`() {
        assertEquals(ScanFilter.CLEAN, ScanSession.openOrContinue(root, now = 1).filter)
    }

    @Test
    fun `deleting one page keeps the others in order`() {
        val session = ScanSession.openOrContinue(root, now = 1)
        repeat(3) { session.take() }
        session.deletePage("page-02")
        assertEquals(listOf("page-01", "page-03"), session.pages().map { it.name })
        assertFalse(File(session.dir, "page-02.jpg").exists())
    }

    @Test
    fun `a retaken page takes the old one's place and the old photo goes`() {
        val session = ScanSession.openOrContinue(root, now = 1)
        repeat(3) { session.take() }
        val fresh = session.take()
        session.replacePage("page-02", fresh)
        assertEquals(listOf("page-01", "page-04", "page-03"), session.pages().map { it.name })
        assertFalse(File(session.dir, "page-02.jpg").exists())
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

    @Test
    fun `automatic bend fixing is on for a new page and stays off once the user switched it off`() {
        val session = ScanSession.openOrContinue(root, now = 1)
        val page = session.take()
        assertTrue(session.pages()[0].unwarp)
        session.setUnwarp(page.name, false)
        // Moving the corners afterwards, or closing the app, does not switch it back on.
        session.setCorners(page.name, corners)
        session.rotate(page.name)
        assertFalse(ScanSession.openOrContinue(root, now = 2).pages()[0].unwarp)
        session.setUnwarp(page.name, true)
        assertTrue(session.pages()[0].unwarp)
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
