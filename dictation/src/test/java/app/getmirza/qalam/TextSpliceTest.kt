package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Test

class TextSpliceTest {
    @Test
    fun `empty field takes the text as is`() {
        assertEquals(Splice("سلام", 4, "سلام"), spliceDictation("", 0, 0, "سلام"))
    }

    @Test
    fun `appending after a word adds one space`() {
        val s = spliceDictation("سلام", 4, 4, "دنیا")
        assertEquals("سلام دنیا", s.text)
        assertEquals(s.text.length, s.cursor)
        assertEquals(" دنیا", s.inserted)
    }

    @Test
    fun `no double space after existing whitespace`() {
        assertEquals("سلام دنیا", spliceDictation("سلام ", 5, 5, "دنیا").text)
        assertEquals("سلام\nدنیا", spliceDictation("سلام\n", 5, 5, "دنیا").text)
    }

    @Test
    fun `inserting mid text separates both sides`() {
        val s = spliceDictation("الف ج", 4, 4, "ب")
        assertEquals("الف ب ج", s.text)
        assertEquals(5, s.cursor)
    }

    @Test
    fun `selection is replaced and reversed selection is normalised`() {
        assertEquals("یک سه", spliceDictation("یک دو", 3, 5, "سه").text)
        assertEquals("یک سه", spliceDictation("یک دو", 5, 3, "سه").text)
    }

    @Test
    fun `unknown or out of range cursor appends at the end`() {
        assertEquals("یک دو", spliceDictation("یک", -1, -1, "دو").text)
        assertEquals("یک دو", spliceDictation("یک", 9, 9, "دو").text)
    }

    @Test
    fun `no space before punctuation or after zwnj`() {
        assertEquals("سلام،", spliceDictation("سلام", 4, 4, "،").text)
        assertEquals("می‌روم", spliceDictation("می‌", 3, 3, "روم").text)
        assertEquals("خوبی؟", spliceDictation("خوبی", 4, 4, "؟").text)
    }

    @Test
    fun `blank dictation leaves field unchanged`() {
        assertEquals(Splice("abc", 1, ""), spliceDictation("abc", 1, 1, "  "))
    }
}
