package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanFiltersTest {
    private val paper = Triple(200f, 195f, 185f) // greyish paper in room light
    private val ink = Triple(70f, 70f, 80f)
    private val redStamp = Triple(190f, 60f, 60f)

    private fun look(f: ScanFilter, c: Triple<Float, Float, Float>) = ScanFilters.apply(ScanFilters.matrix(f), c.first, c.second, c.third)

    @Test
    fun `original changes nothing`() {
        assertEquals(paper, look(ScanFilter.ORIGINAL, paper))
    }

    @Test
    fun `clean colour makes paper whiter and ink darker but keeps a red stamp red`() {
        val p = look(ScanFilter.CLEAN, paper)
        val i = look(ScanFilter.CLEAN, ink)
        val s = look(ScanFilter.CLEAN, redStamp)
        assertTrue(p.first > paper.first && p.second > paper.second)
        assertTrue(i.first < ink.first)
        assertTrue(s.first > s.second + 100)
    }

    @Test
    fun `grey and black-and-white have no colour left`() {
        for (f in listOf(ScanFilter.GRAY, ScanFilter.BLACK_WHITE)) {
            val s = look(f, redStamp)
            assertEquals(s.first, s.second, 0.5f)
            assertEquals(s.second, s.third, 0.5f)
        }
    }

    @Test
    fun `clean colour turns bluish paper white instead of bluer`() {
        val bluish = Triple(190f, 195f, 230f) // paper in daylight from a window
        val paperSeen = floatArrayOf(190f, 195f, 230f)
        val p = ScanFilters.apply(ScanFilters.matrix(ScanFilter.CLEAN, paperSeen), bluish.first, bluish.second, bluish.third)
        assertTrue("paper should be near white, was $p", p.first > 240 && p.second > 240 && p.third > 240)
    }

    @Test
    fun `the paper colour is what most of the page is lighter than, text does not pull it down`() {
        // 80 paper samples around 220, 20 ink samples at 40.
        val r = IntArray(100) { if (it < 80) 210 + it % 20 else 40 }
        val paper = ScanFilters.paperColour(r, r, r)
        assertTrue(paper[0] in 215f..230f)
    }

    @Test
    fun `black and white turns paper white and ink black`() {
        assertEquals(255f, look(ScanFilter.BLACK_WHITE, paper).first, 0.5f)
        assertEquals(0f, look(ScanFilter.BLACK_WHITE, ink).first, 0.5f)
    }
}
