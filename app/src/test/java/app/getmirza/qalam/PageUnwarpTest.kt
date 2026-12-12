package app.getmirza.qalam

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PageUnwarpTest {
    private val corners = listOf(PagePoint(1f, 2f), PagePoint(30f, 2f), PagePoint(31f, 40f), PagePoint(0f, 41f))

    private fun page(corners: List<PagePoint>? = this.corners, bend: PageCorners.Bend = PageCorners.Bend.NONE, unwarp: Boolean = true) =
        ScanPage("page-01", File("page-01.jpg"), corners, corners, 0, false, bend, unwarp)

    @Test
    fun `a page is flattened by the model unless the user shaped it by hand`() {
        assertTrue(PageUnwarp.isWanted(page()))
        assertFalse("switched off for this page", PageUnwarp.isWanted(page(unwarp = false)))
        val byHand = PageCorners.Bend(PagePoint(0f, 12f), PagePoint(0f, 0f))
        assertFalse("its edge was bent by hand", PageUnwarp.isWanted(page(bend = byHand)))
        assertFalse("no corners: the whole photo is the page", PageUnwarp.isWanted(page(corners = null)))
    }

    @Test
    fun `the corner screen offers the model first and shows the page's switch once it is on the phone`() {
        fun choice(supported: Boolean = true, ready: Boolean = false, downloading: Boolean = false, on: Boolean = true) =
            PageUnwarp.choice(supported, ready, downloading, on)
        assertEquals(PageUnwarp.Choice.OFFER, choice())
        assertEquals(PageUnwarp.Choice.DOWNLOADING, choice(downloading = true))
        // On by default as soon as the model is there; the page's own switch decides after that.
        assertEquals(PageUnwarp.Choice.ON, choice(ready = true))
        assertEquals(PageUnwarp.Choice.OFF, choice(ready = true, on = false))
        // A switched-off page still gets the offer while there is no model: off only means something with one.
        assertEquals(PageUnwarp.Choice.OFFER, choice(on = false))
        // Deleted and coming again: the files on the phone count, not the download that runs.
        assertEquals(PageUnwarp.Choice.ON, choice(ready = true, downloading = true))
        assertEquals(PageUnwarp.Choice.HIDDEN, choice(supported = false, ready = true))
    }

    @Test
    fun `the model counts as on the phone only with its whole file`() {
        val dir = Files.createTempDirectory("uvdoc").toFile()
        assertFalse(UvDocModel.isWhole(dir))
        val file = File(dir, UvDocModel.FILE)
        file.writeBytes(ByteArray(1000)) // a download that stopped
        assertFalse(UvDocModel.isWhole(dir))
        java.io.RandomAccessFile(file, "rw").use { it.setLength(UvDocModel.bytes) }
        assertTrue(UvDocModel.isWhole(dir))
        assertEquals(16, UvDocModel.megabytes)
    }
}
