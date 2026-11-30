package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Test

/** The bubble logs a dictation after its text was written, and says whether it went into the field or the clipboard. */
class BubbleWriteTest {
    @Test fun `text that went into the field is logged after the write, as field`() {
        val events = mutableListOf<String>()
        val path = writeDictation("سلام", insertIntoField = { events.add("insert"); true }, copyToClipboard = { events.add("copy") }, log = { events.add("log:${it["path"]}") })
        assertEquals("field", path)
        assertEquals(listOf("insert", "log:field"), events)
    }

    @Test fun `text that fell back to the clipboard is logged after the copy, as clipboard, not as a field success`() {
        val events = mutableListOf<String>()
        val path = writeDictation("سلام", insertIntoField = { events.add("insert"); false }, copyToClipboard = { events.add("copy") }, log = { events.add("log:${it["path"]}") })
        assertEquals("clipboard", path)
        assertEquals(listOf("insert", "copy", "log:clipboard"), events)
    }

    @Test fun `the log carries the text length`() {
        var logged: Map<String, Any?> = emptyMap()
        writeDictation("سلام", insertIntoField = { true }, copyToClipboard = {}, log = { logged = it })
        assertEquals(4, logged["text_length"])
    }
}
