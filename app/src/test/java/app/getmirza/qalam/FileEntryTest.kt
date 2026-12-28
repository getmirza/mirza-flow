package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class FileEntryTest {
    private fun entry(title: String, kind: FileKind = FileKind.RECORDING, text: String = "", whenSec: Long = 0) =
        FileEntry(kind = kind, title = title, whenSec = whenSec, text = text)

    @Test
    fun `an empty query keeps everything and a kind keeps only that kind`() {
        val all = listOf(entry("الف"), entry("ب", FileKind.DICTATION))
        assertEquals(2, FileEntries.filter(all, null, "").size)
        assertEquals(listOf("ب"), FileEntries.filter(all, FileKind.DICTATION, "").map { it.title })
    }

    @Test
    fun `search looks in the title and in the text`() {
        val all = listOf(
            entry("جلسهٔ بودجه", text = "هزینهٔ تبلیغات نصف می‌شود"),
            entry("پیام سارا", text = "فردا ساعت ده"),
        )
        assertEquals(listOf("جلسهٔ بودجه"), FileEntries.filter(all, null, "بودجه").map { it.title })
        assertEquals(listOf("جلسهٔ بودجه"), FileEntries.filter(all, null, "تبلیغات").map { it.title })
        assertEquals(emptyList<String>(), FileEntries.filter(all, null, "قرارداد").map { it.title })
    }

    @Test
    fun `search ignores Arabic letters, half-spaces, digit styles and capitals`() {
        val all = listOf(entry("جلسه", text = "می‌شود ساعت 10 Budget"))
        assertEquals(1, FileEntries.filter(all, null, "میشود").size)   // half-space left out
        assertEquals(1, FileEntries.filter(all, null, "ساعت ۱۰").size) // Persian digits
        assertEquals(1, FileEntries.filter(all, null, "BUDGET").size)
        assertEquals(1, FileEntries.filter(listOf(entry("علي")), null, "علی").size) // Arabic yeh
    }

    @Test
    fun `search and kind work together`() {
        val all = listOf(entry("الف", text = "سلام"), entry("ب", FileKind.DICTATION, text = "سلام"))
        assertEquals(listOf("ب"), FileEntries.filter(all, FileKind.DICTATION, "سلام").map { it.title })
    }

    @Test
    fun `a dictation is titled by the start of what was said`() {
        assertEquals("سلام دنیا", FileEntries.dictationTitle("  سلام دنیا\nخط دوم"))
        assertEquals("دیکته", FileEntries.dictationTitle("   "))
        val long = "این یک جمله بسیار طولانی است که باید در جایی بریده شود تا عنوان کوتاه بماند"
        val title = FileEntries.dictationTitle(long)
        assertEquals(true, title.endsWith("…"))
        assertEquals(true, title.length <= 49)
    }

    @Test
    fun `the account's time format is read, a broken one gives zero`() {
        assertEquals(1_760_000_000L, FileEntries.secondsFromIso("2025-10-09T08:53:20.000Z"))
        assertEquals(0L, FileEntries.secondsFromIso("not a date"))
    }

    @Test
    fun `newest comes first`() {
        val sorted = FileEntries.newestFirst(listOf(entry("old", whenSec = 1), entry("new", whenSec = 9), entry("mid", whenSec = 5)))
        assertEquals(listOf("new", "mid", "old"), sorted.map { it.title })
    }

    // Owner, 9 Azar 1405: "it should be easy to find what came of that test I did last year".
    private val today = LocalDate.of(2026, 11, 30) // 9 Azar 1405
    private fun sec(y: Int, m: Int, d: Int) = LocalDate.of(y, m, d).atStartOfDay().toEpochSecond(ZoneOffset.UTC) + 12 * 3600

    @Test
    fun `every word is found on its own, in any order`() {
        val all = listOf(entry("جلسهٔ بودجه", text = "قرارداد تبلیغات امضا شد"), entry("کلاس", text = "قرارداد"))
        assertEquals(listOf("جلسهٔ بودجه"), FileEntries.filter(all, null, "قرارداد جلسه", today, ZoneOffset.UTC).map { it.title })
        assertEquals(listOf("جلسهٔ بودجه"), FileEntries.filter(all, null, "  تبلیغات   بودجه ", today, ZoneOffset.UTC).map { it.title })
    }

    @Test
    fun `last year's test is found by «پارسال» and by its month and year`() {
        val all = listOf(
            entry("نتیجهٔ آزمایش خون", whenSec = sec(2025, 12, 1)),   // 10 Azar 1404
            entry("آزمایش تازه", whenSec = sec(2026, 11, 20)),        // 29 Aban 1405
        )
        fun find(q: String) = FileEntries.filter(all, null, q, today, ZoneOffset.UTC).map { it.title }
        assertEquals(listOf("نتیجهٔ آزمایش خون"), find("آزمایش پارسال"))
        assertEquals(listOf("آزمایش تازه"), find("آزمایش امسال"))
        assertEquals(listOf("نتیجهٔ آزمایش خون"), find("آزمایش آذر ۱۴۰۴"))
        assertEquals(listOf("آزمایش تازه"), find("آبان"))
        assertEquals(listOf("نتیجهٔ آزمایش خون"), find("دسامبر 2025"))
    }

    @Test
    fun `today and yesterday are found by name, an unknown day by none`() {
        val all = listOf(entry("الف", whenSec = sec(2026, 11, 30)), entry("ب", whenSec = sec(2026, 11, 29)), entry("ج", whenSec = 0))
        assertEquals(listOf("الف"), FileEntries.filter(all, null, "امروز", today, ZoneOffset.UTC).map { it.title })
        assertEquals(listOf("ب"), FileEntries.filter(all, null, "دیروز", today, ZoneOffset.UTC).map { it.title })
        assertEquals(emptyList<String>(), FileEntries.filter(all, null, "۱۴۰۳", today, ZoneOffset.UTC).map { it.title })
    }

    @Test fun `the words around a match are whole and written as in the text`() {
        val text = "شروع. " + "حرف ".repeat(30) + "کتاب‌خانه‌ی مرکزی شهر " + "پایان ".repeat(30)
        val line = FileEntries.around(text, FileEntries.normalize("كتابخانه"))!!
        assertTrue(line, line.contains("کتاب‌خانه‌ی مرکزی شهر"))
        assertTrue(line, line.startsWith("…حرف") && line.endsWith("پایان…"))
        assertEquals("سلام دنیا", FileEntries.around("سلام دنیا", "دنیا"))
        assertEquals(null, FileEntries.around("سلام دنیا", "ماه"))
        // One very long word: cut, never lost.
        assertTrue(FileEntries.around("x".repeat(300) + "abc" + "y".repeat(300), "abc")!!.contains("abc"))
    }

    @Test fun `what the index still has to read is ready, new or made again, newest first`() {
        fun row(id: Int, state: SyncState = SyncState.TEXT_READY, tasks: List<String> = listOf("t$id")) =
            SyncRow("u$id", "r$id", null, serverId = "s$id", kind = "document", title = "", createdMs = id * 1_000L, remoteState = state, taskRefs = tasks)
        val rows = listOf(row(1), row(2), row(3, SyncState.TEXT_PENDING), row(4), row(5, tasks = listOf("t5", "again")))
        val kept = mapOf("s2" to TextIndex.Kept("t2", ""), "s5" to TextIndex.Kept("t5", ""))
        assertEquals(listOf("s5", "s4", "s1"), TextIndexRules.missing(rows, kept).map { it.serverId })
        assertEquals("what failed last time waits for the others", listOf("s4", "s1", "s5"), TextIndexRules.missing(rows, kept, failed = setOf("s5")).map { it.serverId })
    }

    @Test fun `a file nobody named is called by how its text begins`() {
        fun row(title: String) = SyncRow("u", "r", null, serverId = "s", kind = "document", title = title, createdMs = 1_000)
        assertEquals("قرارداد اجاره", TextIndexRules.title(row("قرارداد اجاره"), "متن", jalali = true))
        assertEquals("گزارش ماه", TextIndexRules.title(row(""), TextIndexRules.opening("# گزارش ماه\n"), jalali = true))
        assertEquals("بدون عنوان", TextIndexRules.title(row(""), null, jalali = true))
        assertEquals("---\n12:30".let(TextIndexRules::opening), "")
    }

    @Test fun `months sort by time and are named in the calendar of the user`() {
        val utc = java.time.ZoneId.of("UTC")
        val azar = java.time.LocalDate.of(2026, 12, 1).atStartOfDay(utc).toEpochSecond()
        assertEquals(140509, Dates.monthKey(azar, true, utc))
        assertEquals("آذر ۱۴۰۵", Dates.monthLabel(140509, true))
        assertEquals("دسامبر ۲۰۲۶", Dates.monthLabel(Dates.monthKey(azar, false, utc), false))
        assertEquals(0, Dates.monthKey(0, true, utc))
    }
}
