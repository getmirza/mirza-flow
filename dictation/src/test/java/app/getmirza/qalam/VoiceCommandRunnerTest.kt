package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spec ص۷ and plan V5: each command does its edit at the cursor, and every executed command can be taken back. */
class VoiceCommandRunnerTest {
    /** A field with its text, cursor (or selection) and editor session, as the keyboard sees it. */
    private class Field(text: String) : CommandField {
        var text = text
            set(value) { field = value; selStart = value.length; selEnd = value.length }
        var selStart = text.length
        var selEnd = text.length
        override var session = 1
        /** The editor does not say where its selection is (a slow editor's read times out). */
        var selectionUnknown = false
        override fun selection() = if (selectionUnknown) null else selStart to selEnd
        override fun before(max: Int) = text.substring(0, selStart).takeLast(max)
        override fun after(max: Int) = text.substring(selEnd).take(max)
        override fun replaceBefore(count: Int, text: String): Boolean {
            val head = this.text.substring(0, selStart).dropLast(count) + text
            val tail = this.text.substring(selEnd)
            this.text = head + tail
            selStart = head.length; selEnd = head.length
            return true
        }
    }

    private val timers = mutableListOf<() -> Unit>()
    private fun elapse() { val now = timers.toList(); timers.clear(); now.forEach { it() } }

    private fun runner(f: Field) = VoiceCommandRunner({ f }, { _, block -> timers.add(block) })

    @Test
    fun `punctuation goes right after the word, a space after it, and the button takes it back`() {
        val f = Field("سلام خوبی ")
        val r = runner(f)
        r.run(VoiceCommand.QUESTION)
        assertEquals("سلام خوبی؟ ", f.text)
        assertTrue(r.undoOpen)
        r.undo()
        assertEquals("سلام خوبی ", f.text)
        r.run(VoiceCommand.COMMA)
        assertEquals("سلام خوبی، ", f.text)
        f.text = "hello there "
        r.run(VoiceCommand.COMMA)
        assertEquals("hello there, ", f.text)
        r.undo()
        r.run(VoiceCommand.QUESTION)
        assertEquals("hello there? ", f.text)
    }

    @Test
    fun `new line and its undo`() {
        val f = Field("خرید امروز ")
        val r = runner(f)
        r.run(VoiceCommand.NEW_LINE)
        assertEquals("خرید امروز\n", f.text)
        r.run(VoiceCommand.UNDO)
        assertEquals("خرید امروز ", f.text)
    }

    @Test
    fun `undo never touches text that changed after the command`() {
        val f = Field("سلام ")
        val r = runner(f)
        r.run(VoiceCommand.PERIOD)
        f.text += "بعدش اینو نوشتم"
        r.undo()
        assertEquals("سلام. بعدش اینو نوشتم", f.text)
        val g = Field("سلام ")
        val s = runner(g)
        s.run(VoiceCommand.PERIOD)
        s.textWritten()
        s.undo()
        assertEquals("a dictation after the command ends its undo", "سلام. ", g.text)
    }

    @Test
    fun `the undo window closes after three seconds but saying undo still works`() {
        val f = Field("سلام ")
        val r = runner(f)
        r.run(VoiceCommand.PERIOD)
        elapse()
        assertFalse(r.undoOpen)
        r.run(VoiceCommand.UNDO)
        assertEquals("سلام ", f.text)
    }

    // Review 1, finding 3 (26 Nov): undo is bound to the editor session and a checked cursor and surrounding text.
    @Test
    fun `undo never writes into another editor session`() {
        val f = Field("سلام ")
        val r = runner(f)
        r.run(VoiceCommand.NEW_LINE)
        assertEquals("سلام\n", f.text)
        f.session = 2
        r.undo()
        assertEquals("another editor: nothing written", "سلام\n", f.text)
    }

    // Review 2, finding 2 (26 Nov): an input restart ends the undo, even with the same session number and text.
    @Test
    fun `an input restart ends the undo even when the editor and text look the same`() {
        val f = Field("سلام ")
        val r = runner(f)
        r.run(VoiceCommand.PERIOD)
        r.fieldChanged() // composer reused for another chat: same box, same text
        assertFalse(r.undoOpen)
        r.run(VoiceCommand.UNDO)
        assertEquals("سلام. ", f.text)
    }

    @Test
    fun `undo does nothing after the cursor moved or text appeared after it`() {
        val f = Field("سلام ")
        val r = runner(f)
        r.run(VoiceCommand.PERIOD)
        f.selStart = 2; f.selEnd = 2 // cursor moved
        r.undo()
        assertEquals("سلام. ", f.text)

        val h = Field("اول ")
        val t = runner(h)
        t.run(VoiceCommand.PERIOD)
        h.text = "اول. x"
        h.selStart = 5; h.selEnd = 5 // cursor back where it was, but text after it now
        t.undo()
        assertEquals("text after the cursor changed: nothing", "اول. x", h.text)
    }

    // Review 1, finding 4 (26 Nov; decision 5): with a selection a command does nothing, so the selection stays.
    @Test
    fun `a command with selected text does nothing and keeps the selection`() {
        for (command in listOf(VoiceCommand.NEW_LINE, VoiceCommand.PERIOD, VoiceCommand.QUESTION)) {
            val f = Field("سلام دنیا")
            f.selStart = 5; f.selEnd = 9
            val r = runner(f)
            r.run(command)
            assertEquals(command.name, "سلام دنیا", f.text)
            assertEquals(5 to 9, f.selection())
            assertTrue(r.note!!.isNotEmpty())
        }
    }

    // Review 2, finding 3 (26 Nov): a field that does not say where its selection is may have one.
    @Test
    fun `a field that does not answer where the selection is gets no command`() {
        val f = Field("سلام دنیا").apply { selectionUnknown = true }
        val r = runner(f)
        r.run(VoiceCommand.NEW_LINE)
        assertEquals("سلام دنیا", f.text)
        assertFalse(r.undoOpen)
        assertTrue(r.note!!.isNotEmpty())
    }
}
