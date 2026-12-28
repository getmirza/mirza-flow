package app.getmirza.keyboard.full.bench

import androidx.test.core.app.ApplicationProvider
import app.getmirza.keyboard.full.bench.PersianTypingBench.pct
import com.anysoftkeyboard.gesturetyping.GestureTypingDetector
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.test.SharedPrefsHelper
import com.menny.android.anysoftkeyboard.AnyApplication
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Swipe noise sweep (owner idea, 13 Dec 2026): each turning point of the synthetic path is a random point inside a disc
 * around its letter's key centre. The radius grows from 0 to 1 key width; each row says how many words the real swipe
 * decoder still finds. It measures; it does not fail on a worse number. The curve shows where the decoder breaks.
 * Writes mirza/build/typing-bench/swipe-noise-sweep.txt. Run: fullkeyboard/scripts/swipe_noise_sweep.sh
 * Synthetic paths are straight lines between the points: a hypothesis about how a finger moves, not a recording.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = TypingQualityBenchTest.BenchApp::class)
class SwipeNoiseSweepTest {
    @Test
    fun radiusSweep() {
        val moduleDir = File(System.getProperty("user.dir")!!)
        val lib = PersianTypingBench.nativeLibrary(moduleDir)
        assumeTrue("g++ not found: the bench needs it to build the native dictionary for this machine", lib != null)
        val context = ApplicationProvider.getApplicationContext<AnyApplication>()
        SharedPrefsHelper.setPrefsValue("settings_key_use_contacts_dictionary", false)
        val engine = PersianTypingBench.Engine(context, lib!!)
        val detector = PersianTypingBench.gestureDetector(engine)

        val fixed = javaClass.classLoader!!.getResourceAsStream("typing_bench/swipe_words.txt")?.readBytes()
            ?.let { String(it, Charsets.UTF_8) }?.lineSequence()?.filter { it.isNotBlank() && !it.startsWith("#") }?.toList()
        val frequent = fixed ?: PersianTypingBench.commonWords(engine, 200)
        // Rarer words: ranks 201-1000 of the dictionary by score, never the ones already in the frequent list.
        val rarer = PersianTypingBench.commonWords(engine, 1500).filter { w -> w !in frequent.toSet() && w.all { it == '\u200c' || engine.keyFor(it) != null } }.take(500)

        val seeds = 1..3L
        val radii = listOf(0.0, 0.25, 0.5, 0.75, 1.0)
        val report = buildString {
            appendLine("Swipe noise sweep: each turning point is a random point in a disc around its key centre (3 seeds)")
            appendLine("Persian ${frequent.size} frequent words, ${rarer.size} rarer words (dictionary ranks 201+).")
            appendLine("  radius (key widths)".padEnd(24) + "frequent top1".padStart(15) + "top3".padStart(8) + "rarer top1".padStart(14) + "top3".padStart(8))
            for (radius in radii) {
                fun run(words: List<String>) = (if (radius == 0.0) listOf(0L) else seeds.toList()).map {
                    PersianTypingBench.swipe(engine, detector, words, radius, it, disc = true)
                }
                val f = run(frequent)
                val r = run(rarer)
                appendLine(
                    "  %-22s".format(radius) + pct(f.sumOf { it.top1 }, f.sumOf { it.words }).padStart(15) +
                        pct(f.sumOf { it.top3 }, f.sumOf { it.words }).padStart(8) +
                        pct(r.sumOf { it.top1 }, r.sumOf { it.words }).padStart(14) +
                        pct(r.sumOf { it.top3 }, r.sumOf { it.words }).padStart(8) +
                        PersianTypingBench.clk(f.sumOf { it.clicks }, f.sumOf { it.words }).padStart(15) +
                        PersianTypingBench.clk(r.sumOf { it.clicks }, r.sumOf { it.words }).padStart(7),
                )
            }
            appendLine("clicks/word = extra clicks over a perfect swipe: 0 if first, 1 to tap a shown suggestion, else delete + retype (length + 1).")
        }
        println(report)
        File(moduleDir, "build/typing-bench").mkdirs()
        File(moduleDir, "build/typing-bench/swipe-noise-sweep.txt").writeText(report)
        val exact = PersianTypingBench.swipe(engine, detector, frequent, 0.0, 0, disc = true)
        assertTrue("no swipe matched: the sweep is broken", exact.top1 > 0)
    }

