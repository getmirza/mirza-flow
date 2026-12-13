package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
    fun `a sensor frame turned upright moves its points with it`() {
        // A 40 x 30 sensor frame; the point near its top-left corner.
        val p = PagePoint(4f, 3f)
        assertEquals(p, PageCorners.rotate(p, 40, 30, 0))
        assertEquals(PagePoint(27f, 4f), PageCorners.rotate(p, 40, 30, 90)) // phone held upright: near the top-right
        assertEquals(PagePoint(36f, 27f), PageCorners.rotate(p, 40, 30, 180))
        assertEquals(PagePoint(3f, 36f), PageCorners.rotate(p, 40, 30, 270))
    }

    @Test
    fun `a 3x4 picture filling a taller view is scaled up and cropped at the sides`() {
        // 300 x 400 into 600 x 1000: scale 2.5 (to fill the height), 750 wide, 75 cut on each side.
        assertEquals(PagePoint(-75f, 0f), PageCorners.fillCenter(PagePoint(0f, 0f), 300, 400, 600, 1000))
        assertEquals(PagePoint(300f, 500f), PageCorners.fillCenter(PagePoint(150f, 200f), 300, 400, 600, 1000))
    }

    @Test
    fun `the flat page takes the longer of each pair of sides`() {
        // top 100.1, bottom 110.5 -> 110 wide; left 138.1, right 152.1 -> 152 tall
        assertEquals(110 to 152, PageCorners.flatSize(listOf(tl, tr, br, bl)))
    }

    private val square = listOf(PagePoint(0f, 0f), PagePoint(100f, 0f), PagePoint(100f, 200f), PagePoint(0f, 200f))

    @Test
    fun `with no bend each corner of the page comes from its corner of the photo`() {
        val corners = listOf(tl, tr, br, bl)
        listOf(0f to 0f, 1f to 0f, 1f to 1f, 0f to 1f).forEachIndexed { i, (u, v) ->
            val at = PageCorners.bentPoint(corners, PageCorners.Bend.NONE, u, v)
            assertEquals(corners[i].x, at.x, 0.01f)
            assertEquals(corners[i].y, at.y, 0.01f)
        }
    }

    @Test
    fun `the middle of a bowed edge is taken from the bow and its corners stay`() {
        val bend = PageCorners.Bend(PagePoint(0f, -20f), PagePoint(0f, -10f))
        assertEquals(-20f, PageCorners.bentPoint(square, bend, 0.5f, 0f).y, 0.01f)
        assertEquals(190f, PageCorners.bentPoint(square, bend, 0.5f, 1f).y, 0.01f)
        assertEquals(0f, PageCorners.bentPoint(square, bend, 1f, 0f).y, 0.01f)
    }

    @Test
    fun `a bowed page comes out as wide as the paper, in even steps from edge to edge`() {
        val bend = PageCorners.Bend(PagePoint(0f, -30f), PagePoint(0f, -30f))
        val (size, us) = PageCorners.bentColumns(square, bend, 10)
        assertTrue(size.first > 115)
        assertEquals(0f, us.first(), 0f)
        assertEquals(1f, us.last(), 0f)
        assertEquals(0.5f, us[5], 0.01f)
        // where the paper runs steeply (near the sides) a step covers less of the photo's width
        assertTrue(us[1] - us[0] < us[5] - us[4])
    }
}
