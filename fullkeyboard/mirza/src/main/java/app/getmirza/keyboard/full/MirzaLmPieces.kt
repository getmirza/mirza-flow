package app.getmirza.keyboard.full

/**
 * The sub-word pieces of the next-word language model ([MirzaNextWordLm]): a SentencePiece BPE vocabulary read from
 * assets/nextword_lm_pieces.tsv (line i = piece i, a tab, its score). [encode] gives the same piece numbers as the
 * SentencePiece encoder the model was trained with (normalization "identity"; checked on 300 texts by
 * MirzaLmPiecesTest). «▁» marks the start of a word; piece 0 is "unknown", piece 1 the start of a run of words.
 */
class MirzaLmPieces(
    val pieces: List<String>,
    private val scores: FloatArray,
    /** Marks that are letters of a word in these pieces, beside the letters themselves ([MirzaLmLanguage.wordMarks]). */
    val wordMarks: String = "",
) {
    private val ids = HashMap<String, Int>(pieces.size * 2).also { for ((i, p) in pieces.withIndex()) it.putIfAbsent(p, i) }

    val size get() = pieces.size

    /** The piece numbers of [text]: words are split at spaces; inside a word the best-scored pair of neighbours joins first. */
    fun encode(text: String): IntArray {
        val out = ArrayList<Int>()
        for (word in text.split(' ')) {
            if (word.isEmpty()) continue
            val parts = ArrayList<String>(word.length + 1)
            parts += WORD_START.toString()
            var i = 0
            while (i < word.length) {
                val n = Character.charCount(word.codePointAt(i))
                parts += word.substring(i, i + n)
                i += n
            }
            while (parts.size > 1) {
                var best = -1
                var bestScore = Float.NEGATIVE_INFINITY
                for (j in 0 until parts.size - 1) {
                    val id = ids[parts[j] + parts[j + 1]] ?: continue
                    if (id <= START || scores[id] <= bestScore) continue // of equal pairs the left one joins first
                    best = j
                    bestScore = scores[id]
                }
                if (best < 0) break
                parts[best] = parts[best] + parts.removeAt(best + 1)
            }
            for (p in parts) {
                val id = ids[p]?.takeIf { it > START } ?: UNKNOWN
                // Unknown neighbours are one unknown piece, as the encoder writes them.
                if (id != UNKNOWN || out.lastOrNull() != UNKNOWN) out += id
            }
        }
        return out.toIntArray()
    }

    companion object {
        const val UNKNOWN = 0
        const val START = 1
        const val WORD_START = '▁'

        fun parse(tsv: String, wordMarks: String = ""): MirzaLmPieces {
            val pieces = ArrayList<String>()
            val scores = ArrayList<Float>()
            for (line in tsv.lineSequence()) {
                val tab = line.lastIndexOf('\t')
                if (tab <= 0) continue
                pieces += line.substring(0, tab)
                scores += line.substring(tab + 1).toFloat()
            }
            return MirzaLmPieces(pieces, scores.toFloatArray(), wordMarks)
        }
    }
}
