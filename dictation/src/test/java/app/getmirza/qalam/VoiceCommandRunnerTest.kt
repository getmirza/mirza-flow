package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spec ص۷ and plan V5: each command does its edit at the cursor, and every executed command can be taken back. */
class VoiceCommandRunnerTest {
    private class Field(var text: String, var sendAction: Boolean = true) : CommandField {
        var sent = 0
        override fun before(max: Int) = text.takeLast(max)
        override fun replaceBefore(count: Int, text: String): Boolean {
            this.text = this.text.dropLast(count) + text
            return true
        }
        override fun canSend() = sendAction
        override fun send(): Boolean { sent++; return true }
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

    @Test
    fun `send waits three seconds, and the button in that time stops it`() {
        val f = Field("سلام ")
        val r = runner(f)
        r.run(VoiceCommand.SEND)
        assertEquals(0, f.sent)
        assertTrue(r.undoOpen)
        r.undo()
        elapse()
        assertEquals("cancelled: never sent", 0, f.sent)
        r.run(VoiceCommand.SEND)
        elapse()
        assertEquals(1, f.sent)
        assertFalse(r.undoOpen)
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
}
