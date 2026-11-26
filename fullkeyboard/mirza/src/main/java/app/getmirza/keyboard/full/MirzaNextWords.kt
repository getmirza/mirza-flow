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
        // A newer load (a pack switched or switched off meanwhile) wins over this one (MirzaPacks.publish).
        val load = MirzaPacks.beginLoad(MirzaPackKind.NEXT_WORDS)
        Thread({
            val table = runCatching { MirzaPacks.open(app, MirzaPackKind.NEXT_WORDS).bufferedReader().use { parse(it.readText()) } }.getOrNull()
            MirzaPacks.publish(MirzaPackKind.NEXT_WORDS, load, table != null) { SuggestionsProvider.sMirzaPrebuiltNextWords = Table(table!!) }
        }, "mirza-nextwords").start()
    }

    /** One string object per distinct word (D1: the table grew to 64,000 words; «در», «به» follow most of them). */
    fun parse(text: String): Map<String, List<String>> {
        val pool = HashMap<String, String>()
        fun one(word: String) = pool.getOrPut(word) { word }
        val out = HashMap<String, List<String>>()
        for (line in text.lineSequence()) {
            val tab = line.indexOf('\t')
            if (tab <= 0) continue
            out[one(line.substring(0, tab))] = line.substring(tab + 1).split(' ').filter { it.isNotEmpty() }.map(::one)
        }
        return out
    }

    class Table(private val next: Map<String, List<String>>) : NextWordSuggestions {
        override fun getNextWords(currentWord: String, maxResults: Int, minWordUsage: Int): Iterable<String> =
            next[currentWord]?.take(maxResults).orEmpty()

        override fun notifyNextTypedWord(currentWord: String) {}

        override fun resetSentence() {}
    }
}
