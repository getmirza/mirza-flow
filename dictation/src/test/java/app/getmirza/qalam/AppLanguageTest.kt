package app.getmirza.qalam

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

/** The app speaks Persian or English (plan step 10ب): from the phone at first, or as chosen in Settings. */
class AppLanguageTest {
    @After
    fun back() {
        AppLanguage.current = Lang.FA
    }

    @Test
    fun `like the phone means Persian on a Persian phone and English on any other`() {
        assertEquals(Lang.FA, AppLanguage.resolve(LanguageMode.SYSTEM, Locale.forLanguageTag("fa-IR")))
        assertEquals(Lang.EN, AppLanguage.resolve(LanguageMode.SYSTEM, Locale.forLanguageTag("en-US")))
        assertEquals(Lang.EN, AppLanguage.resolve(LanguageMode.SYSTEM, Locale.forLanguageTag("de-DE")))
        assertEquals(Lang.FA, AppLanguage.resolve(LanguageMode.FA, Locale.forLanguageTag("en-US")))
        assertEquals(Lang.EN, AppLanguage.resolve(LanguageMode.EN, Locale.forLanguageTag("fa-IR")))
    }

    @Test
    fun `someone who used the app before stays in Persian, a new install follows the phone`() {
        assertEquals(LanguageMode.FA, AppLanguage.firstLanguage(usedBefore = true))
        assertEquals(LanguageMode.SYSTEM, AppLanguage.firstLanguage(usedBefore = false))
    }

    @Test
    fun `a text pair gives the app's language`() {
        assertEquals("سلام", tr("سلام", "Hello"))
        AppLanguage.current = Lang.EN
        assertEquals("Hello", tr("سلام", "Hello"))
    }

    @Test
    fun `in English dates read in English with Latin digits`() {
        AppLanguage.current = Lang.EN
        val now = ZonedDateTime.of(2026, 11, 8, 15, 10, 0, 0, ZoneId.of("UTC"))
        assertEquals("Today 15:10", Dates.whenLabel(now.toEpochSecond(), now, jalali = false))
        assertEquals("Yesterday", Dates.dayLabel(now.minusDays(1).toEpochSecond(), now, jalali = false))
        assertEquals("Nov 8", Dates.dayMonth(LocalDate.of(2026, 11, 8), LocalDate.of(2026, 11, 9), jalali = false))
        assertEquals("Nov 8, 2025", Dates.dayMonth(LocalDate.of(2025, 11, 8), LocalDate.of(2026, 11, 9), jalali = false))
        assertEquals("Aban 17", Dates.dayMonth(LocalDate.of(2026, 11, 8), LocalDate.of(2026, 11, 9), jalali = true))
        assertEquals("1 h 5 min", Dates.duration(65 * 60_000L))
        assertEquals("12", Dates.persianDigits("۱۲"))
        assertEquals("Recording Nov 8, 15:10", Dates.recordingName(now, jalali = false))
    }

    @Test
    fun `in Persian nothing changed`() {
        val now = ZonedDateTime.of(2026, 11, 8, 15, 10, 0, 0, ZoneId.of("UTC"))
        assertEquals("امروز ۱۵:۱۰", Dates.whenLabel(now.toEpochSecond(), now, jalali = true))
        assertEquals("۱ ساعت و ۵ دقیقه", Dates.duration(65 * 60_000L))
    }

    @Test
    fun `in English errors are English and the server's Persian is not shown`() {
        AppLanguage.current = Lang.EN
        assertEquals(UserErrors.NO_INTERNET, UserErrors.text(java.net.UnknownHostException("x")))
        assertEquals("No internet connection; try again once you are connected.", UserErrors.NO_INTERNET)
        assertNull(UserErrors.serverText("فایل خیلی بزرگ است"))
    }
}
