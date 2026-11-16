package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Test

/** The thumb's position and length against the text's scroll position (pixels). */
class FastScrollMathTest {
    @Test
    fun `a text that fits has nothing to scroll`() {
        assertEquals(0, FastScrollMath.range(contentPx = 300, viewportPx = 400))
        assertEquals(0, FastScrollMath.range(contentPx = 400, viewportPx = 400))
        assertEquals(600, FastScrollMath.range(contentPx = 1000, viewportPx = 400))
    }

    @Test
    fun `the thumb is the share of the track the text fills, never shorter than the minimum`() {
        assertEquals(80, FastScrollMath.thumbLength(trackPx = 400, viewportPx = 400, contentPx = 2000, minPx = 40))
        // A very long text: the thumb stays grabbable.
        assertEquals(40, FastScrollMath.thumbLength(trackPx = 400, viewportPx = 400, contentPx = 100_000, minPx = 40))
        // A text that fits fills the track.
        assertEquals(400, FastScrollMath.thumbLength(trackPx = 400, viewportPx = 400, contentPx = 300, minPx = 40))
    }

    @Test
    fun `the thumb starts at the top and ends at the bottom of its track`() {
        val range = 1600
        assertEquals(0, FastScrollMath.thumbTop(scrollY = 0, range = range, trackPx = 400, thumbPx = 80))
        assertEquals(320, FastScrollMath.thumbTop(scrollY = range, range = range, trackPx = 400, thumbPx = 80))
        assertEquals(160, FastScrollMath.thumbTop(scrollY = 800, range = range, trackPx = 400, thumbPx = 80))
    }

    @Test
    fun `dragging the thumb to a place scrolls the text to the same proportion`() {
        assertEquals(0, FastScrollMath.scrollY(top = 0, range = 1600, trackPx = 400, thumbPx = 80))
        assertEquals(1600, FastScrollMath.scrollY(top = 320, range = 1600, trackPx = 400, thumbPx = 80))
        assertEquals(800, FastScrollMath.scrollY(top = 160, range = 1600, trackPx = 400, thumbPx = 80))
    }

    @Test
    fun `position and scroll map back to each other`() {
        for (scroll in listOf(0, 1, 137, 800, 1599, 1600)) {
            val top = FastScrollMath.thumbTop(scroll, range = 1600, trackPx = 400, thumbPx = 80)
            val back = FastScrollMath.scrollY(top, range = 1600, trackPx = 400, thumbPx = 80)
            // One pixel of thumb travel is 1600 / 320 = 5 pixels of text: the round trip can be that far off.
            assertEquals("scroll $scroll", scroll.toDouble(), back.toDouble(), 5.0)
        }
    }

    @Test
    fun `out of range values are kept inside the track and the text`() {
        assertEquals(0, FastScrollMath.thumbTop(scrollY = -20, range = 1600, trackPx = 400, thumbPx = 80))
        assertEquals(320, FastScrollMath.thumbTop(scrollY = 9999, range = 1600, trackPx = 400, thumbPx = 80))
        assertEquals(1600, FastScrollMath.scrollY(top = 9999, range = 1600, trackPx = 400, thumbPx = 80))
        assertEquals(0, FastScrollMath.scrollY(top = -5, range = 1600, trackPx = 400, thumbPx = 80))
    }

    @Test
    fun `nothing to scroll means the thumb stays at the top and does not move the text`() {
        assertEquals(0, FastScrollMath.thumbTop(scrollY = 50, range = 0, trackPx = 400, thumbPx = 400))
        assertEquals(0, FastScrollMath.scrollY(top = 200, range = 0, trackPx = 400, thumbPx = 400))
    }
}
