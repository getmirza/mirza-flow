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
        /** A range edit: exactly [start] to [end] is replaced, wherever the selection is. */
        override fun replace(start: Int, end: Int, text: String): Boolean {
            replaced += start to end
            val head = this.text.substring(0, start) + text
            this.text = head + this.text.substring(end)
            selStart = head.length; selEnd = head.length
            return true
        }
        val replaced = mutableListOf<Pair<Int, Int>>()
        /** Runs as the edit opens (the person selects a word just then, or the app moves to another draft). */
        var onBatch: (() -> Unit)? = null
        override fun <T> batch(block: () -> T): T {
            onBatch?.let { onBatch = null; it() }
            return block()
        }
    }

    private val timers = mutableListOf<() -> Unit>()
    private fun elapse() { val now = timers.toList(); timers.clear(); now.forEach { it() } }

    private fun runner(f: Field) = VoiceCommandRunner({ f }, { _, block -> timers.add(block) })

    @Test
    fun `punctuation goes right after the word, a space after it, and the button takes it back`() {
        val f = Field("سلام خوبی ")
        val r = runner(f)
        r.run(VoiceCommand.QUESTION, 1)
        assertEquals("سلام خوبی؟ ", f.text)
        assertTrue(r.undoOpen)
        r.undo()
        assertEquals("سلام خوبی ", f.text)
        r.run(VoiceCommand.COMMA, 1)
        assertEquals("سلام خوبی، ", f.text)
        f.text = "hello there "
        r.run(VoiceCommand.COMMA, 1)
        assertEquals("hello there, ", f.text)
        r.undo()
        r.run(VoiceCommand.QUESTION, 1)
        assertEquals("hello there? ", f.text)
    }

    @Test
    fun `new line and its undo`() {
        val f = Field("خرید امروز ")
        val r = runner(f)
        r.run(VoiceCommand.NEW_LINE, 1)
        assertEquals("خرید امروز\n", f.text)
        r.run(VoiceCommand.UNDO, 1)
        assertEquals("خرید امروز ", f.text)
    }

    @Test
    fun `undo never touches text that changed after the command`() {
        val f = Field("سلام ")
        val r = runner(f)
        r.run(VoiceCommand.PERIOD, 1)
        f.text += "بعدش اینو نوشتم"
        r.undo()
        assertEquals("سلام. بعدش اینو نوشتم", f.text)
        val g = Field("سلام ")
        val s = runner(g)
        s.run(VoiceCommand.PERIOD, 1)
        s.textWritten()
        s.undo()
        assertEquals("a dictation after the command ends its undo", "سلام. ", g.text)
    }

    @Test
    fun `the undo window closes after three seconds but saying undo still works`() {
        val f = Field("سلام ")
        val r = runner(f)
        r.run(VoiceCommand.PERIOD, 1)
        elapse()
        assertFalse(r.undoOpen)
        r.run(VoiceCommand.UNDO, 1)
        assertEquals("سلام ", f.text)
    }

    // Review 1, finding 3 (26 Nov): undo is bound to the editor session and a checked cursor and surrounding text.
    @Test
    fun `undo never writes into another editor session`() {
        val f = Field("سلام ")
        val r = runner(f)
        r.run(VoiceCommand.NEW_LINE, 1)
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
        r.run(VoiceCommand.PERIOD, 1)
        r.fieldChanged() // composer reused for another chat: same box, same text
        assertFalse(r.undoOpen)
        r.run(VoiceCommand.UNDO, 1)
        assertEquals("سلام. ", f.text)
    }

    @Test
    fun `undo does nothing after the cursor moved or text appeared after it`() {
        val f = Field("سلام ")
        val r = runner(f)
        r.run(VoiceCommand.PERIOD, 1)
        f.selStart = 2; f.selEnd = 2 // cursor moved
        r.undo()
        assertEquals("سلام. ", f.text)

        val h = Field("اول ")
        val t = runner(h)
        t.run(VoiceCommand.PERIOD, 1)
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
            r.run(command, 1)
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
        r.run(VoiceCommand.NEW_LINE, 1)
        assertEquals("سلام دنیا", f.text)
        assertFalse(r.undoOpen)
        assertTrue(r.note!!.isNotEmpty())
    }

    // Review 3, finding 1 (26 Nov): the edit is checked inside one batch and replaces a range, never the selection.
    @Test
    fun `a selection made as the edit opens is never replaced`() {
        for (command in listOf(VoiceCommand.NEW_LINE, VoiceCommand.PERIOD)) {
            val f = Field("سلام دنیا ")
            f.onBatch = { f.selStart = 5; f.selEnd = 9 }
            val r = runner(f)
            r.run(command, 1)
            assertEquals(command.name, "سلام دنیا ", f.text)
            assertEquals(5 to 9, f.selection())
            assertTrue(f.replaced.isEmpty())
            assertFalse(r.undoOpen)
        }
    }

    @Test
    fun `a command is one range edit that ends at the cursor`() {
        val f = Field("سلام خوبی  و بعد")
        f.selStart = 11; f.selEnd = 11
        runner(f).run(VoiceCommand.COMMA, 1)
        assertEquals("سلام خوبی، و بعد", f.text)
        assertEquals("the last letter and the spaces after it, up to the cursor", listOf(8 to 11), f.replaced)
    }

    @Test
    fun `a command with no text before the cursor does nothing`() {
        for (text in listOf("", "   ")) {
            val f = Field(text)
            val r = runner(f)
            r.run(VoiceCommand.PERIOD, 1)
            r.run(VoiceCommand.NEW_LINE, 1)
            assertEquals(text, f.text)
            assertTrue(f.replaced.isEmpty())
        }
    }

    // Review 3, finding 2 (26 Nov): a command belongs to the input session where its recording began.
    @Test
    fun `a command whose recording began in another input session does nothing`() {
        val f = Field("چت دوم ")
        f.session = 2 // the composer restarted for another chat while the dictation finished
        val r = runner(f)
        r.run(VoiceCommand.NEW_LINE, 1)
        assertEquals("چت دوم ", f.text)
        assertFalse(r.undoOpen)

        val g = Field("چت اول ")
        g.onBatch = { g.session = 2; g.text = "چت دوم " } // the restart lands as the edit opens
        runner(g).run(VoiceCommand.PERIOD, 1)
        assertEquals("چت دوم ", g.text)
    }

    // Review 3, finding 3 (26 Nov): the undo ends at the first editor change the command did not make.
    @Test
    fun `undo ends when the app reports a change, even with the same text and cursor`() {
        val f = Field("سلام ")
        val r = runner(f)
        r.run(VoiceCommand.PERIOD, 1)
        r.selectionReported(6, 6) // the command's own edit, reported back by the editor
        assertTrue("the command's own report keeps the undo", r.undoOpen)
        r.selectionReported(6, 6) // the app wrote the draft again: same text, same cursor
        assertFalse(r.undoOpen)
        r.run(VoiceCommand.UNDO, 1)
        assertEquals("the app's text stays", "سلام. ", f.text)
    }

    @Test
    fun `undo after only the command's own report still works`() {
        val f = Field("سلام ")
        val r = runner(f)
        r.run(VoiceCommand.PERIOD, 1)
        r.selectionReported(6, 6)
        r.run(VoiceCommand.UNDO, 1)
        assertEquals("سلام ", f.text)
    }

    @Test
    fun `a report of another cursor ends the undo at once`() {
        val f = Field("سلام ")
        val r = runner(f)
        r.run(VoiceCommand.PERIOD, 1)
        r.selectionReported(2, 2)
        r.selectionReported(6, 6)
        r.undo()
        assertEquals("سلام. ", f.text)
    }

    // Review 4, E: a mark never starts a line.
    @Test
    fun `a mark right after a line break does nothing`() {
        for (text in listOf("سلام\n", "سلام\n  ")) {
            for (command in listOf(VoiceCommand.PERIOD, VoiceCommand.COMMA, VoiceCommand.QUESTION)) {
                val f = Field(text)
                val r = runner(f)
                r.run(command, 1)
                assertEquals(command.name, text, f.text)
                assertFalse(r.undoOpen)
            }
        }
        val g = Field("سلام\n")
        runner(g).run(VoiceCommand.NEW_LINE, 1)
        assertEquals("an empty line can still be asked for", "سلام\n\n", g.text)
    }

    // Review 4, G: a new line after a space leaves the cursor where it was, so the editor sends no report for it.
    @Test
    fun `after an edit that leaves the cursor in place every report ends the undo`() {
        val f = Field("سلام ")
        val r = runner(f)
        r.run(VoiceCommand.NEW_LINE, 1)
        assertEquals("سلام\n", f.text)
        r.selectionReported(5, 5) // not the command's own: none was due
        assertFalse(r.undoOpen)
        r.run(VoiceCommand.UNDO, 1)
        assertEquals("سلام\n", f.text)

        val g = Field("سلام ")
        val s = runner(g)
        s.run(VoiceCommand.NEW_LINE, 1)
        s.run(VoiceCommand.UNDO, 1)
        assertEquals("with no report the undo works", "سلام ", g.text)
    }

    // Trello «نقطه و ویرگول زائد دیکته» (21 Dec 2026): the recogniser ends a dictation with «.» or «،» by itself; the mark
    // the person then asks for takes its place.
    @Test
    fun `the mark asked for takes the place of the stop or comma the recogniser left, and the undo brings it back`() {
        val f = Field("فردا میام. ")
        val r = runner(f)
        r.run(VoiceCommand.QUESTION, 1)
        assertEquals("فردا میام؟ ", f.text)
        r.undo()
        assertEquals("فردا میام. ", f.text)
        r.run(VoiceCommand.PERIOD, 1)
        assertEquals("one stop, not two", "فردا میام. ", f.text)
        f.text = "فردا میام،"
        r.run(VoiceCommand.PERIOD, 1)
        assertEquals("فردا میام. ", f.text)
        f.text = "فردا میام."
        r.run(VoiceCommand.COMMA, 1)
        assertEquals("فردا میام، ", f.text)
        f.text = "فردا میام. "
        r.run(VoiceCommand.NEW_LINE, 1)
        assertEquals("a new line keeps the stop", "فردا میام.\n", f.text)
    }

    @Test
    fun `a mark asked for is added after a question mark, three dots, a short form and a lone mark`() {
        val f = Field("واقعا؟ ")
        val r = runner(f)
        r.run(VoiceCommand.EXCLAIM, 1)
        assertEquals("واقعا؟! ", f.text)
        f.text = "خب... "
        r.run(VoiceCommand.QUESTION, 1)
        assertEquals("خب...؟ ", f.text)
        f.text = "this and etc. "
        r.run(VoiceCommand.COMMA, 1)
        assertEquals("this and etc., ", f.text)
        f.text = "."
        r.run(VoiceCommand.QUESTION, 1)
        assertEquals(".؟ ", f.text)
    }
}
