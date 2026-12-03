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
            MirzaPacks.load(app, MirzaPackKind.NEXT_WORDS) { text -> SuggestionsProvider.sMirzaPrebuiltNextWords = Compact.parse(text) }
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

    /**
     * The table as the keyboard keeps it (PR #79, review 2, finding 6): every different word once in one char array
     * and the lines as word numbers, about 3 MB for today's 64,000 words instead of about 10 MB as a hash map of
     * string lists. [parse] stops at the next-word pack limits ([MirzaPackKind.NEXT_WORDS]), so a parsed table,
     * built-in or downloaded, never takes more than [MirzaPackKind.maxMemory] bytes.
     */
    class Compact private constructor(
        private val chars: CharArray,
        /** Word i is chars[starts[i], starts[i + 1]). */
        private val starts: IntArray,
        /** A hash table of word numbers + 1 (0: free). */
        private val slots: IntArray,
        /** Per word: its line, or -1. */
        private val rowOf: IntArray,
        /** Line r's next words are next[rowStarts[r], rowStarts[r + 1]). */
        private val rowStarts: IntArray,
        private val next: IntArray,
    ) : NextWordSuggestions {
        val rows get() = rowStarts.size - 1
        val memoryBytes get() = 2L * chars.size + 4L * (starts.size + slots.size + rowOf.size + rowStarts.size + next.size)

        override fun getNextWords(currentWord: String, maxResults: Int, minWordUsage: Int): Iterable<String> {
            val row = find(chars, starts, slots, currentWord, 0, currentWord.length).let { if (it < 0) -1 else rowOf[it] }
            if (row < 0) return emptyList()
            val from = rowStarts[row]
            return List(minOf(maxResults, rowStarts[row + 1] - from).coerceAtLeast(0)) { i ->
                val w = next[from + i]
                String(chars, starts[w], starts[w + 1] - starts[w])
            }
        }

        override fun notifyNextTypedWord(currentWord: String) {}

        override fun resetSentence() {}

        companion object {
            private fun slot(s: CharSequence, from: Int, to: Int, mask: Int): Int {
                var h = 0
                for (i in from until to) h = 31 * h + s[i].code
                return (h xor (h ushr 16)) and mask
            }

            /** The number of the word s[from, to), or -(its free slot) - 1. [starts] holds one entry more than words. */
            private fun find(chars: CharArray, starts: IntArray, slots: IntArray, s: CharSequence, from: Int, to: Int): Int {
                val mask = slots.size - 1
                var at = slot(s, from, to, mask)
                while (true) {
                    val w = slots[at] - 1
                    if (w < 0) return -at - 1
                    val start = starts[w]
                    var i = if (starts[w + 1] - start == to - from) 0 else -1
                    while (i in 0 until to - from && chars[start + i] == s[from + i]) i++
                    if (i == to - from) return w
                    at = (at + 1) and mask
                }
            }

            /** The lines of [parse] of [MirzaNextWords]; a later line of the same word wins. Throws beyond [kind]'s limits. */
            fun parse(text: String, kind: MirzaPackKind = MirzaPackKind.NEXT_WORDS): Compact {
                var chars = CharArray(1 shl 16)
                var starts = IntArray(1 shl 12)
                var slots = IntArray(1 shl 13)
                var rowOf = IntArray(1 shl 12)
                var rowStarts = IntArray(1 shl 12)
                var next = IntArray(1 shl 14)
                var words = 0
                var rows = 0
                var nexts = 0
                fun intern(s: String, from: Int, to: Int): Int {
                    val found = find(chars, starts, slots, s, from, to)
                    if (found >= 0) return found
                    require(words < kind.maxDistinct) { "too many different words" }
                    val start = starts[words]
                    if (start + (to - from) > chars.size) chars = chars.copyOf(maxOf(chars.size * 2, start + (to - from)))
                    s.toCharArray(chars, start, from, to)
                    if (words + 2 > starts.size) { starts = starts.copyOf(starts.size * 2); rowOf = rowOf.copyOf(rowOf.size * 2) }
                    starts[words + 1] = start + (to - from)
                    rowOf[words] = -1
                    slots[-found - 1] = words + 1
                    words++
                    if (words * 2 > slots.size) {
                        slots = IntArray(slots.size * 2)
                        for (w in 0 until words) slots[-find(chars, starts, slots, String(chars, starts[w], starts[w + 1] - starts[w]), 0, starts[w + 1] - starts[w]) - 1] = w + 1
                    }
                    return words - 1
                }
                for (line in text.lineSequence()) {
                    val tab = line.indexOf('\t')
                    if (tab <= 0) continue
                    require(rows < kind.maxRows) { "too many lines" }
                    val key = intern(line, 0, tab)
                    if (rows + 2 > rowStarts.size) rowStarts = rowStarts.copyOf(rowStarts.size * 2)
                    rowStarts[rows] = nexts
                    var from = tab + 1
                    while (from <= line.length) {
                        val to = line.indexOf(' ', from).let { if (it < 0) line.length else it }
                        if (to > from) {
                            if (nexts == next.size) next = next.copyOf(next.size * 2)
                            next[nexts++] = intern(line, from, to)
                        }
                        from = to + 1
                    }
                    rowOf[key] = rows++
                    rowStarts[rows] = nexts
                    require(MirzaPackPolicy.memory(kind, rows, words, starts[words].toLong(), nexts) <= kind.maxMemory) { "too large" }
                }
                return Compact(chars.copyOf(starts[words]), starts.copyOf(words + 1), slots, rowOf.copyOf(words), rowStarts.copyOf(rows + 1), next.copyOf(nexts))
            }
        }
    }
}
