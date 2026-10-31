package app.getmirza.qalam

import android.content.Context

/**
 * Who chose each file's title: the user, or the app (plan §4.3). A title the user chose is never changed by
 * the app again. A title the app chose may be replaced by a better one later (for example the model's title
 * after the quick one made on the phone).
 *
 * Nothing stored means "nobody chose it yet": the file name decides ([FileNames.isMeaningful]).
 */
class TitleSources(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("title_source", Context.MODE_PRIVATE)

    /** The user typed this title, or put an old one back with «بازگردانی». */
    fun markUser(id: Long) = prefs.edit().putString(id.toString(), USER).apply()

    /** The app put this title on the file. */
    fun markAuto(id: Long) = prefs.edit().putString(id.toString(), AUTO).apply()

    fun forget(id: Long) = prefs.edit().remove(id.toString()).apply()

    /** May the app put a title from the content on this file, whose name is now [name]? */
    fun mayRetitle(id: Long, name: String): Boolean = when (prefs.getString(id.toString(), null)) {
        USER -> false
        AUTO -> true
        else -> !FileNames.isMeaningful(name)
    }

    private companion object {
        const val USER = "user"
        const val AUTO = "auto"
    }
}
