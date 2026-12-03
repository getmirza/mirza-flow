package app.getmirza.keyboard.full

/**
 * Swipe candidates ranked again with the next-word model (owner, 3 Dec 2026): the words the swipe decoder found are
 * ordered by the decoder's weight less [FACTOR] times the model's log-probability of the word after the words before
 * the cursor ([MirzaLmPredictor.score]). Only the decoder's own words move; none is added. Without the model's answer
 * in time ([BUDGET_MS], past it the decoder's order stays) the decoder's order is kept.
 */
object MirzaSwipeLm {
    /** Weight units (the decoder's path distance, px) per unit of log-probability; chosen on the typing bench's even sentences (keyboard/TYPING_BENCH.md). */
    const val FACTOR = 20.0

    /** The decoder's first candidates that the model scores; the rest keep their places after them. */
    const val TOP = 8

    /** The most a swipe waits for the model's answer (the key-path speed gate, MirzaNextWordLm.MAX_P95_MS). */
    const val BUDGET_MS = 20L

    /**
     * [words] in a new order: the first [top] by `weight - factor * logp` (lower is better; the sort is stable, a word
     * without a score keeps its own weight against the scored ones' lowest log-probability), the rest after them as
     * they were. [logp] null (no answer): [words] as they are.
     */
    fun rerank(words: List<String>, weights: List<Double>, logp: DoubleArray?, factor: Double = FACTOR, top: Int = TOP): List<String> {
        if (logp == null || words.size < 2 || weights.size < words.size) return words
        val n = minOf(top, words.size, logp.size)
        val floor = (0 until n).mapNotNull { logp[it].takeIf { v -> !v.isNaN() } }.minOrNull() ?: return words
        val order = (0 until n).sortedBy { i -> weights[i] - factor * (logp[i].takeIf { !it.isNaN() } ?: floor) }
        return order.map { words[it] } + words.subList(n, words.size)
    }
}
