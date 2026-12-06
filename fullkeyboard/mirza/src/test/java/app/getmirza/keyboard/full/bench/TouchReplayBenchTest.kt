package app.getmirza.keyboard.full.bench

import androidx.test.core.app.ApplicationProvider
import app.getmirza.keyboard.full.MirzaFullKeyboardApp
import app.getmirza.keyboard.full.MirzaTouchBias
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.keyboards.Keyboard
import com.anysoftkeyboard.keyboards.views.MirzaTouchAreas
import com.menny.android.anysoftkeyboard.AnyApplication
import java.io.File
import java.util.Locale
import java.util.Random
import java.util.zip.GZIPInputStream
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Touch-replay bench for probability-sized touch areas (plan WP A6, spec پ۴ج; keyboard/TYPING_BENCH.md, section A6).
 * Noise model and method: [TouchReplay]. The sweep that chose [MirzaTouchBias.DEFAULT_STRENGTH] and
 * [MirzaTouchAreas.sMaxShift] runs on the even-numbered sentences; the reported and asserted numbers are on the odd ones,
 * and on a set of words the keyboard's word list does not have (names, Finglish: typing_bench/touch_oov.tsv).
 * Reports: mirza/build/typing-bench/touch-replay*.txt.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = TypingQualityBenchTest.BenchApp::class)
class TouchReplayBenchTest {
    private val moduleDir = File(System.getProperty("user.dir")!!)
    private val context get() = ApplicationProvider.getApplicationContext<AnyApplication>()

    @After
    fun tearDown() {
        MirzaTouchAreas.sBias = null
    }

    private fun words(resource: String, english: Boolean, odd: Boolean?): List<String> {
        val text = String(javaClass.classLoader!!.getResourceAsStream(resource)!!.readBytes(), Charsets.UTF_8)
        val sentences = PersianTypingBench.testSet(text, if (english) PersianTypingBench.WORD_EN else Regex("[\\p{IsArabic}‌]+"))
        return sentences.filter { odd == null || (it.id % 2 == 1) == odd }.flatMap { it.words.flatten() }.map { if (english) it.lowercase(Locale.ROOT) else it }
    }

    /** Words of the keyboard's own lists (the table's source), to keep the out-of-list set out of them. */
    private fun listed(language: String): Set<String> = when (language) {
        "fa" -> Regex("<w f=\"\\d+\">([^<]+)</w>").findAll(File(moduleDir, "../addons/languages/persian/pack/dictionary/prebuilt/PersianPrebuild.xml").readText()).map { it.groupValues[1] }.toSet()
        else -> GZIPInputStream(File(moduleDir, "../addons/languages/english/pack/dictionary/en_wordlist.combined.gz").inputStream()).bufferedReader()
            .lineSequence().mapNotNull { Regex("^\\s*word=([^,]+),").find(it)?.groupValues?.get(1)?.lowercase(Locale.ROOT) }.toSet()
    }

    private fun outOfList(language: String): List<String> {
        val text = String(javaClass.classLoader!!.getResourceAsStream("typing_bench/touch_oov.tsv")!!.readBytes(), Charsets.UTF_8)
        val known = listed(language)
        return text.lineSequence().filter { it.isNotBlank() && !it.startsWith("#") }.map { it.split('\t') }
            .filter { it[0] == language }.map { it[1] }.filter { it !in known }.toList()
    }

    private fun bias(strength: Float = MirzaTouchBias.DEFAULT_STRENGTH) = MirzaTouchBias().also {
        it.table = TouchReplay.table(moduleDir)
        it.strength = strength
    }

    private val sigmas = listOf(0.15, 0.20, 0.25)
    private val seeds = listOf(1L, 2L, 3L)
    private val languages = listOf(
        listOf("Persian", MirzaFullKeyboardApp.PERSIAN_KEYBOARD_ID, "typing_bench/testset.tsv", "fa"),
        listOf("English", MirzaFullKeyboardApp.ENGLISH_KEYBOARD_ID, "typing_bench/testset_en.tsv", "en"),
    )

    private fun run(layout: TouchReplay.Layout, words: List<String>, sigma: Double, strength: Float = MirzaTouchBias.DEFAULT_STRENGTH) =
        TouchReplay.Score().also { total -> for (seed in seeds) total += TouchReplay.replay(layout, words, sigma, seed, bias(strength)) }

