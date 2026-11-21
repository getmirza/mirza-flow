package app.getmirza.qalam

import app.getmirza.qalam.KeyboardTools.Panel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardToolsTest {
    @Test
    fun `a bar button opens its panel and closes it on a second tap`() {
        assertEquals(Panel.RECENT, KeyboardTools.toggle(null, Panel.RECENT))
        assertNull(KeyboardTools.toggle(Panel.RECENT, Panel.RECENT))
        assertEquals(Panel.EMOJI, KeyboardTools.toggle(Panel.CLIPBOARD, Panel.EMOJI))
    }

    @Test
    fun `the clipboard list keeps the newest five, once each, and skips empty copies`() {
        var clips = emptyList<String>()
        listOf("a", "b", "c", "d", "e", "f", "c", "  ", null).forEach { clips = KeyboardTools.pushClip(clips, it) }
        assertEquals(listOf("c", "f", "e", "d", "b"), clips)
    }

    @Test
    fun `every emoji is listed once`() {
        assertTrue(KeyboardTools.EMOJI.size >= 40)
        assertEquals(KeyboardTools.EMOJI.size, KeyboardTools.EMOJI.toSet().size)
    }

    @Test
    fun `the language button goes round the offered languages`() {
        assertEquals("en", KeyboardTools.nextLanguage(listOf("fa", "en"), "fa"))
        assertEquals("fa", KeyboardTools.nextLanguage(listOf("fa", "en"), "en"))
        assertEquals("fa", KeyboardTools.nextLanguage(listOf("fa", "en"), "xx"))
        assertNull(KeyboardTools.nextLanguage(listOf("fa"), "fa"))
    }
}
