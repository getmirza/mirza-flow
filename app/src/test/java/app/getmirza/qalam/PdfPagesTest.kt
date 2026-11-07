package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfPagesTest {
    // Not a real JPEG: the writer copies the bytes as they are, which is what is checked here.
    private val fakeJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3, 0xFF.toByte(), 0xD9.toByte())

    private fun latin(b: ByteArray) = String(b, Charsets.ISO_8859_1)

    @Test
    fun `two pages make a PDF whose table points at every object`() {
        val pdf = PdfPages.bytes(listOf(PdfImagePage(fakeJpeg, 1000, 1414), PdfImagePage(fakeJpeg, 2000, 1000)))
        val text = latin(pdf)
        assertTrue(text.startsWith("%PDF-1.4\n"))
        assertTrue(text.trimEnd().endsWith("%%EOF"))
        assertTrue(text.contains("/Count 2"))

        // startxref gives the table; every entry must land on "<n> 0 obj".
        val xrefAt = text.substringAfterLast("startxref\n").substringBefore('\n').trim().toInt()
        assertTrue(text.startsWith("xref\n", xrefAt))
        val entries = text.substring(xrefAt).lines().drop(3).takeWhile { it.endsWith(" n ") }
        assertEquals(8, entries.size) // catalog, page list, and 3 per page
        entries.forEachIndexed { i, line ->
            val at = line.take(10).toInt()
            assertTrue("object ${i + 1} at $at", text.startsWith("${i + 1} 0 obj", at))
        }
    }

    @Test
    fun `each page has the picture's shape on an A4-wide page and carries the JPEG as it is`() {
        val text = latin(PdfPages.bytes(listOf(PdfImagePage(fakeJpeg, 1000, 1414))))
        assertTrue(text.contains("/MediaBox [0 0 595.28 841.73]"))
        assertTrue(text.contains("/Filter /DCTDecode /Length ${fakeJpeg.size}"))
        assertTrue(text.contains(latin(fakeJpeg)))
    }
}
