package app.getmirza.keyboard.full

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The next-word model's word search ([MirzaLmPredictor]) against the bench's Python search: the 300 cases of the
 * golden file (words before, letters typed, the three words), on the same model file the app ships, run by the
 * desktop build of the same engine. The files are in git: a checkout without them fails.
 */
class MirzaLmPredictorTest {
    private fun predictor(): MirzaLmPredictor? {
        val model = File("src/debug/assets/${MirzaNextWordLm.MODEL}")
        val pieces = File("src/debug/assets/${MirzaNextWordLm.PIECES}")
        if (!model.isFile || !pieces.isFile) return null
        val env = OrtEnvironment.getEnvironment()
        val options = OrtSession.SessionOptions().apply { setIntraOpNumThreads(1); setInterOpNumThreads(1) }
        return MirzaLmPredictor(MirzaLmPieces.parse(pieces.readText()), env, env.createSession(model.path, options))
    }

    @Test
    fun theGoldenCasesGetThePythonSearchWords() {
        val golden = javaClass.getResource("/nextword_lm_golden_words.tsv")
        val lm = predictor()
        assertTrue("the model's files ship in git (MIRZA_FORK.md); missing here", lm != null && golden != null)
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
    fun theSameQuestionTwiceIsAnsweredOnce() {
        // Review of alpha72: after each letter the touch areas and the strip ask the same question on the one worker;
        // the second ask must cost nothing, so the strip and the swipe do not wait behind a repeated search.
        val lm = predictor()
        assertTrue("the model's files ship in git (MIRZA_FORK.md); missing here", lm != null)
        val context = listOf("من", "امروز", "به")
        val first = lm!!.search(context, "م")
        val runs = lm.passes
        val again = lm.search(context, "م")
        assertEquals(first, again)
        assertEquals("a repeated question runs the model again", runs, lm.passes)
        val t0 = System.nanoTime()
        lm.search(context, "م")
        assertTrue("a repeated question takes under 1 ms", System.nanoTime() - t0 < 1_000_000)
    }

    @Test
    fun theLettersOfOneWordShareTheReadOfTheWordsBefore() {
        val lm = predictor()
        assertTrue("the model's files ship in git (MIRZA_FORK.md); missing here", lm != null)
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
        assertTrue("the model's files ship in git (MIRZA_FORK.md); missing here", lm != null)
        val times = lm!!.benchmark()
        assertEquals(100, times.size)
        println("next-word LM speed gate on this machine (single runs): ${MirzaNextWordLm.speed(times)}; whole answers: ${MirzaNextWordLm.lookups(lm)}")
    }
    @Test
    fun wholeWordScoresPreferTheWordThatFitsTheWordsBefore() {
        val lm = predictor()
        assertTrue("the model's files ship in git (MIRZA_FORK.md); missing here", lm != null)
        // «خیلی ممنون» is common; «خیلی ممنوع» is not: the same letters but the last, as a swipe confuses them.
        val scores = lm!!.score(listOf("سلام", "خیلی"), listOf("ممنوع", "ممنون"), Long.MAX_VALUE)!!
        assertTrue("ممنون after «سلام خیلی»: ${scores.toList()}", scores[1] > scores[0])
        // A score is a log-probability: below 0; a word the pieces cannot write (a Latin word) has none.
        assertTrue(scores.all { it < 0 })
        assertTrue(lm.score(listOf("سلام"), listOf("hello"), Long.MAX_VALUE)!![0].isNaN())
        // The same question gives the same numbers from a fresh search (the kept reads change nothing).
        val again = predictor()!!.score(listOf("سلام", "خیلی"), listOf("ممنوع", "ممنون"), Long.MAX_VALUE)!!
        assertEquals(scores[0], again[0], 1e-3)
        assertEquals(scores[1], again[1], 1e-3)
    }

    @Test
    fun aScoreThatPassesItsDeadlineGivesNothing() {
        val lm = predictor()
        assertTrue("the model's files ship in git (MIRZA_FORK.md); missing here", lm != null)
        assertEquals(null, lm!!.score(listOf("سلام"), listOf("خوبی", "خوبم"), System.nanoTime() - 1))
    }
}
