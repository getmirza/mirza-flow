package app.getmirza.keyboard.full

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spec ع۲ (B1): the per-app digit choice. Twice in a row with a long press; a plain number breaks the run; capped. */
class MirzaDigitMemoryTest {
    private val telegram = "org.telegram.messenger"

    @Test
    fun `two numbers started with the long press in a row teach the app its shape`() {
        val m = MirzaDigitMemory()
        assertFalse(m.onDigit(telegram, startsNumber = true, longPress = true, shape = DigitShape.LATIN))
        assertNull("once is not enough", m.shapeFor(telegram))
        // The rest of the same number does not count.
        assertFalse(m.onDigit(telegram, startsNumber = false, longPress = false, shape = DigitShape.LATIN))
        assertTrue(m.onDigit(telegram, startsNumber = true, longPress = true, shape = DigitShape.LATIN))
        assertEquals(DigitShape.LATIN, m.shapeFor(telegram))
        assertNull("other apps keep their own", m.shapeFor("com.whatsapp"))
    }

    @Test
    fun `a number typed the plain way, or in another app, breaks the run`() {
        val m = MirzaDigitMemory()
        m.onDigit(telegram, true, true, DigitShape.LATIN)
        m.onDigit(telegram, true, false, DigitShape.PERSIAN)
        m.onDigit(telegram, true, true, DigitShape.LATIN)
        assertNull(m.shapeFor(telegram))
        m.onDigit("com.whatsapp", true, true, DigitShape.LATIN)
        m.onDigit(telegram, true, true, DigitShape.LATIN)
        assertNull(m.shapeFor(telegram))
        // Back to Persian: twice with the long press again.
        m.onDigit(telegram, true, true, DigitShape.LATIN)
        assertEquals(DigitShape.LATIN, m.shapeFor(telegram))
        m.onDigit(telegram, true, true, DigitShape.PERSIAN)
        m.onDigit(telegram, true, true, DigitShape.PERSIAN)
        assertEquals(DigitShape.PERSIAN, m.shapeFor(telegram))
    }

    @Test
    fun `the list is capped, kept as text, and cleared by the setting`() {
        val m = MirzaDigitMemory(cap = 3)
        var writes = 0
        m.onChanged = { writes++ }
        for (i in 1..5) repeat(2) { m.onDigit("app$i", true, true, DigitShape.LATIN) }
        assertEquals(3, m.size)
        assertNull("the oldest left", m.shapeFor("app1"))
        assertEquals(DigitShape.LATIN, m.shapeFor("app5"))
        assertEquals(5, writes)
        val copy = MirzaDigitMemory(cap = 3).apply { load(m.encode()) }
        assertEquals(m.encode(), copy.encode())
        assertEquals(DigitShape.LATIN, copy.shapeFor("app4"))
        copy.load("broken line\napp9\tX\n\tL\napp7\tP")
        assertEquals("only well-formed lines", 1, copy.size)
        assertEquals(DigitShape.PERSIAN, copy.shapeFor("app7"))
        m.clear()
        assertEquals(0, m.size)
        assertEquals("", m.encode())
    }
}
