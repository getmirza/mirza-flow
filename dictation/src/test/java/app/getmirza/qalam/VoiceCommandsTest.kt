package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spec ص۷: a small fixed list, matched on the phone; under 1 false trigger in 100 normal sentences. */
class VoiceCommandsTest {
    private data class Row(val normal: Boolean, val expected: VoiceCommand?, val text: String)

    private val rows: List<Row> = javaClass.classLoader!!.getResourceAsStream("voice_commands_eval.tsv")!!
        .bufferedReader(Charsets.UTF_8).readLines()
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .map { line ->
            val (kind, expected, text) = line.split('\t')
            Row(kind == "normal", if (expected == "-") null else VoiceCommand.valueOf(expected), text)
        }

    @Test
    fun `the eval set has at least 100 normal sentences with command words and 30 real commands`() {
        val normal = rows.filter { it.normal }
        assertTrue("${normal.size} normal", normal.size >= 100)
        assertTrue("${rows.size - normal.size} commands", rows.count { !it.normal } >= 30)
        val words = listOf("نقطه", "ویرگول", "سوال", "سؤال", "خط", "پاک", "بفرست", "ارسال", "برگرد")
        assertTrue("most normal sentences use a command word", normal.count { r -> words.any { it in r.text } } >= 70)
        assertTrue("at most 10 commands", VoiceCommand.entries.size <= 10)
    }

    @Test
    fun `false triggers stay under 1 in 100 normal sentences and no command is missed`() {
        val normal = rows.filter { it.normal }
        val falseTriggers = normal.filter { VoiceCommands.match(it.text) != null }
        val commands = rows.filter { !it.normal }
        val misses = commands.filter { VoiceCommands.match(it.text) != it.expected }
        println("V5 eval: false triggers ${falseTriggers.size}/${normal.size}, misses ${misses.size}/${commands.size}")
        assertTrue("false triggers: ${falseTriggers.map { it.text }}", falseTriggers.size * 100 < normal.size)
        assertEquals("missed: ${misses.map { it.text }}", 0, misses.size)
    }

    // Owner, 13 Dec 2026: «اینتر بزن» is a new line; «علامت تعجب» writes «!».
    @Test
    fun `enter and exclamation phrases are commands`() {
        assertEquals(VoiceCommand.NEW_LINE, VoiceCommands.match("اینتر بزن"))
        assertEquals(VoiceCommand.NEW_LINE, VoiceCommands.match("اینتر."))
        assertEquals(VoiceCommand.EXCLAIM, VoiceCommands.match("علامت تعجب"))
        assertNull(VoiceCommands.match("اینتر را بزن تا برود"))
    }

    @Test
    fun `a command inside a longer dictation is text`() {
        assertNull(VoiceCommands.match("سلام خوبی خط بعد"))
        assertNull(VoiceCommands.match("عکس رو بفرست"))
        assertNull(VoiceCommands.match("نقطه ".repeat(40)))
    }

    @Test
    fun `arabic letters, vowel marks and half-spaces spell the same command`() {
        assertEquals(VoiceCommand.QUESTION, VoiceCommands.match("علامتِ سؤال"))
        assertEquals(VoiceCommand.COMMA, VoiceCommands.match("ويرگول"))
        assertEquals(VoiceCommand.NEW_LINE, VoiceCommands.match("  خطِ بعد. "))
    }

    // Review 1, finding 2 (26 Nov): only the full stop the recogniser adds by itself is allowed around a command.
    @Test
    fun `quotes, a question mark or other punctuation around a command make it text`() {
        assertNull(VoiceCommands.match("«بفرست»"))
        assertNull(VoiceCommands.match("بفرست؟"))
        assertNull(VoiceCommands.match("  خطِ بعد ؟ "))
        assertNull(VoiceCommands.match("«جمله‌ی آخر را پاك كن.»"))
        assertNull(VoiceCommands.match("\"نقطه\""))
        assertNull(VoiceCommands.match("بفرست!"))
        assertEquals(VoiceCommand.PERIOD, VoiceCommands.match("نقطه."))
        assertEquals(VoiceCommand.NEW_LINE, VoiceCommands.match("خط بعد ."))
    }

    @Test
    fun `a half-space inside a word does not split it`() {
        assertEquals(VoiceCommand.UNDO, VoiceCommands.match("برگرد‌ون"))
        assertNull(VoiceCommands.match("خط‌بعد"))
        assertNull(VoiceCommands.match("علامت‌سوال"))
    }

    // Review 2 (26 Nov, orchestrator): send and delete are not in this release; said alone they are text.
    @Test
    fun `send and delete phrases are text in this release`() {
        for (phrase in listOf("بفرست", "بفرست.", "بفرستش", "ارسال کن", "پاک کن", "پاکش کن", "جملهٔ آخر را پاک کن")) {
            assertNull(phrase, VoiceCommands.match(phrase))
        }
        assertEquals(setOf("PERIOD", "COMMA", "QUESTION", "EXCLAIM", "NEW_LINE", "UNDO"), VoiceCommand.entries.map { it.name }.toSet())
    }

    // Review 3, finding 1 (26 Nov): live text that could still become a command stays in the panel.
    @Test
    fun `every command and every start of one could be a command, a normal sentence could not`() {
        for (phrase in VoiceCommands.PHRASES.values.flatten()) {
            for (n in 1..phrase.length) assertTrue(phrase.take(n), VoiceCommands.couldBe(phrase.take(n)))
            assertTrue(VoiceCommands.couldBe("$phrase."))
            assertTrue(VoiceCommands.couldBe(" $phrase "))
        }
        for (row in rows.filter { !it.normal }) assertTrue(row.text, VoiceCommands.couldBe(row.text))
        for (text in listOf("خط بعدی را بخوان", "نقطهٔ ضعف", "سلام", "برو خونه", "خط بعد؟", "«نقطه»")) assertTrue(text, !VoiceCommands.couldBe(text))
    }
}
