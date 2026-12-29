package app.getmirza.keyboard.full

import android.content.Context
import com.anysoftkeyboard.prefs.DirectBootAwareSharedPreferences

/**
 * English loanwords in Latin letters (owner, 29 Dec 2026): the phone's Persian model writes «deadline» as «ددلاین».
 * With the setting on, a whole plain Persian word of the list is written as the English word. Only the offline
 * model's text goes through this (the server's text is cleaned elsewhere); typed text never does.
 *
 * The list is assets/latin_words_v1.tsv («spelling<TAB>english»): spellings the offline model really wrote, English
 * words of five letters or more that are rare in Persian text. Rules as in [PersianTidy]: only a plain word (Persian
 * letters and half-spaces, sentence marks after it) outside quotes is looked at; anything with a Latin letter, a
 * digit, an address or a quote stays as said. The setting is off until the person switches it on.
 */
object MirzaLatinWords {
    const val ASSET = "latin_words_v1.tsv"
    const val PREF = "mirza_latin_words"
    const val EVENT_SETTING = "keyboard_latin_words_setting"
    const val EVENT_USED = "keyboard_latin_words_used"

    private const val ZWNJ = '‌'
    private const val MARKS = ".،؛؟!:,;?"

    data class Result(val text: String, val count: Int)

    fun isOn(context: Context) = DirectBootAwareSharedPreferences.create(context).getBoolean(PREF, false)
    fun set(context: Context, on: Boolean) = DirectBootAwareSharedPreferences.create(context).edit().putBoolean(PREF, on).apply()

    @Volatile private var loaded: Map<String, String>? = null

    /** The list from the app's assets, read once. An unreadable asset gives an empty list: nothing is changed. */
    fun words(context: Context): Map<String, String> = loaded ?: synchronized(this) {
        loaded ?: runCatching { context.applicationContext.assets.open(ASSET).bufferedReader().use { parse(it.readText()) } }
            .getOrDefault(emptyMap()).also { loaded = it }
    }

    fun parse(text: String): Map<String, String> = text.lineSequence().mapNotNull { line ->
        val parts = line.split('\t')
        if (parts.size == 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) key(parts[0]) to parts[1].trim().lowercase() else null
    }.toMap()

    /** The lookup form: Arabic «ي» «ك» as Persian «ی» «ک», half-spaces out. */
    private fun key(word: String) = word.replace('ي', 'ی').replace('ك', 'ک').replace(ZWNJ.toString(), "")

    fun convert(text: String, list: Map<String, String>): Result {
        if (list.isEmpty() || text.isEmpty()) return Result(text, 0)
        val literal = PersianTidy.quoted(text)
        val out = StringBuilder()
        var count = 0
        var i = 0
        while (i < text.length) {
            if (text[i].isWhitespace()) { out.append(text[i]); i++; continue }
            var end = i
            while (end < text.length && !text[end].isWhitespace()) end++
            var e = end
            while (e > i && text[e - 1] in MARKS) e--
            val word = text.substring(i, e)
            val quoted = (i until end).any { literal[it] }
            val plain = !quoted && word.isNotEmpty() && word.all { (it in '؀'..'ۿ' && Character.isLetter(it)) || it == ZWNJ }
            val english = if (plain) list[key(word)] else null
            if (english != null) { out.append(english).append(text, e, end); count++ } else out.append(text, i, end)
            i = end
        }
        return Result(if (count == 0) text else out.toString(), count)
    }
}
