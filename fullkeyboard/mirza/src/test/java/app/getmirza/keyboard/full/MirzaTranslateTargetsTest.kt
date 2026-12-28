package app.getmirza.keyboard.full

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MirzaTranslateTargetsTest {
    private fun codes(text: String, locales: List<String>) = MirzaTranslateTargets.choices(text, locales).map { it.code }

    @Test
    fun `Persian text offers English first and never Persian`() {
        val c = codes("سلام، فردا می‌آیم", listOf("fa_IR", "en_US"))
        assertEquals("en", c.first())
        assertFalse("fa" in c)
    }

    @Test
    fun `Latin text offers Persian first, then English, then the other keyboards`() {
        val c = codes("see you tomorrow", listOf("en_US", "fa_IR", "de_DE"))
        assertEquals(listOf("fa", "en", "de"), c.take(3))
    }

    @Test
    fun `the person's keyboard languages come before the common ones`() {
        val c = codes("سلام", listOf("fa", "ru"))
        assertEquals(listOf("en", "ru"), c.take(2))
    }

    @Test
    fun `unknown locales are skipped and the list is capped and has no repeats`() {
        val c = codes("hello", listOf("xx", "fa", "en", "ar", "tr", "de", "fr", "ru"))
        assertTrue(c.size <= MirzaTranslateTargets.MAX)
        assertEquals(c.size, c.toSet().size)
        assertFalse("xx" in c)
    }
}
