package app.getmirza.keyboard.full

import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * The next-word model's pieces ([MirzaLmPieces]). The rules are checked on a small vocabulary; with the model's files
 * in the checkout (scripts/nextword_lm_assets.sh) the 300 texts of the bench's golden file must get the piece numbers
 * the SentencePiece encoder gave them.
 */
class MirzaLmPiecesTest {
    private val small = MirzaLmPieces.parse("<unk>\t0\n<s>\t0\n▁\t-1\nس\t-2\nل\t-3\nا\t-4\nم\t-5\n▁س\t-6\nلا\t-7\n▁سلا\t-8\nام\t-9\n")

    @Test
    fun theBestScoredPairJoinsFirst() {
        // «▁س» (-6) joins before «لا» (-7), then «▁سلا» (-8); «ام» (-9) has lost its «ا» by then.
        assertEquals(listOf(9, 6), small.encode("سلام").toList())
    }

    @Test
    fun wordsAreSplitAtSpacesAndUnknownNeighboursAreOnePiece() {
        assertEquals(listOf(7, 6, 2, 0, 7), small.encode("سم  xy س").toList())
    }

    @Test
    fun theGoldenTextsGetTheEncodersPieces() {
        val pieces = File("src/lmtest/assets/${MirzaNextWordLm.PIECES}")
        val golden = javaClass.getResource("/nextword_lm_golden_pieces.tsv")
        assumeTrue("the model's files are not in this checkout", pieces.isFile && golden != null)
        val encoder = MirzaLmPieces.parse(pieces.readText())
        val rows = golden!!.readText().lines().filter { it.isNotEmpty() }.map { it.split('\t') }
        val wrong = rows.filter { (text, ids) -> encoder.encode(text).joinToString(" ") != ids }
        println("next-word LM pieces golden: ${rows.size - wrong.size}/${rows.size}")
        assertEquals("texts with other pieces: ${wrong.take(5).map { it[0] }}", 0, wrong.size)
        assertEquals(300, rows.size)
    }
}
