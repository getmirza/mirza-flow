package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which stretch of the recording the live timeline shows, and where (plan §5.3). */
class LiveWindowTest {
    @Test
    fun `now sits at three quarters of the width and the last 30 seconds fill the rest`() {
        val w = LiveWindow()
        w.update(nowMs = 60_000)
        assertEquals(30_000L, w.spanMs)
        assertEquals(0.75f * 1000, w.xOf(60_000, 1000f), 0.5f)
        assertEquals(0f, w.xOf(60_000 - 22_500, 1000f), 0.5f)
        // The quarter on the right is still empty: the future.
        assertEquals(1000f, w.xOf(60_000 + 7_500, 1000f), 0.5f)
    }

    @Test
    fun `at the start of a recording the bars begin just left of now, the rest is empty`() {
        val w = LiveWindow()
        w.update(nowMs = 2_000)
        assertEquals(1000f * 20_500 / 30_000, w.xOf(0, 1000f), 0.5f)
        assertEquals(2_000L, w.msAt(750f, 1000f))
    }

    @Test
    fun `zoom changes how many seconds fit, between 10 and 120, so the speed changes too`() {
        val w = LiveWindow()
        w.zoomBy(0.1f)
        assertEquals(LiveWindow.MIN_SPAN_MS, w.spanMs)
        w.zoomBy(100f)
        assertEquals(LiveWindow.MAX_SPAN_MS, w.spanMs)
        // Pixels per second: wider window, slower movement.
        val slow = 1000f / (w.spanMs / 1000f)
        w.zoomBy(0.25f)
        val fast = 1000f / (w.spanMs / 1000f)
        assertTrue(fast > slow)
    }

    @Test
    fun `dragging back stops following now, and back to now follows again`() {
        val w = LiveWindow()
        w.update(nowMs = 120_000)
        w.dragBy(dxPx = 500f, widthPx = 1000f) // to the right: further into the past
        assertFalse(w.following)
        assertEquals(120_000L - 15_000L, w.endMs)
        w.update(nowMs = 130_000) // the recording goes on; the view stays where the user left it
        assertEquals(105_000L, w.endMs)
        w.backToNow()
        assertTrue(w.following)
        assertEquals(130_000L, w.endMs)
    }

    @Test
    fun `dragging past now or before the start is held at the edges`() {
        val w = LiveWindow()
        w.update(nowMs = 120_000)
        w.dragBy(dxPx = -800f, widthPx = 1000f) // into the future
        assertTrue(w.following)
        assertEquals(120_000L, w.endMs)
        w.dragBy(dxPx = 100_000f, widthPx = 1000f)
        assertEquals(0L, w.endMs)
    }

    @Test
    fun `the ruler steps 5, 10 or 30 seconds with the zoom`() {
        assertEquals(5_000L, LiveWindow.tickStep(10_000))
        assertEquals(10_000L, LiveWindow.tickStep(30_000))
        assertEquals(30_000L, LiveWindow.tickStep(120_000))
    }
}
