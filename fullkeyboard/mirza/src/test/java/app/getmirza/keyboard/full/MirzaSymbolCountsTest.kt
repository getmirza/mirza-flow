package app.getmirza.keyboard.full

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spec م۲ (B5): the bar's symbols on a symbols page, the person's most used first. */
class MirzaSymbolCountsTest {
    @Test
    fun `with nothing counted the bar shows the fixed list of the language`() {
        val c = MirzaSymbolCounts()
        assertEquals(MirzaSymbolCounts.DEFAULTS_FA.take(6), c.top("fa"))
        assertEquals(MirzaSymbolCounts.DEFAULTS_EN.take(6), c.top("en"))
    }

    @Test
    fun `the most used come first and the fixed list fills the rest`() {
        val c = MirzaSymbolCounts()
        repeat(3) { c.count('+'.code) }
        repeat(2) { c.count('='.code) }
        c.count('»'.code)
        assertEquals(listOf("+", "=", "»", "؟", "!", "«"), c.top("fa"))
    }

    @Test
    fun `letters, digits, spaces and the half-space are not symbols`() {
        val c = MirzaSymbolCounts()
        for (ch in "aب۱1 ‌\n") assertFalse("$ch", c.count(ch.code))
        for (ch in "؟،؛٪﷼«»!@#") assertTrue("$ch", MirzaSymbolCounts.isSymbol(ch.code))
        assertFalse(c.dirty)
    }

    @Test
    fun `counts survive encoding, and counts made before the file is read are kept`() {
        val c = MirzaSymbolCounts()
        repeat(4) { c.count('#'.code) }
        assertTrue(c.dirty)
        val text = c.encode()
        assertFalse(c.dirty)
        val copy = MirzaSymbolCounts()
        copy.count('#'.code)
        copy.load(text + "\nbad\n65\t9")
        assertEquals(5, copy.countOf("#"))
        assertEquals("a letter in the file is ignored", 0, copy.countOf("A"))
    }

    @Test
    fun `past the cap every count halves so a new favourite can still win`() {
        val c = MirzaSymbolCounts()
        repeat(MirzaSymbolCounts.CAP - 1) { c.count('!'.code) }
        c.count('?'.code)
        c.count('!'.code)
        assertEquals(MirzaSymbolCounts.CAP / 2, c.countOf("!"))
        assertEquals(0, c.countOf("?"))
    }
}
