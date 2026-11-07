package app.getmirza.qalam

import java.io.ByteArrayOutputStream
import java.io.OutputStream

/** One page for [PdfPages]: a JPEG photo of the page and its size in pixels. */
class PdfImagePage(val jpeg: ByteArray, val width: Int, val height: Int)

/**
 * Writes a PDF where every page is one JPEG picture filling the page. Plain bytes, no Android, so it is
 * unit-tested. The JPEG goes in as it is (PDF reads JPEG itself), so a page stays a few hundred KB;
 * Android's own PdfDocument would store the pixels unpacked, tens of MB per page.
 *
 * Pages are A4 wide (595 points) and as tall as the picture's shape asks.
 */
object PdfPages {
    private const val PAGE_WIDTH = 595.28f

    fun write(pages: List<PdfImagePage>, out: OutputStream) {
        require(pages.isNotEmpty()) { "a PDF needs at least one page" }
        val pdf = Counting(out)
        val offsets = ArrayList<Long>() // where each object starts; object n is offsets[n - 1]
        fun begin(n: Int) {
            check(offsets.size == n - 1) { "objects must be written in order" }
            offsets += pdf.count
            pdf.text("$n 0 obj\n")
        }

        pdf.text("%PDF-1.4\n")
        pdf.bytes(byteArrayOf('%'.code.toByte(), 0xE2.toByte(), 0xE3.toByte(), 0xCF.toByte(), 0xD3.toByte(), '\n'.code.toByte()))

        // Objects: 1 catalog, 2 page list, then for page i: 3+3i page, 4+3i picture, 5+3i drawing.
        begin(1); pdf.text("<< /Type /Catalog /Pages 2 0 R >>\nendobj\n")
        val kids = pages.indices.joinToString(" ") { "${3 + 3 * it} 0 R" }
        begin(2); pdf.text("<< /Type /Pages /Kids [$kids] /Count ${pages.size} >>\nendobj\n")

        pages.forEachIndexed { i, page ->
            val pageObj = 3 + 3 * i
            val w = PAGE_WIDTH
            val h = PAGE_WIDTH * page.height / page.width
            val size = "%.2f %.2f".format(java.util.Locale.US, w, h)
            begin(pageObj)
            pdf.text("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 $size] " +
                "/Resources << /XObject << /Im0 ${pageObj + 1} 0 R >> >> /Contents ${pageObj + 2} 0 R >>\nendobj\n")
            begin(pageObj + 1)
            pdf.text("<< /Type /XObject /Subtype /Image /Width ${page.width} /Height ${page.height} " +
                "/ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length ${page.jpeg.size} >>\nstream\n")
            pdf.bytes(page.jpeg)
            pdf.text("\nendstream\nendobj\n")
            // Draw the picture over the whole page: scale it to the page size, then paint it.
            val draw = "q %.2f 0 0 %.2f 0 0 cm /Im0 Do Q".format(java.util.Locale.US, w, h)
            begin(pageObj + 2)
            pdf.text("<< /Length ${draw.length} >>\nstream\n$draw\nendstream\nendobj\n")
        }

        // The table of where each object is, so a reader can jump straight to it.
        val xref = pdf.count
        pdf.text("xref\n0 ${offsets.size + 1}\n0000000000 65535 f \n")
        offsets.forEach { pdf.text("%010d 00000 n \n".format(it)) }
        pdf.text("trailer\n<< /Size ${offsets.size + 1} /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
        out.flush()
    }

    fun bytes(pages: List<PdfImagePage>): ByteArray = ByteArrayOutputStream().also { write(pages, it) }.toByteArray()

    /** Counts what is written, for the object positions. */
    private class Counting(private val out: OutputStream) {
        var count = 0L
            private set

        fun text(s: String) = bytes(s.toByteArray(Charsets.US_ASCII))

        fun bytes(b: ByteArray) {
            out.write(b)
            count += b.size
        }
    }
}
