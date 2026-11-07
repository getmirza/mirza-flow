package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceWatchTest {
    @Test fun `no warning while the meeting sound arrives`() {
        val w = SourceWatch()
        for (t in 0..30_000 step 100) assertFalse(w.update(t.toLong(), mic = 0.3f, system = 0.2f))
    }

    @Test fun `warns after ten quiet seconds when the microphone is heard`() {
        val w = SourceWatch()
        var firstWarning = -1L
        for (t in 0..20_000 step 100) {
            if (w.update(t.toLong(), mic = 0.3f, system = 0f) && firstWarning < 0) firstWarning = t.toLong()
        }
        assertEquals(10_000L, firstWarning)
    }

    @Test fun `no warning when nobody speaks at all`() {
        val w = SourceWatch()
        for (t in 0..60_000 step 100) assertFalse(w.update(t.toLong(), mic = 0f, system = 0f))
    }

    @Test fun `the warning goes away when the meeting sound comes back`() {
        val w = SourceWatch()
        for (t in 0..12_000 step 100) w.update(t.toLong(), 0.3f, 0f)
        assertTrue(w.update(12_100, 0.3f, 0f))
        assertFalse(w.update(12_200, 0.3f, 0.2f))
    }

    @Test fun `peak is the loudest sample`() {
        assertEquals(0.5f, peakOf(shortArrayOf(0, -16384, 100)), 0.001f)
        assertEquals(0f, peakOf(ShortArray(0)), 0f)
    }
}
