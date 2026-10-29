package app.getmirza.qalam

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/** How a file is described in a list. Pure functions, so the unit tests do not need a phone. */
object FileMeta {
    /** The name shown to the user: our files end in ".ogg", the user does not need to see that. */
    fun title(name: String) = name.removeSuffix(".ogg")

    /**
     * When the file was made: "امروز 10:20", "دیروز 10:20", or the date and time for older files.
     * [now] is a parameter so a test can fix the clock.
     */
    fun whenLabel(modifiedSec: Long, now: Calendar = Calendar.getInstance()): String {
        val then = Calendar.getInstance(now.timeZone).apply { timeInMillis = modifiedSec * 1000 }
        val yesterday = (now.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }
        val time = SimpleDateFormat("HH:mm", Locale.US).apply { timeZone = now.timeZone }.format(then.time)
        return when {
            sameDay(then, now) -> "امروز $time"
            sameDay(then, yesterday) -> "دیروز $time"
            else -> SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = now.timeZone }.format(then.time) + " $time"
        }
    }

    private fun sameDay(a: Calendar, b: Calendar) =
        a.get(Calendar.YEAR) == b.get(Calendar.YEAR) && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
}
