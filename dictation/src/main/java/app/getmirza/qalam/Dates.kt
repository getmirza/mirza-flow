package app.getmirza.qalam

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

/** Which calendar dates are written in. AUTO follows the phone: Persian language or Iran/Afghanistan → Jalali. */
enum class CalendarMode { AUTO, JALALI, GREGORIAN }

/** A day in the Jalali (Solar Hijri) calendar. */
data class JalaliDate(val year: Int, val month: Int, val day: Int)

/**
 * Dates and numbers as the user reads them: "امروز ۱۰:۲۰"، "دیروز"، "۸ آبان"، Persian digits.
 * Pure functions (no Android), so the unit tests check them against known days.
 */
object Dates {
    private val JALALI_MONTHS = listOf(
        "فروردین", "اردیبهشت", "خرداد", "تیر", "مرداد", "شهریور", "مهر", "آبان", "آذر", "دی", "بهمن", "اسفند",
    )
    private val GREGORIAN_MONTHS = listOf(
        "ژانویه", "فوریه", "مارس", "آوریل", "مه", "ژوئن", "ژوئیه", "اوت", "سپتامبر", "اکتبر", "نوامبر", "دسامبر",
    )

    /** Gregorian → Jalali. The well-known arithmetic conversion (as in jalaali-js), exact for 1600–3000. */
    fun toJalali(year: Int, month: Int, day: Int): JalaliDate {
        val daysBeforeMonth = intArrayOf(0, 31, 59, 90, 120, 151, 181, 212, 243, 273, 304, 334)
        val y2 = if (month > 2) year + 1 else year
        var days = 355666 + 365 * year + (y2 + 3) / 4 - (y2 + 99) / 100 + (y2 + 399) / 400 + day + daysBeforeMonth[month - 1]
        var jy = -1595 + 33 * (days / 12053)
        days %= 12053
        jy += 4 * (days / 1461)
        days %= 1461
        if (days > 365) {
            jy += (days - 1) / 365
            days = (days - 1) % 365
        }
        return if (days < 186) {
            JalaliDate(jy, 1 + days / 31, 1 + days % 31)
        } else {
            JalaliDate(jy, 7 + (days - 186) / 30, 1 + (days - 186) % 30)
        }
    }

    fun toJalali(date: LocalDate) = toJalali(date.year, date.monthValue, date.dayOfMonth)

    /** Jalali for Persian-speaking phones and for Iran and Afghanistan; everyone else reads Gregorian dates. */
    fun usesJalali(mode: CalendarMode, locale: Locale): Boolean = when (mode) {
        CalendarMode.JALALI -> true
        CalendarMode.GREGORIAN -> false
        CalendarMode.AUTO -> locale.language == "fa" || locale.country == "IR" || locale.country == "AF"
    }

    /** Latin and Arabic digits → Persian digits. */
    fun persianDigits(text: String): String = buildString(text.length) {
        for (ch in text) append(
            when (ch) {
                in '0'..'9' -> '۰' + (ch - '0')
                in '٠'..'٩' -> '۰' + (ch - '٠')
                else -> ch
            },
        )
    }

    /** "۸ آبان" (this year) or "۸ آبان ۱۴۰۴" (another year). */
    fun dayMonth(date: LocalDate, today: LocalDate, jalali: Boolean): String {
        if (jalali) {
            val d = toJalali(date)
            val sameYear = d.year == toJalali(today).year
            return persianDigits("${d.day} ${JALALI_MONTHS[d.month - 1]}" + if (sameYear) "" else " ${d.year}")
        }
        val sameYear = date.year == today.year
        return persianDigits("${date.dayOfMonth} ${GREGORIAN_MONTHS[date.monthValue - 1]}" + if (sameYear) "" else " ${date.year}")
    }

    /** "۹ آبان ۱۴۰۵": always with the year, for a document that is read long after. */
    fun fullDate(date: LocalDate, jalali: Boolean): String = dayMonth(date, date.minusYears(1), jalali)

