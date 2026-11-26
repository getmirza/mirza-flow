package app.getmirza.keyboard.full

import android.content.Context

/**
 * Spec پ۱۳ «زبان را اشتباه گرفتم»: a word typed with the wrong language's letters, offered in the bar in the language
 * meant, by key position: «sghl» on the English keys → «سلام»; «اقممج» on the Persian keys → «hello». Only an offer
 * beside the typed word; Space never writes it (the keyboard service puts it with the saved-text offers, spec پ۱۲).
 *
 * The table (assets/wrong_language.tsv, scripts/wronglang.py) holds only typed keys that are no word, and the start of
 * no common word, of their own language. A lookup is one hash read of the typed word: constant time per update.
 */
object MirzaWrongLanguage {
    const val ASSET = "wrong_language.tsv"
    const val MIN_LENGTH = 3
    const val MAX_LENGTH = 12

    /** The rows of Mirza's English and Persian letters, key by key from the left (MirzaWrongLanguageTest checks them). */
    val ENGLISH_ROWS = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
    val PERSIAN_ROWS = listOf("صثقفعهخحجچ", "شسیبلاتنمپ", "طزردوکگ")

    @Volatile private var table: Map<String, String> = emptyMap()
    @Volatile private var loading = false

    /** Reads the table off the main thread, once per process. */
    fun install(context: Context) {
        if (table.isNotEmpty() || loading) return
        loading = true
        val app = context.applicationContext
        Thread({
            runCatching { app.assets.open(ASSET).bufferedReader().use { parse(it.readText()) } }.onSuccess { table = it }
            loading = false
        }, "mirza-wronglang").start()
    }

    fun parse(text: String): Map<String, String> {
        val map = HashMap<String, String>(text.length / 16)
        for (line in text.lineSequence()) {
            val tab = line.indexOf('\t')
            if (tab > 0 && tab < line.length - 1) map[line.substring(0, tab)] = line.substring(tab + 1)
        }
        return map
    }

    /** Tests give their own table. */
    fun setTableForTests(map: Map<String, String>) { table = map }

    /**
     * The word meant by [typed], or null. A capital first letter (the start of a sentence) is read as small; a word
     * with any other capital, a digit or a mark is not looked up.
     */
    fun offer(typed: CharSequence): String? {
        if (typed.length < MIN_LENGTH || typed.length > MAX_LENGTH) return null
        val t = table
        if (t.isEmpty()) return null
        val first = typed[0]
        val key = if (first in 'A'..'Z') first.lowercaseChar() + typed.substring(1) else typed.toString()
        return t[key]
    }
}
