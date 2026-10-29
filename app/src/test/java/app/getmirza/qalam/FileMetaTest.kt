package app.getmirza.qalam

import java.util.Calendar
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Test

class FileMetaTest {
    private val zone = TimeZone.getTimeZone("UTC")

    /** 2026-10-29 12:00 UTC: the clock every test below uses. */
    private fun noon() = Calendar.getInstance(zone).apply { clear(); set(2026, Calendar.OCTOBER, 29, 12, 0, 0) }

    private fun sec(year: Int, month: Int, day: Int, hour: Int, minute: Int) =
        Calendar.getInstance(zone).apply { clear(); set(year, month, day, hour, minute, 0) }.timeInMillis / 1000

    @Test
    fun `a file from today says today and the time`() {
        assertEquals("امروز 10:20", FileMeta.whenLabel(sec(2026, Calendar.OCTOBER, 29, 10, 20), noon()))
    }

    @Test
    fun `a file from yesterday says yesterday and the time`() {
        assertEquals("دیروز 23:05", FileMeta.whenLabel(sec(2026, Calendar.OCTOBER, 28, 23, 5), noon()))
    }

    @Test
    fun `an older file shows its date and time`() {
        assertEquals("2026-10-27 08:00 ".trim(), FileMeta.whenLabel(sec(2026, Calendar.OCTOBER, 27, 8, 0), noon()))
    }

    @Test
    fun `yesterday works across a month change`() {
        val firstOfNovember = Calendar.getInstance(zone).apply { clear(); set(2026, Calendar.NOVEMBER, 1, 9, 0, 0) }
        assertEquals("دیروز 18:30", FileMeta.whenLabel(sec(2026, Calendar.OCTOBER, 31, 18, 30), firstOfNovember))
    }

    @Test
    fun `the title hides the extension we add`() {
        assertEquals("جلسهٔ بودجه", FileMeta.title("جلسهٔ بودجه.ogg"))
        assertEquals("note.m4a", FileMeta.title("note.m4a"))
    }
}
