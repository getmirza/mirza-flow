package app.getmirza.qalam

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

/** Which calendar dates are written in. AUTO follows the app's language: Persian → Jalali (Prefs.usesJalali). */
enum class CalendarMode { AUTO, JALALI, GREGORIAN }

/** A day in the Jalali (Solar Hijri) calendar. */
data class JalaliDate(val year: Int, val month: Int, val day: Int)

/**
 * Dates and numbers as the user reads them, in the app's language ([AppLanguage]): "امروز ۱۰:۲۰"، "۸ آبان" and
 * Persian digits in Persian; "Today 10:20", "Nov 8" and Latin digits in English.
 * Pure functions (no Android), so the unit tests check them against known days.
 */
object Dates {
    private val JALALI_MONTHS = listOf(
        "فروردین", "اردیبهشت", "خرداد", "تیر", "مرداد", "شهریور", "مهر", "آبان", "آذر", "دی", "بهمن", "اسفند",
    )
    private val GREGORIAN_MONTHS = listOf(
        "ژانویه", "فوریه", "مارس", "آوریل", "مه", "ژوئن", "ژوئیه", "اوت", "سپتامبر", "اکتبر", "نوامبر", "دسامبر",
    )
    private val JALALI_MONTHS_EN = listOf(
        "Farvardin", "Ordibehesht", "Khordad", "Tir", "Mordad", "Shahrivar", "Mehr", "Aban", "Azar", "Dey", "Bahman", "Esfand",
    )
    private val GREGORIAN_MONTHS_EN = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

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

    /** Digits in the app's language: Persian digits in Persian, Latin digits in English. */
    fun persianDigits(text: String): String = if (!AppLanguage.isFa) latinDigits(text) else buildString(text.length) {
        for (ch in text) append(
            when (ch) {
                in '0'..'9' -> '۰' + (ch - '0')
                in '٠'..'٩' -> '۰' + (ch - '٠')
                else -> ch
            },
        )
    }

    /** Persian and Arabic digits → Latin digits. */
    fun latinDigits(text: String): String = buildString(text.length) {
        for (ch in text) append(
            when (ch) {
                in '۰'..'۹' -> '0' + (ch - '۰')
                in '٠'..'٩' -> '0' + (ch - '٠')
                else -> ch
            },
        )
    }

