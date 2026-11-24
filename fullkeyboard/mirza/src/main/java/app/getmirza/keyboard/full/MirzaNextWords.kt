package app.getmirza.keyboard.full

import android.content.Context
import com.anysoftkeyboard.dictionaries.SuggestionsProvider
import com.anysoftkeyboard.nextword.NextWordSuggestions

/**
 * Persian next-word suggestions (owner, 24 Nov: Persian keyboard weaknesses). After a word and space the strip
 * shows the words that most often follow it in Persian text («سلام» -> «خوبی», «علیکم», ...), after what the user's
 * own typing taught the keyboard. The pairs come from assets/persian_nextwords.tsv, written by the Persian pack's
 * dictionary/tools/nextwords.py: one line per word, a tab, then the next words by frequency, space separated.
 */
object MirzaNextWords {
    const val ASSET = "persian_nextwords.tsv"

    /** Reads the table (off the main thread) and plugs it into the keyboard engine. */
    fun install(context: Context) {
        val app = context.applicationContext
        Thread({
            val table = runCatching { app.assets.open(ASSET).bufferedReader().use { parse(it.readText()) } }.getOrDefault(emptyMap())
            SuggestionsProvider.sMirzaPrebuiltNextWords = Table(table)
        }, "mirza-nextwords").start()
    }

    fun parse(text: String): Map<String, List<String>> =
        text.lineSequence().mapNotNull { line ->
            val tab = line.indexOf('\t')
            if (tab <= 0) null else line.substring(0, tab) to line.substring(tab + 1).split(' ').filter { it.isNotEmpty() }
        }.toMap()

    class Table(private val next: Map<String, List<String>>) : NextWordSuggestions {
        override fun getNextWords(currentWord: String, maxResults: Int, minWordUsage: Int): Iterable<String> =
            next[currentWord]?.take(maxResults).orEmpty()

        override fun notifyNextTypedWord(currentWord: String) {}

        override fun resetSentence() {}
    }
}