    /** Finger errors at a fixed noise of 0.25 key width: a skipped letter, a neighbour key, and both (the main real errors). */
    @Test
    fun errorModes() {
        val moduleDir = File(System.getProperty("user.dir")!!)
        val lib = PersianTypingBench.nativeLibrary(moduleDir)
        assumeTrue("g++ not found: the bench needs it to build the native dictionary for this machine", lib != null)
        val context = ApplicationProvider.getApplicationContext<AnyApplication>()
        SharedPrefsHelper.setPrefsValue("settings_key_use_contacts_dictionary", false)
        val engine = PersianTypingBench.Engine(context, lib!!)
        val detector = PersianTypingBench.gestureDetector(engine)
        val fixed = javaClass.classLoader!!.getResourceAsStream("typing_bench/swipe_words.txt")?.readBytes()
            ?.let { String(it, Charsets.UTF_8) }?.lineSequence()?.filter { it.isNotBlank() && !it.startsWith("#") }?.toList()
        val frequent = fixed ?: PersianTypingBench.commonWords(engine, 200)
        val rarer = PersianTypingBench.commonWords(engine, 1500).filter { w -> w !in frequent.toSet() && w.all { it == '\u200c' || engine.keyFor(it) != null } }.take(500)
        val modes = listOf(
            "none" to PersianTypingBench.SwipeErrors.NONE,
            "skipped letter 10%" to PersianTypingBench.SwipeErrors(0.10, 0.0),
            "skipped letter 20%" to PersianTypingBench.SwipeErrors(0.20, 0.0),
            "neighbour key 10%" to PersianTypingBench.SwipeErrors(0.0, 0.10),
            "neighbour key 20%" to PersianTypingBench.SwipeErrors(0.0, 0.20),
            "both 10%" to PersianTypingBench.SwipeErrors(0.10, 0.10),
        )
        val report = buildString {
            appendLine("Swipe finger errors, noise 0.25 key width disc, 3 seeds (a skipped letter is never the first or last)")
            appendLine("  mode".padEnd(24) + "frequent top1".padStart(15) + "top3".padStart(8) + "rarer top1".padStart(14) + "top3".padStart(8) + "clicks/word f".padStart(15) + "r".padStart(7))
            for ((label, errors) in modes) {
                fun run(words: List<String>) = (1..3L).map { PersianTypingBench.swipe(engine, detector, words, 0.25, it, disc = true, errors = errors) }
                val f = run(frequent)
                val r = run(rarer)
                appendLine(
                    "  %-22s".format(label) + pct(f.sumOf { it.top1 }, f.sumOf { it.words }).padStart(15) +
                        pct(f.sumOf { it.top3 }, f.sumOf { it.words }).padStart(8) +
                        pct(r.sumOf { it.top1 }, r.sumOf { it.words }).padStart(14) +
                        pct(r.sumOf { it.top3 }, r.sumOf { it.words }).padStart(8),
                )
            }
        }
        // Why the misses happen: per word, its score, the first three candidates, and the word's place among all the
        // candidates the decoder returned ("rank=-1/12": not among the 12 at all). One seed, frequent and rarer words.
        for ((label, errors) in modes.filter { it.first == "none" || it.first == "skipped letter 10%" || it.first == "neighbour key 10%" }) {
            val details = mutableListOf<String>()
            PersianTypingBench.swipe(engine, detector, frequent + rarer, 0.25, 1, details, disc = true, errors = errors)
            val misses = details.filter { line -> line.substringBefore('\t') != line.split('\t')[2].substringBefore('(') }
            File(moduleDir, "build/typing-bench/swipe-misses-" + label.replace(' ', '-').replace("%", "") + ".tsv").writeText(misses.joinToString("\n"))
        }
        println(report)
        File(moduleDir, "build/typing-bench").mkdirs()
        File(moduleDir, "build/typing-bench/swipe-error-modes.txt").writeText(report)
        assertTrue("no swipe matched: the sweep is broken", frequent.isNotEmpty())
    }