    @Test
    fun `پ۴ج touch replay - probability-sized areas type fewer wrong letters than the drawn keys`() {
        val report = StringBuilder("Touch replay (A6, spec پ۴ج), odd-numbered sentences, 3 seeds; ")
        report.append("max shift ${MirzaTouchAreas.sMaxShift} of the key's shorter side, strength ${MirzaTouchBias.DEFAULT_STRENGTH}\n")
        for ((name, id, resource, language) in languages) {
            val layout = TouchReplay.layout(context, id, language)
            val words = words(resource, language == "en", odd = true)
            // No noise: every tap at a key's centre types that key, with and without the feature.
            assertEquals("$name centre taps with the feature", 0, TouchReplay.replay(layout, words, 0.0, 0, bias()).areasWrong)
            for (sigma in sigmas) {
                val s = run(layout, words, sigma)
                report.append(String.format(Locale.ROOT, "%s, noise %.2f of a key: %s\n", name, sigma, s))
                assertTrue("$name at noise $sigma: $s", s.areasWrong < s.drawnWrong)
                assertTrue("$name at noise $sigma: letters taken from inside their drawn key: $s", s.stolenInside <= s.letters / 5000)
            }
            MirzaTouchAreas.sOutsideKeysOnly = true
            try {
                for (sigma in sigmas) report.append(String.format(Locale.ROOT, "%s, only in the gaps between keys (before 6 Dec), noise %.2f: %s\n", name, sigma, run(layout, words, sigma)))
            } finally {
                MirzaTouchAreas.sOutsideKeysOnly = false
            }
            val oov = outOfList(language)
            assertTrue("$name out-of-list words: ${oov.size}", oov.size >= 25)
            for (sigma in sigmas) {
                val s = run(layout, oov, sigma)
                assertTrue("$name out-of-list at noise $sigma: letters taken from inside their drawn key: $s", s.stolenInside <= s.letters / 500)
                report.append(String.format(Locale.ROOT, "%s out-of-list (%d words), noise %.2f: %s\n", name, oov.size, sigma, s))
            }
        }
        write("touch-replay.txt", report)
    }

    /** The sweep behind the defaults (even-numbered sentences, noise 0.2). Prints only; never fails on a number. */
    @Test
    fun `پ۴ج touch replay sweep of strength and maximum shift on the tuning half`() {
        val report = StringBuilder("Touch replay sweep (even-numbered sentences, noise 0.20, seeds 1-3): wrong letters with the touch areas / stolen inside the drawn key\n")
        val shiftBefore = MirzaTouchAreas.sMaxShift
        try {
            for ((name, id, resource, language) in languages) {
                val layout = TouchReplay.layout(context, id, language)
                val words = words(resource, language == "en", odd = false)
                report.append("$name drawn keys: ${run(layout, words, 0.2).drawnWrong}\n")
                for (shift in listOf(0.10f, 0.15f, 0.20f)) {
                    MirzaTouchAreas.sMaxShift = shift
                    val row = listOf(1.5f, 2.0f, 3.0f, 4.0f, 5.0f, 6.0f, 8.0f).joinToString("  ") { strength ->
                        run(layout, words, 0.2, strength).let { "s$strength=${it.areasWrong}/${it.stolenInside}" }
                    }
                    report.append("$name shift $shift: $row\n")
                }
            }
        } finally {
            MirzaTouchAreas.sMaxShift = shiftBefore
        }
        write("touch-replay-sweep.txt", report)
    }

    /**
     * Typing speed (plan rule 8): the touch-to-key step's cost per touch, with and without the feature, on the Persian
     * layout at random points, the context pushed again on every other touch. Prints the numbers; fails only when a
     * touch costs more than 20 µs on average with the feature (a key press has a 16 ms frame).
     */
    @Test
    fun `پ۴ج the touch-to-key step stays constant time with the feature`() {
        val layout = TouchReplay.layout(context, MirzaFullKeyboardApp.PERSIAN_KEYBOARD_ID, "fa")
        val bias = bias().also { it.language = "fa" }
        val typed = StringBuilder()
        val letters = "سلامخوبیکتابدرسنامه"
        fun run(withBias: Boolean, n: Int): Long {
            val random = Random(7)
            MirzaTouchAreas.sBias = if (withBias) bias else null
            val keys = layout.keyboard.keys.filter { it.getPrimaryCode() > 0 }
            val start = System.nanoTime()
            for (i in 0 until n) {
                if (i % 2 == 0) {
                    if (typed.length > 6) typed.setLength(0)
                    typed.append(letters[i % letters.length])
                    bias.setContext(typed, typed.length, true) // on the key path, as the service does
                }
                val key = keys[random.nextInt(keys.size)]
                layout.tap(Keyboard.Key.getCenterX(key) + random.nextInt(key.width) - key.width / 2, Keyboard.Key.getCenterY(key) + random.nextInt(key.height) - key.height / 2, false)
            }
            return System.nanoTime() - start
        }
        repeat(3) { run(false, 50_000); run(true, 50_000) } // warm-up
        val n = 200_000
        val off = run(false, n).toDouble() / n
        val on = run(true, n).toDouble() / n
        write("touch-speed.txt", StringBuilder(String.format(Locale.ROOT, "touch-to-key per touch (JVM, this machine): drawn keys %.0f ns, Mirza touch areas %.0f ns\n", off, on)))
        assertTrue("per touch with the feature: $on ns", on < 20_000)
    }

    private fun write(name: String, report: StringBuilder) {
        println(report)
        File(moduleDir, "build/typing-bench").mkdirs()
        File(moduleDir, "build/typing-bench/$name").writeText(report.toString())
    }
}
