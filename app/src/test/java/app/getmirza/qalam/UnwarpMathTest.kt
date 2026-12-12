package app.getmirza.qalam

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import java.io.DataInputStream
import java.io.File
import java.nio.FloatBuffer
import java.nio.file.Files
import kotlin.math.abs
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class UnwarpMathTest {
    /** A sheet of [columns] x [rows] knots, each at `place(u, v)` for its u and v in 0..1. */
    private fun sheet(columns: Int, rows: Int, place: (Float, Float) -> PagePoint): Knots {
        val x = FloatArray(columns * rows)
        val y = FloatArray(columns * rows)
        for (r in 0 until rows) for (c in 0 until columns) {
            val p = place(c / (columns - 1f), r / (rows - 1f))
            x[r * columns + c] = p.x
            y[r * columns + c] = p.y
        }
        return Knots(columns, rows, x, y)
    }

    /** A photo whose pixel (x, y) is the grey `shade(x, y)`. */
    private fun photo(width: Int, height: Int, shade: (Int, Int) -> Int) =
        IntArray(width * height) { val v = shade(it % width, it / width); -0x1000000 or (v shl 16) or (v shl 8) or v }

    /** The whole flat page of [width] x [height], drawn in bands of [band] rows, each from its own strip of the photo. */
    private fun flat(k: Knots, width: Int, height: Int, photo: IntArray, photoWidth: Int, photoHeight: Int, band: Int = height): IntArray {
        val out = IntArray(width * height)
        var top = 0
        while (top < height) {
            val count = minOf(band, height - top)
            val window = UnwarpMath.window(k, height, top, count, photoWidth, photoHeight)
            val stripWidth = window[2] - window[0]
            val strip = IntArray(stripWidth * (window[3] - window[1])) { photo[(window[1] + it / stripWidth) * photoWidth + window[0] + it % stripWidth] }
            val rows = IntArray(width * count)
            UnwarpMath.remapRows(k, width, height, top, count, strip, window, photoWidth, photoHeight, rows)
            rows.copyInto(out, top * width)
            top += count
        }
        return out
    }

    private fun grey(pixel: Int) = pixel and 255

    @Test
    fun `the model's answer runs from minus one to one and becomes places from nought to one`() {
        // 2 x 2 knots: all x, then all y.
        val k = UnwarpMath.knots(floatArrayOf(-1f, 1f, -1f, 1f, -1f, -1f, 0f, 1f), 2, 2)
        assertArrayEquals(floatArrayOf(0f, 1f, 0f, 1f), k.x, 1e-6f)
        assertArrayEquals(floatArrayOf(0f, 0f, 0.5f, 1f), k.y, 1e-6f)
    }

    @Test
    fun `a flat sheet seen at an angle is flat, a bowed one is bent`() {
        // Flat paper photographed from the side: every line of it is still straight.
        val corners = listOf(PagePoint(100f, 80f), PagePoint(900f, 200f), PagePoint(820f, 1300f), PagePoint(40f, 1100f))
        val tilted = sheet(31, 45) { u, v -> PageCorners.bentPoint(corners, PageCorners.Bend.NONE, u, v) }
        assertEquals(0f, UnwarpMath.bow(tilted), 1e-4f)
        assertFalse(UnwarpMath.isBent(tilted))
        // An open book: every line across sags by 5% of its length in the middle; the lines down stay straight.
        val book = sheet(31, 45) { u, v -> PagePoint(1000 * u, 1400 * v + 50 * 4 * u * (1 - u)) }
        assertEquals(0.05f, UnwarpMath.bow(book), 0.002f)
        assertTrue(UnwarpMath.isBent(book))
        // The same book lying on its side bends the lines down instead: still bent.
        val sideways = sheet(31, 45) { u, v -> PagePoint(1000 * u + 70 * 4 * v * (1 - v), 1400 * v) }
        assertEquals(0.05f, UnwarpMath.bow(sideways), 0.002f)
    }

    @Test
    fun `a sag too slight to see leaves the page to the plain cut`() {
        val slight = sheet(31, 45) { u, v -> PagePoint(1000 * u, 1400 * v + 5 * 4 * u * (1 - u)) } // half a percent
        assertFalse(UnwarpMath.isBent(slight))
        val clear = sheet(31, 45) { u, v -> PagePoint(1000 * u, 1400 * v + 20 * 4 * u * (1 - u)) } // two percent
        assertTrue(UnwarpMath.isBent(clear))
    }

    @Test
    fun `the flat page is as large as the paper is on the photo, up to the limit`() {
        val straight = sheet(31, 45) { u, v -> PagePoint(100 + 1000 * u, 50 + 1400 * v) }
        assertEquals(1000 to 1400, UnwarpMath.flatSize(straight, 2600))
        assertEquals(500 to 700, UnwarpMath.flatSize(straight, 700))
        // Bowed paper is longer along the bow than the straight distance between its edges.
        val book = sheet(31, 45) { u, v -> PagePoint(1000 * u, 1400 * v + 200 * 4 * u * (1 - u)) }
        val (width, height) = UnwarpMath.flatSize(book, 2600)
        assertTrue("width $width", width in 1080..1120)
        assertEquals(1400, height)
    }

    @Test
    fun `more knots between the knots do not move the page`() {
        val coarse = sheet(4, 3) { u, v -> PagePoint(90 * u + 20 * u * v, 60 * v + 9 * u) }
        val fine = UnwarpMath.finer(coarse, 4)
        assertEquals(13, fine.columns)
        assertEquals(9, fine.rows)
        // Old knots stay where they were; a new one half-way is the middle of its two neighbours.
        assertEquals(coarse.x[1 * 4 + 2], fine.x[4 * 13 + 8], 1e-4f)
        assertEquals((coarse.y[0] + coarse.y[1]) / 2, fine.y[2], 1e-4f)
        val wide = 100
        val tall = 70
        val picture = photo(wide, tall) { x, y -> (x * 2 + y) % 256 }
        assertArrayEquals(flat(coarse, 57, 41, picture, wide, tall), flat(fine, 57, 41, picture, wide, tall))
    }

    @Test
    fun `knots on the cut page land on the photo where the corners say`() {
        val corners = listOf(PagePoint(100f, 80f), PagePoint(900f, 200f), PagePoint(820f, 1300f), PagePoint(40f, 1100f))
        val k = UnwarpMath.onPhoto(sheet(2, 2) { u, v -> PagePoint(u, v) }, corners)
        corners.zip(listOf(0, 1, 3, 2)).forEach { (corner, i) ->
            assertEquals(corner.x, k.x[i], 0.01f)
            assertEquals(corner.y, k.y[i], 0.01f)
        }
        val wide = UnwarpMath.widened(listOf(PagePoint(0f, 0f), PagePoint(100f, 0f), PagePoint(100f, 200f), PagePoint(0f, 200f)), 1.1f)
        assertEquals(listOf(PagePoint(-5f, -10f), PagePoint(105f, -10f), PagePoint(105f, 210f), PagePoint(-5f, 210f)), wide)
    }

    /** The model's sheet when its page ends [inset] inside the picture on every side, bowed a little. */
    private fun seen(inset: Float) = sheet(31, 45) { u, v -> PagePoint(inset + (1 - 2 * inset) * u, inset + (1 - 2 * inset) * v + 0.02f * 4 * u * (1 - u)) }

    private fun corners(k: Knots) = listOf(0, k.columns - 1, k.x.size - 1, k.x.size - k.columns).map { PagePoint(k.x[it], k.y[it]) }

    @Test
    fun `the flat page ends at the user's corners, not where the model sees the paper end`() {
        val margin = UnwarpMath.margin(1.1f)
        assertEquals(0.04545f, margin, 1e-4f)
        val want = listOf(PagePoint(margin, margin), PagePoint(1 - margin, margin), PagePoint(1 - margin, 1 - margin), PagePoint(margin, 1 - margin))
        // The user cut a strip off all round on purpose: the model still sees the whole paper, 3% further out.
        val fitted = UnwarpMath.fitted(seen(margin - 0.03f), margin)!!
        corners(fitted).zip(want).forEach { (got, corner) ->
            assertEquals(corner.x, got.x, 0.003f)
            assertEquals(corner.y, got.y, 0.003f)
        }
        // The bend is still the model's: the middle of the top edge hangs below the line between its ends.
        assertTrue(fitted.y[15] > fitted.y[0] + 0.015f)
        // The model stopped short of the user's corners: its sheet goes on straight to reach them.
        val reached = UnwarpMath.fitted(seen(margin + 0.02f), margin)!!
        corners(reached).zip(want).forEach { (got, corner) ->
            assertEquals(corner.x, got.x, 0.003f)
            assertEquals(corner.y, got.y, 0.003f)
        }
    }

    @Test
    fun `a model that sees another page than the user's corners is not followed`() {
        val margin = UnwarpMath.margin(1.1f)
        // The user chose a small part of a page; the model made the whole picture its page.
        assertEquals(null, UnwarpMath.fitted(seen(-0.02f), margin))
        // Or it found a much smaller page inside.
        assertEquals(null, UnwarpMath.fitted(seen(0.15f), margin))
        // One corner alone far off (a page it could not make out) is enough.
        val odd = seen(margin)
        odd.x[0] += 0.08f
        assertEquals(null, UnwarpMath.fitted(odd, margin))
    }

    @Test
    fun `knots that sit on the photo's own corners give the photo back`() {
        val picture = photo(40, 30) { x, y -> (x * 5 + y * 3) % 256 }
        val same = sheet(5, 4) { u, v -> PagePoint(39 * u, 29 * v) }
        assertArrayEquals(picture, flat(same, 40, 30, picture, 40, 30))
    }

    @Test
    fun `a place between pixels is the blend of the pixels around it`() {
        // 2 x 2 photo: 0 and 100 on top, 200 and 60 below.
        val picture = photo(2, 2) { x, y -> intArrayOf(0, 100, 200, 60)[y * 2 + x] }
        val middle = sheet(2, 2) { _, _ -> PagePoint(0.5f, 0.5f) }
        assertEquals(90, grey(flat(middle, 1, 1, picture, 2, 2)[0]))
        val quarter = sheet(2, 2) { _, _ -> PagePoint(0.25f, 0f) }
        assertEquals(25, grey(flat(quarter, 1, 1, picture, 2, 2)[0]))
    }

    @Test
    fun `outside the photo its edge repeats`() {
        val picture = photo(4, 3) { x, _ -> 10 + 50 * x }
        val beyond = sheet(2, 2) { u, v -> PagePoint(-6f + 15 * u, -2f + 6 * v) }
        val out = flat(beyond, 6, 3, picture, 4, 3)
        assertEquals(10, grey(out[0])) // left of the photo: its first column
        assertEquals(160, grey(out[5])) // right of it: its last column
    }

    @Test
    fun `a page drawn in bands is the page drawn at once`() {
        val wide = 300
        val tall = 260
        val picture = photo(wide, tall) { x, y -> (x * 7 + y * 13 + x * y) % 256 }
        // Turned a quarter and bowed, with a corner off the photo: each band needs another strip of the photo.
        val k = sheet(9, 12) { u, v -> PagePoint(280 - 270 * v + 25 * 4 * u * (1 - u), -8 + 250 * u + 18 * v) }
        val whole = flat(k, 211, 173, picture, wide, tall)
        assertArrayEquals(whole, flat(k, 211, 173, picture, wide, tall, band = 16))
        assertArrayEquals(whole, flat(k, 211, 173, picture, wide, tall, band = 1))
        // A band's strip is a part of the photo, not all of it.
        val window = UnwarpMath.window(k, 173, 0, 16, wide, tall)
        assertTrue("strip ${window.toList()}", (window[2] - window[0]) * (window[3] - window[1]) < wide * tall / 2)
    }

    /**
     * Against the UVDoc code on sample photos, when this machine has the files of `tools/uvdoc/reference.py parity`
     * (and the model): the same answer from the model file, and the same flat page from that answer.
     */
    @Test
    fun samePageAsTheReferenceCode() {
        val dir = File(System.getenv("UVDOC_PARITY_DIR") ?: "/tmp/uvdoc-out/parity")
        val model = File(System.getenv("UVDOC_MODEL") ?: "/tmp/uvdoc-out/uvdoc.onnx")
        val samples = dir.listFiles { f -> f.name.endsWith(".flat.rgb") }.orEmpty().sorted()
        assumeTrue(samples.isNotEmpty())
        fun rgb(file: File): Triple<Int, Int, ByteArray> = DataInputStream(file.inputStream().buffered()).use { input ->
            val w = input.readInt()
            val h = input.readInt()
            Triple(w, h, ByteArray(w * h * 3).also { input.readFully(it) })
        }
        fun floats(file: File) = DataInputStream(file.inputStream().buffered()).use { input -> FloatArray((file.length() / 4).toInt()) { input.readFloat() } }
        val env = OrtEnvironment.getEnvironment()
        val session = if (model.isFile) env.createSession(model.path) else null
        for (sample in samples) {
            val name = sample.name.removeSuffix(".flat.rgb")
            val (w, h, bytes) = rgb(File(dir, "$name.rgb"))
            val (flatW, flatH, want) = rgb(sample)
            val grid = floats(File(dir, "$name.grid"))
            if (session != null) {
                val input = floats(File(dir, "$name.input"))
                val got = OnnxTensor.createTensor(env, FloatBuffer.wrap(input), longArrayOf(1, 3, 712, 488)).use { x ->
                    session.run(mapOf("image" to x)).use { out -> FloatArray(grid.size).also { (out.get(0) as OnnxTensor).floatBuffer.get(it) } }
                }
                val worst = grid.indices.maxOf { abs(grid[it] - got[it]) }
                println("PARITY $name: model answer off by at most $worst")
                assertTrue("$name: model answer off by $worst", worst < 2e-4f)
            }
            val picture = IntArray(w * h) { -0x1000000 or ((bytes[3 * it].toInt() and 255) shl 16) or ((bytes[3 * it + 1].toInt() and 255) shl 8) or (bytes[3 * it + 2].toInt() and 255) }
            val knots = UnwarpMath.knots(grid, 31, 45).scaled(w - 1f, h - 1f)
            assertEquals(flatW to flatH, UnwarpMath.flatSize(knots, PageUnwarp.MAX_SIDE))
            val started = System.currentTimeMillis()
            val got = flat(knots, flatW, flatH, picture, w, h, band = 64)
            val ms = System.currentTimeMillis() - started
            var sum = 0L
            var worst = 0
            for (i in got.indices) for (shift in intArrayOf(16, 8, 0)) {
                val d = abs((got[i] shr shift and 255) - (want[3 * i + (16 - shift) / 8].toInt() and 255))
                sum += d
                if (d > worst) worst = d
            }
            val mean = sum.toDouble() / (got.size * 3)
            println("PARITY $name: ${flatW}x$flatH, mean difference ${"%.4f".format(mean)} of 255, worst $worst, $ms ms")
            assertTrue("$name: mean difference $mean", mean < 0.5)
        }
        session?.close()
    }
}
