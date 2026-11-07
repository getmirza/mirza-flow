package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Test

class DictationHistoryTest {
    @Test fun parsesBareArray() {
        val items = parseHistory("""[{"uid":"a","text":"سلام","raw_text":"سلام اه","created_at":"2026-10-08T12:34:56Z"}]""")
        assertEquals(listOf(DictationItem("a", "سلام", "سلام اه", "2026-10-08T12:34:56Z", null, null)), items)
    }

    @Test fun parsesWrappedAndSkipsBlank() {
        val items = parseHistory("""{"items":[{"uid":"a","text":" "},{"uid":"b","text":"x"}]}""")
        assertEquals(listOf("b"), items.map { it.uid })
    }

    @Test fun emptyObjectGivesEmptyList() = assertEquals(emptyList<DictationItem>(), parseHistory("{}"))

    @Test fun formatsTimestamp() = assertEquals("2026-10-08 12:34", formatTimestamp("2026-10-08T12:34:56Z"))

    @Test fun statsCountWords() = assertEquals(40 to 1, dictationStats(List(40) { "w" }.joinToString(" ")))
}