    /**
     * The decoder's corner step keeps only [GestureTypingDetector.sMirzaShapePool] candidates for the coverage and
     * shape steps to rank again; the misses file of the error modes shows the right word is mostly not among them.
     * Same words and noise as [errorModes], with the pool at 16 (the app), 32, 64 and 128, and the time per swipe.
     */
    @Test
    fun poolSweep() {
        val moduleDir = File(System.getProperty("user.dir")!!)
        val lib = PersianTypingBench.nativeLibrary(moduleDir)
        assumeTrue("g++ not found: the bench needs it to build the native dictionary for this machine", lib != null)
        val context = ApplicationProvider.getApplicationContext<AnyApplication>()
        SharedPrefsHelper.setPrefsValue("settings_key_use_contacts_dictionary", false)
        val engine = PersianTypingBench.Engine(context, lib!!)
        val detector = PersianTypingBench.gestureDetector(engine)
        val fixed = javaClass.classLoader!!.getResourceAsStream("typing_bench/swipe_words.txt")?.readBytes()
            ?.let { String(it, Charsets.UTF_8) }?.lineSequence()?.filter { it.isNotBlank() && !it.startsWith("#") }?.toList()
        val frequent = fixed ?: PersianTypingBench.commonWords(engine, 200)
        val rarer = PersianTypingBench.commonWords(engine, 1500).filter { w -> w !in frequent.toSet() && w.all { it == '\u200c' || engine.keyFor(it) != null } }.take(500)
        val modes = listOf(
            "exact path" to (0.0 to PersianTypingBench.SwipeErrors.NONE),
            "noise 0.25" to (0.25 to PersianTypingBench.SwipeErrors.NONE),
            "noise 0.25 + skipped 10%" to (0.25 to PersianTypingBench.SwipeErrors(0.10, 0.0)),
            "noise 0.25 + neighbour 10%" to (0.25 to PersianTypingBench.SwipeErrors(0.0, 0.10)),
        )
        val saved = GestureTypingDetector.sMirzaShapePool
        val report = buildString {
            appendLine("Swipe candidate pool (sMirzaShapePool), top 1 on frequent / rarer words, 3 seeds; ms per swipe")
            appendLine("  pool  mode".padEnd(38) + "frequent".padStart(10) + "rarer".padStart(9) + "ms/swipe".padStart(10) + "clicks f".padStart(10) + "r".padStart(7))
            try {
                for (pool in listOf(16, 32, 64, 128)) {
                    GestureTypingDetector.sMirzaShapePool = pool
                    for ((label, setting) in modes) {
                        val (radius, errors) = setting
                        val seeds = if (radius == 0.0) listOf(0L) else listOf(1L, 2L, 3L)
                        val start = System.nanoTime()
                        val f = seeds.map { PersianTypingBench.swipe(engine, detector, frequent, radius, it, disc = true, errors = errors) }
                        val r = seeds.map { PersianTypingBench.swipe(engine, detector, rarer, radius, it, disc = true, errors = errors) }
                        val swipes = seeds.size * (frequent.size + rarer.size)
                        val ms = (System.nanoTime() - start) / 1e6 / swipes
                        appendLine(
                            "  %-5d %-30s".format(pool, label) + pct(f.sumOf { it.top1 }, f.sumOf { it.words }).padStart(10) +
                                pct(r.sumOf { it.top1 }, r.sumOf { it.words }).padStart(9) + "%.1f".format(ms).padStart(10) +
                                PersianTypingBench.clk(f.sumOf { it.clicks }, f.sumOf { it.words }).padStart(10) + PersianTypingBench.clk(r.sumOf { it.clicks }, r.sumOf { it.words }).padStart(7),
                        )
                    }
                }
            } finally {
                GestureTypingDetector.sMirzaShapePool = saved
            }
        }
        println(report)
        File(moduleDir, "build/typing-bench").mkdirs()
        File(moduleDir, "build/typing-bench/swipe-pool-sweep.txt").writeText(report)
        assertTrue("no swipe matched: the sweep is broken", frequent.isNotEmpty())
    }
}

