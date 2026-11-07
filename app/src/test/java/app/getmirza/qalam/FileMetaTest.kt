package app.getmirza.qalam

import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Test

class FileMetaTest {
    private val zone = ZoneId.of("Asia/Tehran")

    /** 2026-10-31 12:00 Tehran (۹ آبان ۱۴۰۵): the clock every test below uses. */
    private val noon = ZonedDateTime.of(2026, 10, 31, 12, 0, 0, 0, zone)

    private fun sec(year: Int, month: Int, day: Int, hour: Int, minute: Int) = ZonedDateTime.of(year, month, day, hour, minute, 0, 0, zone).toEpochSecond()

    @Test
    fun `a title that is already a date does not need the time said again`() {
        org.junit.Assert.assertTrue(FileMeta.titleShowsDate("ضبط 2026-10-31 15.10.ogg"))
        org.junit.Assert.assertTrue(FileMeta.titleShowsDate("IMG_4471.m4a"))
        org.junit.Assert.assertFalse(FileMeta.titleShowsDate("جلسهٔ بودجه سه‌ماههٔ دوم.ogg"))
    }

    @Test
    fun `a file from today says today and the time, in Persian digits`() {
        assertEquals("امروز ۱۰:۲۰", FileMeta.whenLabel(sec(2026, 10, 31, 10, 20), jalali = true, now = noon))
    }

    @Test
    fun `a file from yesterday says yesterday and the time`() {
        assertEquals("دیروز ۲۳:۰۵", FileMeta.whenLabel(sec(2026, 10, 30, 23, 5), jalali = true, now = noon))
    }

    @Test
    fun `an older file shows its Jalali day and month`() {
        assertEquals("۷ آبان، ۰۸:۰۰", FileMeta.whenLabel(sec(2026, 10, 29, 8, 0), jalali = true, now = noon))
    }

    @Test
    fun `outside Iran an older file shows the Gregorian date`() {
        assertEquals("۲۹ اکتبر، ۰۸:۰۰", FileMeta.whenLabel(sec(2026, 10, 29, 8, 0), jalali = false, now = noon))
    }

    @Test
    fun `yesterday works across a month change`() {
        val firstOfNovember = ZonedDateTime.of(2026, 11, 1, 9, 0, 0, 0, zone)
        assertEquals("دیروز ۱۸:۳۰", FileMeta.whenLabel(sec(2026, 10, 31, 18, 30), jalali = true, now = firstOfNovember))
    }

    @Test
    fun `an automatic recording name is shown as a readable date`() {
        val today = LocalDate.of(2026, 10, 31)
        assertEquals("ضبط ۹ آبان، ۱۵:۱۰", FileMeta.title("ضبط 2026-10-31 15.10.ogg", jalali = true, today = today))
        assertEquals("ضبط ۹ آبان، ۱۵:۱۰ (۲)", FileMeta.title("ضبط 2026-10-31 15.10 (2).ogg", jalali = true, today = today))
        assertEquals("ضبط ۲۰ آبان ۱۴۰۴، ۰۹:۰۰", FileMeta.title("ضبط 2025-11-11 09.00.m4a", jalali = true, today = today))
        assertEquals("ضبط ۳۱ اکتبر، ۱۵:۱۰", FileMeta.title("ضبط 2026-10-31 15.10.ogg", jalali = false, today = today))
    }

    @Test
    fun `a recording's own name tells when it was made, whatever changed the file later`() {
        assertEquals(sec(2026, 10, 25, 12, 23), FileMeta.madeSec("ضبط 2026-10-25 12.23.ogg", fallback = 99, zone = zone))
        assertEquals(99L, FileMeta.madeSec("جلسهٔ بودجه.ogg", fallback = 99, zone = zone))
    }

    @Test
    fun `a name the user gave is shown as it is, without the extension`() {
        assertEquals("جلسهٔ بودجه", FileMeta.title("جلسهٔ بودجه.ogg", jalali = true))
        assertEquals("ویس علی", FileMeta.title("ویس علی.m4a", jalali = true))
        assertEquals("note.txt", FileMeta.title("note.txt", jalali = true))
    }
}
