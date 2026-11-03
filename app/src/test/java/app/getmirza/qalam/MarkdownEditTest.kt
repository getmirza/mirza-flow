package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The editor's buttons (plan §5.7): each marks or unmarks only the line or the words it is on. */
class MarkdownEditTest {
    private fun edit(text: String, at: Int = text.length, end: Int = at) = MarkdownEdit.Edit(text, at, end)

    @Test
    fun `heading toggles on the line the cursor is on, and only that line`() {
        val text = "سلام\nبودجه\nپایان"
        val on = MarkdownEdit.toggleLine(edit(text, at = 7), MarkdownEdit.Line.HEADING)
        assertEquals("سلام\n## بودجه\nپایان", on.text)
        assertEquals(10, on.start) // the cursor keeps its place in the words
        val off = MarkdownEdit.toggleLine(on, MarkdownEdit.Line.HEADING)
        assertEquals(text, off.text)
        assertEquals(7, off.start)
    }

    @Test
    fun `a line is one kind at a time - list replaces heading`() {
        val list = MarkdownEdit.toggleLine(edit("## بودجه", at = 5), MarkdownEdit.Line.BULLET)
        assertEquals("- بودجه", list.text)
    }

    @Test
    fun `the checklist button goes empty box, ticked box, plain line`() {
        val a = MarkdownEdit.toggleLine(edit("خرید سرور"), MarkdownEdit.Line.CHECK)
        assertEquals("- [ ] خرید سرور", a.text)
        val b = MarkdownEdit.toggleLine(a, MarkdownEdit.Line.CHECK)
        assertEquals("- [x] خرید سرور", b.text)
        val c = MarkdownEdit.toggleLine(b, MarkdownEdit.Line.CHECK)
        assertEquals("خرید سرور", c.text)
    }

    @Test
    fun `several selected lines are marked together`() {
        val text = "یک\nدو\nسه"
        val r = MarkdownEdit.toggleLine(edit(text, at = 0, end = 4), MarkdownEdit.Line.BULLET)
        assertEquals("- یک\n- دو\nسه", r.text)
    }

    @Test
    fun `bold wraps the selection, or the word under the cursor, and unwraps it again`() {
        val sel = MarkdownEdit.toggleBold(edit("سقف تبلیغات کم شد", at = 4, end = 11))
        assertEquals("سقف **تبلیغات** کم شد", sel.text)
        val back = MarkdownEdit.toggleBold(MarkdownEdit.Edit(sel.text, 6, 13))
        assertEquals("سقف تبلیغات کم شد", back.text)
        val word = MarkdownEdit.toggleBold(edit("سقف تبلیغات کم شد", at = 6))
        assertEquals("سقف **تبلیغات** کم شد", word.text)
    }

    @Test
    fun `the page shows styles and hides the marks`() {
        val text = "## بودجه\n- سقف **کم** شد\n- [x] گزارش"
        val styles = MarkdownEdit.styles(text)
        val heading = styles.first { it.kind == MarkdownEdit.Kind.HEADING }
        assertEquals(0, heading.markStart); assertEquals(3, heading.markEnd); assertEquals(8, heading.end)
        assertTrue(styles.any { it.kind == MarkdownEdit.Kind.BULLET && text.substring(it.markStart, it.markEnd) == "- " })
        val bold = styles.first { it.kind == MarkdownEdit.Kind.BOLD }
        assertEquals("**کم**", text.substring(bold.start, bold.end))
        assertTrue(styles.any { it.kind == MarkdownEdit.Kind.CHECKED && text.substring(it.markStart, it.markEnd) == "- [x] " })
    }

    @Test
    fun `plain spoken text has no styles`() {
        assertEquals(emptyList<MarkdownEdit.Style>(), MarkdownEdit.styles("سلام به همه. امروز بودجه را می‌بندیم.\n\nسارا گزارش می‌دهد."))
    }

    @Test
    fun `the output page shows checklist boxes and keeps other text`() {
        assertEquals("- ☐ نامه\n- ☑ گزارش\nمتن - [x] وسط خط", MarkdownEdit.forReading("- [ ] نامه\n- [x] گزارش\nمتن - [x] وسط خط"))
    }

    @Test
    fun `the reading view keeps the writer lines`() {
        val text = "## بودجه\n- سقف کم شد. تبلیغات هم.\n- [x] گزارش"
        val sentences = TranscriptSync.sentences(text)
        assertEquals(listOf("## بودجه", "- سقف کم شد.", "تبلیغات هم.", "- [x] گزارش"), sentences)
        assertEquals(listOf(false, true, false, true), TranscriptSync.startsLine(text, sentences).toList())
    }
}