    /** "۱۰:۲۰" */
    fun time(at: ZonedDateTime): String = persianDigits(String.format(Locale.US, "%02d:%02d", at.hour, at.minute))

    /** "امروز"، "دیروز" or "۸ آبان": the heading above a day's files. */
    fun dayLabel(epochSec: Long, now: ZonedDateTime, jalali: Boolean): String {
        val day = Instant.ofEpochSecond(epochSec).atZone(now.zone).toLocalDate()
        val today = now.toLocalDate()
        return when (day) {
            today -> "امروز"
            today.minusDays(1) -> "دیروز"
            else -> dayMonth(day, today, jalali)
        }
    }

    /** When a file was made, for a list row: "امروز ۱۰:۲۰"، "دیروز ۱۰:۲۰"، "۸ آبان، ۱۰:۲۰". */
    fun whenLabel(epochSec: Long, now: ZonedDateTime, jalali: Boolean): String {
        if (epochSec <= 0) return ""
        val at = Instant.ofEpochSecond(epochSec).atZone(now.zone)
        val day = dayLabel(epochSec, now, jalali)
        val separator = if (day == "امروز" || day == "دیروز") " " else "، "
        return day + separator + time(at)
    }

    /** The name a new recording gets until it has a real title: "ضبط ۸ آبان، ۱۵:۱۰". */
    fun recordingName(at: ZonedDateTime, jalali: Boolean): String =
        "ضبط " + dayMonth(at.toLocalDate(), at.toLocalDate(), jalali) + "، " + time(at)

    /** The name a scanned document gets until its text gives a title: "سند ۱۲ آبان، ۱۵:۱۰" (plan §4.3). */
    fun documentName(at: ZonedDateTime, jalali: Boolean): String =
        "سند " + dayMonth(at.toLocalDate(), at.toLocalDate(), jalali) + "، " + time(at)

    /** "۴۸ دقیقه"، "۱ ساعت و ۵ دقیقه"، "۲۰ ثانیه"; empty for nothing. */
    fun duration(ms: Long): String {
        if (ms <= 0) return ""
        val totalSec = ms / 1000
        val hours = totalSec / 3600
        val minutes = totalSec % 3600 / 60
        val text = when {
            hours > 0 && minutes > 0 -> "$hours ساعت و $minutes دقیقه"
            hours > 0 -> "$hours ساعت"
            minutes > 0 -> "$minutes دقیقه"
            else -> "${maxOf(1, totalSec)} ثانیه"
        }
        return persianDigits(text)
    }

    /** The recording clock, "04:05" or "1:04:05". Left-to-right Latin digits, like every timer. */
    fun clock(ms: Long): String {
        val s = ms / 1000
        return if (s >= 3600) String.format(Locale.US, "%d:%02d:%02d", s / 3600, s % 3600 / 60, s % 60) else String.format(Locale.US, "%02d:%02d", s / 60, s % 60)
    }

    fun now(): ZonedDateTime = ZonedDateTime.now(ZoneId.systemDefault())

    /**
     * The dot between parts of a line ("امروز ۱۰:۲۰ • ۴۸ دقیقه"); a bullet, because a middle dot looks like the Persian
     * zero. The right-to-left marks around it keep two numbers on either side from being read as one
     * left-to-right run, which would swap their order.
     */
    const val SEPARATOR = "‏  •  ‏"
}

private val LRI = String(Character.toChars(0x2066)) // left-to-right isolate
private val PDI = String(Character.toChars(0x2069)) // pop directional isolate

/** Keeps runs of Latin digits, dots and dashes (times, "(1)") in reading order inside Persian text. */
fun isolateDigits(text: String): String =
    Regex("[0-9][0-9 .:()\\-]*[0-9)]|[0-9]").replace(text) { LRI + it.value + PDI }
