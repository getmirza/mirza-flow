package app.getmirza.qalam

import java.time.LocalDate
import java.time.ZonedDateTime

/** How a file is described in a list. Pure functions, so the unit tests do not need a phone. */
object FileMeta {
    private val AUDIO_EXTENSION = Regex("\\.(ogg|opus|m4a|mp4|aac|wav|mp3)$", RegexOption.IGNORE_CASE)

    /** The name a new recording file gets: "ضبط 2026-10-31 15.10" (+ ".ogg"). Stable, sortable and safe on any disk. */
    private val DEFAULT_NAME = Regex("^ضبط (\\d{4})-(\\d{2})-(\\d{2}) (\\d{2})\\.(\\d{2})( \\(\\d+\\))?$")

    /** The file name without its audio extension. */
    fun baseName(name: String) = name.replace(AUDIO_EXTENSION, "")

    /**
     * True when [title] already says when the file was made (an automatic name, or a made-up one shown as a date).
     * A list row then does not repeat the time under it.
     */
    fun titleShowsDate(name: String): Boolean {
        val base = baseName(name)
        return DEFAULT_NAME.matches(base) || !FileNames.isMeaningful(base)
    }

    /**
     * The name shown to the user. A recording that still has its automatic file name is shown with a readable
     * date in the user's calendar ("ضبط ۹ آبان، ۱۵:۱۰"); any other name is shown as it is, without the extension.
     */
    fun title(
        name: String,
        jalali: Boolean,
        today: LocalDate = LocalDate.now(),
        madeSec: Long? = null,
        zone: java.time.ZoneId = java.time.ZoneId.systemDefault(),
    ): String {
        val base = baseName(name)
        val m = DEFAULT_NAME.matchEntire(base)
        if (m == null) {
            // A made-up name from another app («audio_2026…», «AUD-2026…») is shown as a readable date until the
            // title from its text arrives (§4.3).
            if (madeSec == null || FileNames.isMeaningful(base)) return base
            val at = java.time.Instant.ofEpochSecond(madeSec).atZone(zone)
            return tr("ویس ", "Voice ") + Dates.dayMonth(at.toLocalDate(), today, jalali) + tr("، ", ", ") + Dates.time(at)
        }
        val (y, mo, d, h, mi) = m.destructured
        val date = runCatching { LocalDate.of(y.toInt(), mo.toInt(), d.toInt()) }.getOrNull() ?: return base
        val copy = m.groupValues[6]
        return tr("ضبط ", "Recording ") + Dates.dayMonth(date, today, jalali) + tr("، ", ", ") + Dates.persianDigits("$h:$mi$copy")
    }

    /**
     * When a recording was made, in seconds since 1970. A recording with its automatic name says it in the name
     * (the moment recording started), which no later edit can change; otherwise [fallback] (what Android says).
     */
    fun madeSec(name: String, fallback: Long, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): Long {
        val m = DEFAULT_NAME.matchEntire(baseName(name)) ?: return fallback
        val (y, mo, d, h, mi) = m.destructured
        return runCatching { ZonedDateTime.of(y.toInt(), mo.toInt(), d.toInt(), h.toInt(), mi.toInt(), 0, 0, zone).toEpochSecond() }.getOrDefault(fallback)
    }

    /** When the file was made: "امروز ۱۰:۲۰tr("، ", ", ")دیروز ۱۰:۲۰tr("، ", ", ")۸ آبان، ۱۰:۲۰". */
    fun whenLabel(epochSec: Long, jalali: Boolean, now: ZonedDateTime = Dates.now()) = Dates.whenLabel(epochSec, now, jalali)
}
