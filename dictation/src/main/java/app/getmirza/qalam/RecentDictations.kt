package app.getmirza.qalam

import android.content.Context
import org.json.JSONArray

/**
 * The last few dictations, kept on the phone only (owner, 16 Nov: the floating button's menu lists them so one can
 * be copied again quickly). Works offline and signed out, unlike the history on the server. Only the text is kept,
 * at most [MAX] items, in the app's private storage.
 */
object RecentDictations {
    const val MAX = 10
    private const val PREFS = "mirza_recent_dictations"
    private const val KEY = "items"

    /** [list] with [text] first; blank text is ignored, and a repeat moves to the top instead of showing twice. */
    fun push(list: List<String>, text: String, max: Int = MAX): List<String> {
        val clean = text.trim()
        if (clean.isEmpty()) return list
        return (listOf(clean) + list.filter { it != clean }).take(max)
    }

    fun list(context: Context): List<String> = runCatching {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) ?: return emptyList()
        val array = JSONArray(raw)
        (0 until array.length()).map { array.getString(it) }
    }.getOrDefault(emptyList())

    fun add(context: Context, text: String) {
        val next = push(list(context), text)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, JSONArray(next).toString()).apply()
    }
}
