package app.getmirza.qalam

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * The last few dictations, kept on the phone only (owner, 16 Nov: the floating button's menu lists them so one can
 * be copied again quickly). Works offline and signed out, unlike the history on the server. Only the text is kept,
 * at most [MAX] dictations, in the app's private storage.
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

    /**
     * True for a field whose text must not be kept: a password or PIN, or a field that asks keyboards not to learn
     * from it (incognito tabs, OTP boxes). Dictations into it are typed but never listed (review, 17 Nov).
     */
    fun isPrivateField(inputType: Int, imeOptions: Int): Boolean {
        val variation = inputType and android.text.InputType.TYPE_MASK_VARIATION
        val cls = inputType and android.text.InputType.TYPE_MASK_CLASS
        val password = when (cls) {
            android.text.InputType.TYPE_CLASS_TEXT -> variation == android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                variation == android.text.InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
            android.text.InputType.TYPE_CLASS_NUMBER -> variation == android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
            else -> false
        }
        return password || imeOptions and android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0
    }

    /** One dictation: the [text] that was written, and its [raw] words as heard when a rewrite changed them. */
    data class Item(val text: String, val raw: String? = null)

    /**
     * [list] with the dictation [text] first, its [raw] words in the same item (P0 review 1, 27 Nov 2026: listed apart,
     * the raw copies pushed each other out after five dictations). The raw words listed alone before the rewrite came
     * ([text] only) become part of this item; a repeat moves to the top and keeps the raw words it had. [instead]: the
     * same dictation as the phone wrote it at first; this text takes its place.
     */
    fun pushItem(list: List<Item>, text: String, raw: String? = null, max: Int = MAX, instead: String? = null): List<Item> {
        val clean = text.trim()
        if (clean.isEmpty()) return list
        val heard = raw?.trim()?.takeIf { it.isNotEmpty() && it != clean }
        val item = Item(clean, heard ?: list.firstOrNull { it.text == clean }?.raw)
        // Only the newest item can be this dictation: an older one may have the same words.
        val others = if (instead != null && list.firstOrNull()?.text == instead.trim()) list.drop(1) else list
        return (listOf(item) + others.filter { it.text != clean && !(it.raw == null && it.text == heard) }).take(max)
    }

    /** What the lists show: each dictation's written text, then its raw words. */
    fun texts(items: List<Item>): List<String> = items.flatMap { listOfNotNull(it.text, it.raw) }

    private fun items(context: Context): List<Item> = runCatching {
        val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) ?: return emptyList()
        val array = JSONArray(saved)
        (0 until array.length()).map { i ->
            // An item saved before 27 Nov 2026 is the text alone.
            array.optJSONObject(i)?.let { Item(it.getString("text"), it.optString("raw").ifEmpty { null }) } ?: Item(array.getString(i))
        }
    }.getOrDefault(emptyList())

    fun list(context: Context): List<String> = texts(items(context))

    fun add(context: Context, text: String, raw: String? = null, instead: String? = null) {
        val next = JSONArray(pushItem(items(context), text, raw, instead = instead).map { if (it.raw == null) it.text else JSONObject().put("text", it.text).put("raw", it.raw) })
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, next.toString()).apply()
    }
}