    /** "۸ آبان" (this year) or "۸ آبان ۱۴۰۴" (another year). */
    fun dayMonth(date: LocalDate, today: LocalDate, jalali: Boolean): String {
        if (!AppLanguage.isFa) {
            // "Aban 8" or "Nov 8, 2025".
            val (day, month, year, thisYear) = if (jalali) toJalali(date).let { d -> listOf(d.day, d.month, d.year, toJalali(today).year) } else listOf(date.dayOfMonth, date.monthValue, date.year, today.year)
            val name = (if (jalali) JALALI_MONTHS_EN else GREGORIAN_MONTHS_EN)[month - 1]
            return "$name $day" + if (year == thisYear) "" else ", $year"
        }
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

    /** The month a file was made in, as one number that sorts by time (140509); 0 for an unknown day. */
    fun monthKey(epochSec: Long, jalali: Boolean, zone: ZoneId = ZoneId.systemDefault()): Int {
        if (epochSec <= 0) return 0
        val day = Instant.ofEpochSecond(epochSec).atZone(zone).toLocalDate()
        return if (jalali) toJalali(day).let { it.year * 100 + it.month } else day.year * 100 + day.monthValue
    }

    /** "آذر ۱۴۰۵" for a [monthKey]. */
    fun monthLabel(key: Int, jalali: Boolean): String {
        val names = if (AppLanguage.isFa) (if (jalali) JALALI_MONTHS else GREGORIAN_MONTHS) else if (jalali) JALALI_MONTHS_EN else GREGORIAN_MONTHS_EN
        return persianDigits("${names[key % 100 - 1]} ${key / 100}")
    }

    /** "۱۰:۲۰" */
    fun time(at: ZonedDateTime): String = persianDigits(String.format(Locale.US, "%02d:%02d", at.hour, at.minute))

    /** "امروز"، "دیروز" or "۸ آبان": the heading above a day's files. */
    fun dayLabel(epochSec: Long, now: ZonedDateTime, jalali: Boolean): String {
        val day = Instant.ofEpochSecond(epochSec).atZone(now.zone).toLocalDate()
        val today = now.toLocalDate()
        return when (day) {
            today -> tr("امروز", "Today")
            today.minusDays(1) -> tr("دیروز", "Yesterday")
            else -> dayMonth(day, today, jalali)
        }
    }

    /** When a file was made, for a list row: "امروز ۱۰:۲۰"، "دیروز ۱۰:۲۰"، "۸ آبان، ۱۰:۲۰". */
    fun whenLabel(epochSec: Long, now: ZonedDateTime, jalali: Boolean): String {
        if (epochSec <= 0) return ""
        val at = Instant.ofEpochSecond(epochSec).atZone(now.zone)
        val day = dayLabel(epochSec, now, jalali)
        val separator = if (day == tr("امروز", "Today") || day == tr("دیروز", "Yesterday")) " " else tr("، ", ", ")
        return day + separator + time(at)
    }

    /** The name a new recording gets until it has a real title: "ضبط ۸ آبان، ۱۵:۱۰". */
    fun recordingName(at: ZonedDateTime, jalali: Boolean): String =
        tr("ضبط ", "Recording ") + dayMonth(at.toLocalDate(), at.toLocalDate(), jalali) + tr("، ", ", ") + time(at)

    /** The name a scanned document gets until its text gives a title: "سند ۱۲ آبان، ۱۵:۱۰" (plan §4.3). */
    fun documentName(at: ZonedDateTime, jalali: Boolean): String =
        tr("سند ", "Document ") + dayMonth(at.toLocalDate(), at.toLocalDate(), jalali) + tr("، ", ", ") + time(at)

    /** "۴۸ دقیقه"، "۱ ساعت و ۵ دقیقه"، "۲۰ ثانیه"; empty for nothing. */
    fun duration(ms: Long): String {
        if (ms <= 0) return ""
        val totalSec = ms / 1000
        val hours = totalSec / 3600
        val minutes = totalSec % 3600 / 60
        val text = when {
            hours > 0 && minutes > 0 -> tr("$hours ساعت و $minutes دقیقه", "$hours h $minutes min")
            hours > 0 -> tr("$hours ساعت", "$hours h")
            minutes > 0 -> tr("$minutes دقیقه", "$minutes min")
            else -> tr("${maxOf(1, totalSec)} ثانیه", "${maxOf(1, totalSec)} s")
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
     * The words a search finds a day by: its Jalali and Gregorian month and year (in Persian and English), and
     * «امروز», «دیروز», «امسال», «پارسال» when they fit [today]. Empty for an unknown day (0).
     */
    fun searchWords(epochSec: Long, today: LocalDate, zone: ZoneId): String {
        if (epochSec <= 0) return ""
        val day = Instant.ofEpochSecond(epochSec).atZone(zone).toLocalDate()
        val j = toJalali(day)
        val thisYear = toJalali(today).year
        val words = mutableListOf(
            JALALI_MONTHS[j.month - 1], JALALI_MONTHS_EN[j.month - 1], j.year.toString(),
            GREGORIAN_MONTHS[day.monthValue - 1], GREGORIAN_MONTHS_EN[day.monthValue - 1], day.year.toString(),
        )
        if (day == today) words += listOf("امروز", "today")
        if (day == today.minusDays(1)) words += listOf("دیروز", "yesterday")
        if (j.year == thisYear) words += "امسال"
        if (j.year == thisYear - 1) words += "پارسال"
        return words.joinToString(" ")
    }

    /**
     * The dot between parts of a line ("امروز ۱۰:۲۰ • ۴۸ دقیقه"); a bullet, because a middle dot looks like the Persian
     * zero. The right-to-left marks around it keep two numbers on either side from being read as one
     * left-to-right run, which would swap their order.
     */
    val SEPARATOR: String get() = if (AppLanguage.isFa) "‏  •  ‏" else "  •  "
}

private val LRI = String(Character.toChars(0x2066)) // left-to-right isolate
private val PDI = String(Character.toChars(0x2069)) // pop directional isolate

/** Keeps runs of Latin digits, dots and dashes (times, "(1)") in reading order inside Persian text. */
fun isolateDigits(text: String): String =
    Regex("[0-9][0-9 .:()\\-]*[0-9)]|[0-9]").replace(text) { LRI + it.value + PDI }
