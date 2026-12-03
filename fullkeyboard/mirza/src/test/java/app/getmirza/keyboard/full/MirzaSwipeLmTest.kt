package app.getmirza.keyboard.full

import org.junit.Assert.assertEquals
import org.junit.Test

/** Swipe candidates ranked again with the next-word model ([MirzaSwipeLm.rerank]). */
class MirzaSwipeLmTest {
    private val words = listOf("ممنوع", "ممنون", "مملو")

    @Test
    fun aCloseCandidateTheWordsBeforeFavourMovesUp() {
        // Weights: lower is better (the decoder's path distance less its frequency bonus).
        val out = MirzaSwipeLm.rerank(words, listOf(100.0, 104.0, 130.0), doubleArrayOf(-9.0, -3.0, -8.0), factor = 2.0)
        assertEquals(listOf("ممنون", "ممنوع", "مملو"), out)
    }

    @Test
    fun aFarCandidateStaysBehind() {
        val out = MirzaSwipeLm.rerank(words, listOf(100.0, 180.0, 190.0), doubleArrayOf(-9.0, -3.0, -2.0), factor = 2.0)
        assertEquals(words, out)
    }

    @Test
    fun noWordIsAddedOrLostAndUnscoredWordsKeepTheirOrder() {
        val out = MirzaSwipeLm.rerank(words, listOf(100.0, 101.0, 102.0), doubleArrayOf(Double.NaN, -3.0, Double.NaN), factor = 2.0)
        assertEquals(words.toSet(), out.toSet())
        assertEquals(3, out.size)
        // Without scores (no model, past the deadline): the decoder's order.
        assertEquals(words, MirzaSwipeLm.rerank(words, listOf(100.0, 101.0, 102.0), null, factor = 2.0))
        // Only the first [top] candidates are scored; the rest keep their places after them.
        val many = listOf("a", "b", "c", "d")
        assertEquals(listOf("b", "a", "c", "d"), MirzaSwipeLm.rerank(many, listOf(1.0, 2.0, 3.0, 4.0), doubleArrayOf(-9.0, -1.0), factor = 2.0, top = 2))
    }
}
