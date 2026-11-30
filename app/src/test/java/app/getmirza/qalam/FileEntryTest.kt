package app.getmirza.qalam

import org.junit.Assert.assertEquals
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
}
