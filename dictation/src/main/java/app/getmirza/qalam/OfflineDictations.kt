package app.getmirza.qalam

import android.content.Context
import java.time.Instant
import java.time.temporal.ChronoUnit
import org.json.JSONArray
import org.json.JSONObject

/**
 * Dictations decoded on the phone (owner, 4 Dec: «سابقه‌ی دیکته» lists them too). They never reach the server, so
 * they are kept here, in the app's private storage only, with their time: at most [MAX], the newest kept. Never
 * uploaded. The same privacy gate as Recent Dictations decides what comes in ([VoicePanel.keepInRecent]).
 */
object OfflineDictations {
    const val MAX = 500
    private const val PREFS = "mirza_offline_dictations"
    private const val KEY = "items"
    private const val UID_PREFIX = "offline:"

    /** One dictation: the [text] written, the model's own words [raw] when the rules changed them, and its time [at]. */
    data class Item(val text: String, val raw: String?, val at: Long)

    /** [list] with [item] first; blank text is ignored, a [raw] equal to the text is dropped. */
    fun push(list: List<Item>, item: Item, max: Int = MAX): List<Item> {
        val clean = item.text.trim()
        if (clean.isEmpty()) return list
        val raw = item.raw?.trim()?.takeIf { it.isNotEmpty() && it != clean }
        return (listOf(Item(clean, raw, item.at)) + list).take(max)
    }

    fun encode(list: List<Item>): String =
        JSONArray(list.map { JSONObject().put("text", it.text).put("at", it.at).apply { if (it.raw != null) put("raw", it.raw) } }).toString()

    fun decode(saved: String): List<Item> = runCatching {
        val array = JSONArray(saved)
        (0 until array.length()).map { i -> array.getJSONObject(i).let { Item(it.getString("text"), it.optString("raw").ifEmpty { null }, it.getLong("at")) } }
    }.getOrDefault(emptyList())

    /** A history row, its time written as the server writes its own ([formatTimestamp]). */
    fun asHistory(item: Item) = DictationItem(
        uid = "$UID_PREFIX${item.at}",
        text = item.text,
        rawText = item.raw.orEmpty(),
        createdAt = Instant.ofEpochMilli(item.at).truncatedTo(ChronoUnit.SECONDS).toString(),
        type = "offline",
    )

    fun isOffline(item: DictationItem) = item.uid.startsWith(UID_PREFIX)

    /** The history's search: the written text or the raw words hold [query]; a blank query finds all. */
    fun matches(item: Item, query: String): Boolean {
        val q = query.trim()
        return q.isEmpty() || item.text.contains(q, ignoreCase = true) || item.raw?.contains(q, ignoreCase = true) == true
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun list(context: Context): List<Item> = prefs(context).getString(KEY, null)?.let(::decode).orEmpty()

    /** The history rows matching [query], newest first. */
    fun history(context: Context, query: String): List<DictationItem> = list(context).filter { matches(it, query) }.map(::asHistory)

    @Synchronized
    fun add(context: Context, text: String, raw: String? = null, at: Long = System.currentTimeMillis()) {
        prefs(context).edit().putString(KEY, encode(push(list(context), Item(text, raw, at)))).apply()
    }

    /** The person signed out of the account by their own tap: the phone's dictations go too. */
    fun clear(context: Context) {
        prefs(context).edit().remove(KEY).apply()
    }
}
