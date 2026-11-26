package app.getmirza.keyboard.full.bench

import app.getmirza.keyboard.full.MirzaSpellCheck
import app.getmirza.keyboard.full.MirzaTypoFix
import app.getmirza.keyboard.full.PersianLexicon
import app.getmirza.keyboard.full.PersianTypoFixer
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec م۷ (review of pull request #97): how many correct words of the 300 bench sentences the Persian spell check
 * would underline. Every word goes through [MirzaSpellCheck.suspect] with the shipped word list and real-word table,
 * and without the engine's and the person's dictionaries (so the keyboard marks these or fewer). The two words the
 * test set itself misspells must be marked. Report: mirza/build/typing-bench/spell-check.txt.
 */
class SpellCheckBenchTest {
    /** Misspelled in the test set's own sentences («ماشین‌ها», «بزرگترین»). */
    private val typosInTheSet = setOf("ماشیینها", "پزرگترین")

    @Test
    fun `م۷ at most 2 in 1000 correct words of the bench sentences are underlined`() {
        val moduleDir = File(System.getProperty("user.dir")!!)
        fun asset(name: String) = File(moduleDir, "src/main/assets/$name").readText()
        val fixer = PersianTypoFixer(PersianLexicon.parse(asset(MirzaTypoFix.ASSET)))
        fixer.realWords = PersianLexicon.parse(asset(MirzaTypoFix.REAL_WORDS_ASSET))
        val text = javaClass.classLoader!!.getResourceAsStream("typing_bench/testset.tsv")!!.readBytes().toString(Charsets.UTF_8)
        val words = PersianTypingBench.testSet(text).flatMap { it.words.flatten() }
        val marked = words.filter { MirzaSpellCheck.suspect(it, fixer) { false } }
        val wrong = marked.filter { it !in typosInTheSet }
        val correct = words.count { it !in typosInTheSet }
        val share = 100.0 * wrong.size / correct
        File(moduleDir, "build/typing-bench").mkdirs()
        File(moduleDir, "build/typing-bench/spell-check.txt").writeText(
            "Spell check (م۷) on the bench sentences: ${wrong.size} of $correct correct words underlined (${"%.2f".format(share)}%)\n" +
                "underlined correct words: ${wrong.joinToString(" ")}\n" +
                "the set's own typos underlined: ${marked.filter { it in typosInTheSet }.joinToString(" ")}\n",
        )
        assertEquals("the set's own typos are underlined", typosInTheSet, marked.filter { it in typosInTheSet }.toSet())
        assertTrue("${wrong.size} of $correct correct words underlined: $wrong", wrong.size * 1000 <= correct * 2)
    }
}
