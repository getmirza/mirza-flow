package app.getmirza.qalam

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DatesTest {
    @Test
    fun `known days convert to the right Jalali date`() {
        assertEquals(JalaliDate(1405, 8, 9), Dates.toJalali(2026, 10, 31))
        assertEquals(JalaliDate(1404, 1, 1), Dates.toJalali(2025, 3, 21)) // Nowruz 1404
        assertEquals(JalaliDate(1403, 1, 1), Dates.toJalali(2024, 3, 20)) // Nowruz 1403 (after a leap year)
        assertEquals(JalaliDate(1403, 12, 30), Dates.toJalali(2025, 3, 20)) // the 30th of Esfand in a leap year
        assertEquals(JalaliDate(1357, 11, 22), Dates.toJalali(1979, 2, 11))
        assertEquals(JalaliDate(1405, 6, 31), Dates.toJalali(2026, 9, 22)) // last day of the first half
        assertEquals(JalaliDate(1405, 7, 1), Dates.toJalali(2026, 9, 23))
    }

    @Test
    fun `the calendar follows the phone's language and region unless chosen`() {
        assertTrue(Dates.usesJalali(CalendarMode.AUTO, Locale("fa", "IR")))
        assertTrue(Dates.usesJalali(CalendarMode.AUTO, Locale("fa")))
        assertTrue(Dates.usesJalali(CalendarMode.AUTO, Locale("en", "IR")))
        assertTrue(Dates.usesJalali(CalendarMode.AUTO, Locale("ps", "AF")))
        assertFalse(Dates.usesJalali(CalendarMode.AUTO, Locale("en", "US")))
        assertFalse(Dates.usesJalali(CalendarMode.AUTO, Locale("de", "DE")))
        assertTrue(Dates.usesJalali(CalendarMode.JALALI, Locale("en", "US")))
        assertFalse(Dates.usesJalali(CalendarMode.GREGORIAN, Locale("fa", "IR")))
    }

    @Test
    fun `digits become Persian`() {
        assertEquals("۱۲:۰۵ و ۳٫۵", Dates.persianDigits("12:05 و ۳٫5"))
        assertEquals("۴۲", Dates.persianDigits("٤٢"))
    }

    @Test
    fun `durations read naturally`() {
        assertEquals("", Dates.duration(0))
        assertEquals("۲۰ ثانیه", Dates.duration(20_000))
        assertEquals("۴۸ دقیقه", Dates.duration(48 * 60_000L))
        assertEquals("۱ ساعت", Dates.duration(3_600_000))
        assertEquals("۱ ساعت و ۵ دقیقه", Dates.duration(65 * 60_000L))
    }

    @Test
    fun `the timer stays in Latin digits whatever the phone's language`() {
        val before = Locale.getDefault()
        Locale.setDefault(Locale("fa", "IR"))
        try {
            assertEquals("04:05", Dates.clock(245_000))
            assertEquals("1:04:05", Dates.clock(3_845_000))
        } finally {
            Locale.setDefault(before)
        }
    }

    @Test
    fun `a full date always carries the year`() {
        assertEquals("۹ آبان ۱۴۰۵", Dates.fullDate(java.time.LocalDate.of(2026, 10, 31), jalali = true))
        assertEquals("۳۱ اکتبر ۲۰۲۶", Dates.fullDate(java.time.LocalDate.of(2026, 10, 31), jalali = false))
    }
}
