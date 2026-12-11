package app.getmirza.qalam

import java.io.DataInputStream
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class OcrTest {
    @Test fun visualOrderBecomesTypedOrder() {
        assertEquals("plain 12", OcrText.fromVisual("plain 12"))
        // As seen left to right: a closing bracket shape, digits, then the word's letters last to first.
        assertEquals("سال (1405)", OcrText.fromVisual("(1405) لاس"))
    }

    @Test fun columnsReadRightToLeft() {
        val left = Box(0.0, 0.0, 100.0, 20.0)
        val right = Box(200.0, 5.0, 300.0, 25.0)
        val below = Box(200.0, 40.0, 300.0, 60.0)
        assertEquals(listOf(right, below, left), OcrMath.readingOrder(listOf(left, below, right)))
    }

    @Test fun tiltedPatchGetsItsOwnSides() {
        val rect = OcrMath.minAreaRect(intArrayOf(0, 0, 10, 0, 10, 2, 0, 2))
        assertEquals(10.0, rect.across, 1e-9)
        assertEquals(2.0, rect.down, 1e-9)
        assertEquals(5.0, rect.cx, 1e-9)
        val on = BooleanArray(20) { it == 0 || it == 6 || it == 19 } // 5 wide: two diagonal neighbours and one apart
        assertEquals(listOf(2, 1), OcrMath.patches(on, 5, 4).map { it.area })
    }

    @Test fun aSecondReadOfTheSameLineIsDropped() {
        val full = OcrLine(Box(0.0, 0.0, 100.0, 20.0), "سلام دنیا", 0.9)
        val part = OcrLine(Box(10.0, 1.0, 60.0, 19.0), "سلام", 0.9)
        assertEquals(listOf(full), OcrText.clean(listOf(full, part)))
        assertEquals(100.0, OcrText.partialRatio("abc", "xxabcxx"), 1e-9)
    }

    /**
     * Against the reference code on sample pages, when this machine has the model and the references:
     * `<name>.rgb` (width, height as 32-bit integers, then RGB bytes) and `<name>.txt` (Python's text).
     */
    @Test fun sameTextAsTheReferenceCode() {
        val home = System.getProperty("user.home")
        val model = File(System.getenv("BINA_MODEL_DIR") ?: "$home/ocr-bench/bina-micro/model")
        val pages = File(System.getenv("BINA_PARITY_DIR") ?: "$home/ocr-bench/bina-micro/kotlin-parity")
        val samples = pages.listFiles { f -> f.extension == "rgb" }.orEmpty().sorted()
        assumeTrue(File(model, "reader.int8.onnx").isFile && samples.isNotEmpty())
        var total = 0.0
        BinaOcr(model).use { ocr ->
            for (sample in samples) {
                val page = DataInputStream(sample.inputStream().buffered()).use { input ->
                    Pixels(input.readInt(), input.readInt(), 3).also { input.readFully(it.data) }
                }
                val started = System.currentTimeMillis()
                val text = ocr.read(page)
                val ms = System.currentTimeMillis() - started
                File(pages, "${sample.nameWithoutExtension}.kotlin.txt").writeText(text)
                val expected = File(pages, "${sample.nameWithoutExtension}.txt").readText().trim()
                val same = similarity(text.trim(), expected)
                println("PARITY ${sample.nameWithoutExtension}: ${"%.2f".format(same * 100)}% of ${expected.length} chars, $ms ms, ${page.width}x${page.height}")
                total += same
            }
        }
        assertTrue("mean similarity ${total / samples.size}", total / samples.size > 0.97)
    }

    /** 1 - edit distance / longer length. */
    private fun similarity(a: String, b: String): Double {
        if (a.isEmpty() && b.isEmpty()) return 1.0
        var row = IntArray(b.length + 1) { it }
        for (i in a.indices) {
            val next = IntArray(b.length + 1)
            next[0] = i + 1
            for (j in b.indices) next[j + 1] = minOf(next[j] + 1, row[j + 1] + 1, row[j] + if (a[i] == b[j]) 0 else 1)
            row = next
        }
        return 1.0 - row[b.length].toDouble() / maxOf(a.length, b.length)
    }
}
