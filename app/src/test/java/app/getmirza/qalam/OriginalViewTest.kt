package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OriginalViewTest {
    private fun doc(mime: String?, file: String? = "/app/1", pdfUri: String? = null) =
        SourceItem(1, SourceKind.DOCUMENT, "t", 0, file = file, mime = mime, pdfUri = pdfUri)

    private val here: (String) -> Boolean = { true }
    private val gone: (String) -> Boolean = { false }

    @Test fun `a picture and a PDF on the phone can be seen`() {
        assertEquals(listOf(OriginalView.Place(pdf = false, file = "/app/1")), OriginalView.places(doc("image/jpeg"), here))
        assertEquals(listOf(OriginalView.Place(pdf = true, file = "/app/1")), OriginalView.places(doc("application/pdf"), here))
    }

    @Test fun `an Office file, a text and a link have nothing to see`() {
        assertTrue(OriginalView.places(doc("application/vnd.openxmlformats-officedocument.wordprocessingml.document"), here).isEmpty())
        assertTrue(OriginalView.places(doc("text/plain"), here).isEmpty())
        assertTrue(OriginalView.places(doc(null), here).isEmpty())
        assertTrue(OriginalView.places(SourceItem(2, SourceKind.LINK, "t", 0, url = "https://example.com/a.pdf"), here).isEmpty())
    }

    @Test fun `a file that is no longer on the phone is not offered`() {
        assertTrue(OriginalView.places(doc("image/png"), gone).isEmpty())
        assertTrue(OriginalView.places(doc("application/pdf", file = null), here).isEmpty())
    }

    @Test fun `a scan shows its kept PDF first and falls back to the copy that was read`() {
        val scan = doc("application/pdf", file = "/app/read.pdf", pdfUri = "content://media/7")
        assertEquals(
            listOf(OriginalView.Place(pdf = true, uri = "content://media/7"), OriginalView.Place(pdf = true, file = "/app/read.pdf")),
            OriginalView.places(scan, here),
        )
        // The copy was cleaned up: the kept PDF is still tried.
        assertEquals(listOf(OriginalView.Place(pdf = true, uri = "content://media/7")), OriginalView.places(scan, gone))
    }

    @Test fun `only a document's page key has an original to see`() {
        assertEquals(42L, OriginalView.sourceId("source:42"))
        assertNull(OriginalView.sourceId("media:42"))
        assertNull(OriginalView.sourceId("remote:abc"))
        assertNull(OriginalView.sourceId("source:abc"))
    }

    @Test fun `a PDF page is drawn as wide as the screen and keeps its shape`() {
        // A4 at 72 dots per inch on a 1080-pixel screen.
        assertEquals(1080 to 1528, OriginalView.pageSize(595, 842, 1080, 2600))
        // A landscape slide.
        assertEquals(1080 to 607, OriginalView.pageSize(960, 540, 1080, 2600))
    }

    @Test fun `a very long page is held to the size limit instead of the screen width`() {
        val (w, h) = OriginalView.pageSize(600, 12_000, 1080, 2600)
        assertEquals(2600, h)
        assertEquals(130, w)
    }

    @Test fun `a page never gets an empty picture`() {
        assertEquals(1 to 1, OriginalView.pageSize(0, 0, 1080, 2600))
        assertEquals(1 to 2600, OriginalView.pageSize(1, 100_000, 1080, 2600))
    }

    @Test fun `a large photo is sampled down for its small picture, a small one is not`() {
        // 4000 × 3000 for a 216-pixel thumbnail: halved while the result still reaches the limit.
        assertEquals(16, OcrPages.sample(4000, 3000, 216))
        assertEquals(1, OcrPages.sample(4000, 3000, 2600))
        assertEquals(2, OcrPages.sample(6000, 4000, 2600))
        assertEquals(1, OcrPages.sample(200, 100, 216))
        // What is left after sampling is never smaller than the limit, so scaling down keeps it sharp.
        assertTrue(4000 / OcrPages.sample(4000, 3000, 216) >= 216)
    }

    @Test fun `the whole picture fits the view at first`() {
        assertEquals(0.5f, ZoomMaths.fit(2000, 1000, 1000, 2000), 1e-6f)
        assertEquals(2f, ZoomMaths.fit(500, 1000, 1080, 2000), 1e-6f)
    }

    @Test fun `a picture smaller than the view is centred, a larger one never shows past its edge`() {
        assertEquals(250f, ZoomMaths.place(-40f, 500f, 1000f), 1e-6f)
        assertEquals(0f, ZoomMaths.place(30f, 3000f, 1000f), 1e-6f)
        assertEquals(-2000f, ZoomMaths.place(-5000f, 3000f, 1000f), 1e-6f)
        assertEquals(-700f, ZoomMaths.place(-700f, 3000f, 1000f), 1e-6f)
    }

    @Test fun `zooming keeps the point under the fingers where it is`() {
        // The point 300 px into the picture sits at screen x = 400 (edge at 100). Twice as large: still at 400.
        val edge = ZoomMaths.around(100f, 400f, 2f)
        assertEquals(400f, edge + 300f * 2f, 1e-4f)
    }

    @Test fun `zoom stays between the whole picture and the limit`() {
        assertEquals(1f, ZoomMaths.zoom(0.3f), 1e-6f)
        assertEquals(ZoomMaths.MAX_ZOOM, ZoomMaths.zoom(50f), 1e-6f)
        assertEquals(2.5f, ZoomMaths.zoom(2.5f), 1e-6f)
    }
}
