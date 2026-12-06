package app.getmirza.keyboard.full

import com.anysoftkeyboard.keyboards.views.MirzaTouchAreas
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MirzaTouchDriftTest {
    // Keys 100 wide, 100 tall; «ا» centred at (500, 500), «ه» one row above at (500, 400), «ل» one column over at (600, 500).
    private fun touch(keyX: Int, keyY: Int) = MirzaTouchDrift.Touch(keyX, keyY + 20, keyX, keyY, 100, 100)

    @Test
    fun `a letter deleted and replaced by the key above moves the drift up`() {
        val d = MirzaTouchDrift()
        d.onLetter('ا'.code, touch(500, 500), 0)
        d.onDelete(500)
        assertTrue(d.onLetter('ه'.code, touch(500, 400), 900))
        assertTrue("moved up (negative y): ${d.driftY}", d.driftY < 0f)
        assertEquals(0f, d.driftX, 1e-6f)
    }

    @Test
    fun `repeated same-way corrections stop at the clamp`() {
        val d = MirzaTouchDrift()
        var t = 0L
        repeat(100) {
            d.onLetter('ا'.code, touch(500, 500), t); d.onDelete(t + 100); d.onLetter('ه'.code, touch(500, 400), t + 300)
            t += 5000
        }
        assertEquals(-MirzaTouchDrift.MAX_SHARE, d.driftY, 1e-6f)
    }

    @Test
    fun `opposite corrections average out`() {
        val d = MirzaTouchDrift()
        var t = 0L
        repeat(10) {
            d.onLetter('ا'.code, touch(500, 500), t); d.onDelete(t + 100); d.onLetter('ه'.code, touch(500, 400), t + 300); t += 5000
            d.onLetter('ه'.code, touch(500, 400), t); d.onDelete(t + 100); d.onLetter('ا'.code, touch(500, 500), t + 300); t += 5000
        }
        assertEquals(0f, d.driftY, 1e-5f)
    }

    @Test
    fun `no learning when the replacement is far away, late, the same key, or after another key`() {
        val d = MirzaTouchDrift()
        d.onLetter('ا'.code, touch(500, 500), 0); d.onDelete(100)
        assertFalse("far key", d.onLetter('م'.code, touch(100, 100), 200))
        d.onLetter('ا'.code, touch(500, 500), 1000); d.onDelete(1100)
        assertFalse("too late", d.onLetter('ه'.code, touch(500, 400), 1100 + MirzaTouchDrift.WINDOW_MS + 1))
        d.onLetter('ا'.code, touch(500, 500), 9000); d.onDelete(9100)
        assertFalse("same key", d.onLetter('ا'.code, touch(500, 500), 9200))
        d.onLetter('ا'.code, touch(500, 500), 12000); d.onDelete(12100); d.onOther()
        assertFalse("space between", d.onLetter('ه'.code, touch(500, 400), 12200))
        assertEquals(0, d.samples)
    }

    @Test
    fun `publish scales the drift to key pixels and reset clears it`() {
        val d = MirzaTouchDrift()
        d.onLetter('ا'.code, touch(500, 500), 0); d.onDelete(10); d.onLetter('ه'.code, touch(500, 400), 20)
        d.publish(100, 100)
        assertEquals(-1, MirzaTouchAreas.sDriftY) // -0.01 of 100 pixels
        d.reset()
        assertEquals(0, MirzaTouchAreas.sDriftY)
    }
}
