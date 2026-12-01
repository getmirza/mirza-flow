package app.getmirza.keyboard.full

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * The next-word model's word search ([MirzaLmPredictor]) against the bench's Python search: the 300 cases of the
 * golden file (words before, letters typed, the three words), on the same model file the app ships, run by the
 * desktop build of the same engine. Skipped without the model's files (scripts/nextword_lm_assets.sh).
 */
class MirzaLmPredictorTest {
    private fun predictor(): MirzaLmPredictor? {
        val model = File("src/lmtest/assets/${MirzaNextWordLm.MODEL}")
        val pieces = File("src/lmtest/assets/${MirzaNextWordLm.PIECES}")
        if (!model.isFile || !pieces.isFile) return null
        val env = OrtEnvironment.getEnvironment()
        val options = OrtSession.SessionOptions().apply { setIntraOpNumThreads(1); setInterOpNumThreads(1) }
        return MirzaLmPredictor(MirzaLmPieces.parse(pieces.readText()), env, env.createSession(model.path, options))
    }

    @Test
    fun theGoldenCasesGetThePythonSearchWords() {
        val golden = javaClass.getResource("/nextword_lm_golden_words.tsv")
        val lm = predictor()
        assumeTrue("the model's files are not in this checkout", lm != null && golden != null)
        val rows = golden!!.readText().lines().filter { it.isNotEmpty() }.map { it.split('\t') }
        val wrong = ArrayList<String>()
        var sameSet = 0
        for ((context, prefix, words) in rows) {
            val got = lm!!.predict(context.split(' ').filter { it.isNotEmpty() }, prefix)
            if (got.joinToString(" ") == words) continue
            if (got.toSet() == words.split(' ').toSet()) sameSet++
            wrong += "after «$context» typed «$prefix»: python «$words», here «${got.joinToString(" ")}»"
        }
        println("next-word LM words golden: ${rows.size - wrong.size}/${rows.size} exact, $sameSet more with the same three words in another order")
        wrong.take(8).forEach(::println)
        assertEquals(300, rows.size)
        assertTrue("exact matches ${rows.size - wrong.size}/${rows.size} (at least 97% wanted): ${wrong.take(3)}", (rows.size - wrong.size) * 100 >= rows.size * 97)
    }

    @Test
    fun theLettersOfOneWordShareTheReadOfTheWordsBefore() {
        val lm = predictor()
        assumeTrue("the model's files are not in this checkout", lm != null)
        val context = listOf("من", "امروز", "به")
        val whole = lm!!.predict(context, "")
        val afterFirst = lm.passes
        val typed = lm.predict(context, "م")
        assertTrue("one read of the words before, then at most one run per step: $afterFirst", afterFirst <= 1 + MirzaLmPredictor.DEPTH)
        assertTrue("the next letter reads no word before again: ${lm.passes - afterFirst}", lm.passes - afterFirst <= MirzaLmPredictor.DEPTH)
        assertEquals(3, whole.size)
        assertTrue("every word starts with the typed letter: $typed", typed.isNotEmpty() && typed.all { it.startsWith("م") })
        // Another answer for the same question from a new search: the kept reads change nothing.
        assertEquals(typed, predictor()!!.predict(context, "م"))
    }

    @Test
    fun theSpeedMeasureRunsAHundredTimes() {
        val lm = predictor()
        assumeTrue("the model's files are not in this checkout", lm != null)
        val times = lm!!.benchmark()
        assertEquals(100, times.size)
        println("next-word LM speed on this machine: ${MirzaNextWordLm.speed(times)}")
    }
}
