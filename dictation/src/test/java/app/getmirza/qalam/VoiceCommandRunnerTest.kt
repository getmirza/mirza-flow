package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spec ص۷ and plan V5: each command does its edit at the cursor, and every executed command can be taken back. */
class VoiceCommandRunnerTest {
    /** A field with its text, cursor (or selection) and editor session, as the keyboard sees it. */
    private class Field(text: String, var sendAction: Boolean = true) : CommandField {
        var text = text
            set(value) { field = value; selStart = value.length; selEnd = value.length }
        var selStart = text.length
        var selEnd = text.length
        override var session = 1
        var sent = 0
        var refuseSend = false
        override fun selection() = selStart to selEnd
        override fun before(max: Int) = text.substring(0, selStart).takeLast(max)
        override fun after(max: Int) = text.substring(selEnd).take(max)
        override fun replaceBefore(count: Int, text: String): Boolean {
            val head = this.text.substring(0, selStart).dropLast(count) + text
            val tail = this.text.substring(selEnd)
            this.text = head + tail
            selStart = head.length; selEnd = head.length
            return true
        }
        override fun canSend() = sendAction
        override fun send(): Boolean { if (refuseSend) return false; sent++; return true }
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
    fun `delete the last sentence keeps the ones before, and undo writes it back`() {
        val f = Field("سلام. فردا میام؟ این را ننوشتم ")
        val r = runner(f)
        r.run(VoiceCommand.DELETE_SENTENCE)
        assertEquals("سلام. فردا میام؟ ", f.text)
        r.run(VoiceCommand.DELETE_SENTENCE)
        assertEquals("سلام. ", f.text)
        r.run(VoiceCommand.UNDO)
        assertEquals("سلام. فردا میام؟ ", f.text)
        r.run(VoiceCommand.UNDO)
        assertEquals("only the last command comes back", "سلام. فردا میام؟ ", f.text)
        f.text = "خط اول\nخط دوم"
        r.run(VoiceCommand.DELETE_SENTENCE)
        assertEquals("خط اول\n", f.text)
        f.text = "   "
        r.run(VoiceCommand.DELETE_SENTENCE)
        assertEquals("   ", f.text)
    }

    // Review 1, finding 1 (26 Nov; orchestrator decision 1): «بفرست» never sends by itself.
    @Test
    fun `send only offers a confirm chip, and only the tap sends, with the same draft in the same editor`() {
        val f = Field("سلام ")
        val r = runner(f)
        r.run(VoiceCommand.SEND)
        elapse(); elapse()
        assertEquals("no timer sends", 0, f.sent)
        assertTrue(r.sendOffered)
        r.confirmSend()
        assertEquals(1, f.sent)
        assertFalse(r.sendOffered)
        r.confirmSend()
        assertEquals("one tap, one send", 1, f.sent)
    }

    @Test
    fun `the send chip goes away and sends nothing after an editor switch or a draft change`() {
        val f = Field("سلام علی ")
        val r = runner(f)
        r.run(VoiceCommand.SEND)
        f.session = 2 // chat B
        r.checkSendOffer()
        assertFalse("editor switch: the chip goes", r.sendOffered)
        r.confirmSend()
        assertEquals(0, f.sent)

        f.session = 1
        r.run(VoiceCommand.SEND)
        f.text = "سلام علی جان "
        r.confirmSend()
        assertEquals("draft changed: nothing sent", 0, f.sent)
        assertFalse(r.sendOffered)
        assertTrue(r.note!!.isNotEmpty())

        r.run(VoiceCommand.SEND)
        r.fieldChanged() // keyboard hidden, focus moved, service destroyed
        assertFalse(r.sendOffered)
        r.confirmSend()
        assertEquals(0, f.sent)
    }

    @Test
    fun `an editor that refuses send gets a short message`() {
        val f = Field("سلام ").apply { refuseSend = true }
        val r = runner(f)
        r.run(VoiceCommand.SEND)
        r.confirmSend()
        assertEquals(tr("پیام فرستاده نشد", "The message was not sent"), r.note)
    }

    @Test
    fun `send in a field with no send action says so and sends nothing`() {
        val f = Field("سلام ", sendAction = false)
        val r = runner(f)
        r.run(VoiceCommand.SEND)
        assertTrue("the note says why", r.note!!.isNotEmpty())
        elapse()
        assertEquals(0, f.sent)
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
    fun `undo of a delete never writes into another field`() {
        val f = Field("سلام. فردا میام ")
        val r = runner(f)
        r.run(VoiceCommand.DELETE_SENTENCE)
        assertEquals("سلام. ", f.text)
        f.session = 2
        r.undo()
        assertEquals("another editor: nothing written", "سلام. ", f.text)
        r.fieldChanged()
        f.session = 1
        r.undo()
        assertEquals("cleared on field change", "سلام. ", f.text)
    }

    @Test
    fun `undo of a delete does nothing after the cursor moved or text was typed`() {
        val f = Field("سلام. فردا میام ")
        val r = runner(f)
        r.run(VoiceCommand.DELETE_SENTENCE)
        f.text = "سلام. "; f.selStart = 2; f.selEnd = 2 // cursor moved
        r.undo()
        assertEquals("سلام. ", f.text)

        val g = Field("اول. دوم ")
        val s = runner(g)
        s.run(VoiceCommand.DELETE_SENTENCE)
        g.text = "اول. تازه"
        g.text = "اول. " // typed, then deleted back to the same text: the cursor is the same, the text after too
        s.undo()
        assertEquals("same place and text: the delete comes back", "اول. دوم ", g.text)

        val h = Field("اول. دوم ")
        val t = runner(h)
        t.run(VoiceCommand.DELETE_SENTENCE)
        h.text = "اول. x"
        h.selStart = 5; h.selEnd = 5 // cursor back where it was, but text after it now
        t.undo()
        assertEquals("text after the cursor changed: nothing", "اول. x", h.text)
    }

    // Review 1, finding 4 (26 Nov; decision 5): with a selection a command does nothing, so the selection stays.
    @Test
    fun `a command with selected text does nothing and keeps the selection`() {
        for (command in listOf(VoiceCommand.NEW_LINE, VoiceCommand.PERIOD, VoiceCommand.DELETE_SENTENCE)) {
            val f = Field("سلام دنیا")
            f.selStart = 5; f.selEnd = 9
            val r = runner(f)
            r.run(command)
            assertEquals(command.name, "سلام دنیا", f.text)
            assertEquals(5 to 9, f.selection())
            assertTrue(r.note!!.isNotEmpty())
        }
    }
}
