package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PageCornersTest {
    private val tl = PagePoint(10f, 12f)
    private val tr = PagePoint(110f, 8f)
    private val br = PagePoint(115f, 160f)
    private val bl = PagePoint(5f, 150f)

    @Test
    fun `corners come back as top-left, top-right, bottom-right, bottom-left whatever the input order`() {
        assertEquals(listOf(tl, tr, br, bl), PageCorners.order(listOf(br, tl, bl, tr)))
        assertEquals(listOf(tl, tr, br, bl), PageCorners.order(listOf(bl, br, tr, tl)))
    }

    @Test
    fun `a page turned on its side still starts at the corner nearest the top-left`() {
        // a diamond: the top point has the smallest x + y here
        val top = PagePoint(50f, 0f)
        val right = PagePoint(100f, 50f)
        val bottom = PagePoint(50f, 100f)
        val left = PagePoint(1f, 50f)
        assertEquals(listOf(top, right, bottom, left), PageCorners.order(listOf(right, left, bottom, top)))
    }

    @Test
    fun `no hot pixel means the corner is not seen`() {
        assertNull(PageCorners.hottestPatchCentre(FloatArray(16) { 0.1f }, 4, 4))
    }

    @Test
    fun `the corner is the weighted centre of the biggest hot patch, not the hottest lone pixel`() {
        val w = 10
        val heat = FloatArray(w * w)
        heat[0] = 0.99f // one very hot pixel on its own
        // a 2 x 2 patch at x 6..7, y 4..5, hotter on the right
        heat[4 * w + 6] = 0.5f
        heat[4 * w + 7] = 0.9f
        heat[5 * w + 6] = 0.5f
        heat[5 * w + 7] = 0.9f
        val centre = PageCorners.hottestPatchCentre(heat, w, w)!!
        assertEquals(6 + 0.9 / 1.4, centre.x.toDouble(), 1e-4)
        assertEquals(4.5, centre.y.toDouble(), 1e-4)
    }

    @Test
    fun `diagonal neighbours belong to the same patch`() {
        val w = 5
        val heat = FloatArray(w * w)
        heat[0] = 0.8f
        heat[w + 1] = 0.8f
        heat[2 * w + 2] = 0.8f // a diagonal line of 3
        heat[4 * w + 4] = 0.9f // a lone pixel
        val centre = PageCorners.hottestPatchCentre(heat, w, w)!!
        assertEquals(1f, centre.x, 1e-4f)
        assertEquals(1f, centre.y, 1e-4f)
    }

    @Test
    fun `the flat page takes the longer of each pair of sides`() {
        // top 100.1, bottom 110.5 -> 110 wide; left 138.1, right 152.1 -> 152 tall
        assertEquals(110 to 152, PageCorners.flatSize(listOf(tl, tr, br, bl)))
    }
}
