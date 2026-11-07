package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Test

class AutoCaptureTest {
    private fun page(dx: Float = 0f) = listOf(PagePoint(100f + dx, 100f), PagePoint(500f + dx, 100f), PagePoint(500f + dx, 700f), PagePoint(100f + dx, 700f))

    // A 600 x 800 picture: diagonal 1000, so "still" is within 20 px and "new page" beyond 100 px.
    private fun AutoCapture.at(ms: Long, corners: List<PagePoint>?) = feed(corners, 600, 800, ms)

    @Test
    fun `a page held still for a second is taken once`() {
        val auto = AutoCapture()
        assertEquals(0f, auto.at(0, page()))
        assertEquals(0.5f, auto.at(500, page(dx = 5f)), 1e-3f) // a little wobble is still "still"
        assertEquals(1f, auto.at(1000, page()))
        assertEquals(0f, auto.at(1500, page())) // the same page is not taken again
        assertEquals(0f, auto.at(3000, page()))
    }

    @Test
    fun `moving the phone starts the hold again`() {
        val auto = AutoCapture()
        auto.at(0, page())
        auto.at(800, page())
        assertEquals(0f, auto.at(900, page(dx = 40f)))
        assertEquals(0.5f, auto.at(1400, page(dx = 40f)), 1e-3f)
    }

    @Test
    fun `a new page is taken after the old one went away or moved far`() {
        val auto = AutoCapture()
        auto.at(0, page()); assertEquals(1f, auto.at(1000, page()))
        auto.at(1100, null) // page taken away
        auto.at(1200, page()); assertEquals(1f, auto.at(2200, page()))
        auto.at(2300, page(dx = 150f)) // the next page lies elsewhere
        assertEquals(1f, auto.at(3300, page(dx = 150f)))
    }

    @Test
    fun `a photo taken by hand also waits for the next page`() {
        val auto = AutoCapture()
        auto.at(0, page())
        auto.taken(page())
        assertEquals(0f, auto.at(2000, page()))
    }
}
