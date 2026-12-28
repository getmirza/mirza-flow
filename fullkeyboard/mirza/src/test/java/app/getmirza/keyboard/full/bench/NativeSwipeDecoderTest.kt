package app.getmirza.keyboard.full.bench

import androidx.test.core.app.ApplicationProvider
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.gesturetyping.GestureTypingDetector
import com.anysoftkeyboard.keyboards.Keyboard
import com.anysoftkeyboard.test.SharedPrefsHelper
import java.io.File
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The app's swipe path through the Rust decoder (GestureTypingDetector -> NativeSwipeDecoder -> libmirza_swipe_core)
 * gives the same candidates and weights as the Java decoder on the same noisy swipes, and is timed against it.
 * Needs the library for this machine: fullkeyboard/scripts/build_swipe_core.sh (the build runs it).
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = TypingQualityBenchTest.BenchApp::class)
class NativeSwipeDecoderTest {
    @Test
    fun rustMatchesJavaThroughTheBridge() {
        val moduleDir = File(System.getProperty("user.dir")!!)
        val lib = PersianTypingBench.nativeLibrary(moduleDir)
        assumeTrue("g++ not found: the bench needs it to build the native dictionary for this machine", lib != null)
        val swipeLib = System.getProperty("mirza.swipe.lib")
        assumeTrue("Rust swipe library not built", swipeLib != null && File(swipeLib).isFile)
        val context = ApplicationProvider.getApplicationContext<com.menny.android.anysoftkeyboard.AnyApplication>()
        SharedPrefsHelper.setPrefsValue("settings_key_use_contacts_dictionary", false)
        val engine = PersianTypingBench.Engine(context, lib!!)
        val detector = PersianTypingBench.gestureDetector(engine)
        val native = GestureTypingDetector::class.java.getDeclaredField("mNative").apply { isAccessible = true }
        assertNotNull("the Rust decoder was not built", native.get(detector))

        val words = PersianTypingBench.commonWords(engine, 300).filter { w -> w.all { it == '‌' || engine.keyFor(it) != null } }
        val swipes = words.flatMapIndexed { i, w ->
            listOf(
                PersianTypingBench.path(engine, w, 0.0, Random(i.toLong())),
                PersianTypingBench.path(engine, w, 0.25, Random(1_000L + i), true),
                PersianTypingBench.path(engine, w, 0.25, Random(2_000L + i), true, PersianTypingBench.SwipeErrors(0.1, 0.1)),
            )
        }
        fun run(rust: Boolean): Pair<List<String>, Double> {
            GestureTypingDetector.sMirzaNative = rust
            val out = ArrayList<String>()
            var ms = 0.0
            repeat(3) { pass ->
                out.clear()
                val start = System.nanoTime()
                for (points in swipes) {
                    detector.clearGesture()
                    for ((x, y) in points) detector.addPoint(x, y)
                    val c = detector.candidates
                    val w = detector.candidateWeights
                    out += c.indices.joinToString("\t") { "${c[it]}|${"%.6f".format(w[it])}" }
                }
                if (pass > 0) ms = (System.nanoTime() - start) / 1e6 / swipes.size
            }
            return out.toList() to ms
        }
        // Parity needs the Java behaviour: the Rust-only options (skipped corners, log prior) off.
        val skip = GestureTypingDetector.sMirzaSkipCornerPenalty
        val prior = GestureTypingDetector.sMirzaLogPrior
        GestureTypingDetector.sMirzaSkipCornerPenalty = 0.0
        GestureTypingDetector.sMirzaLogPrior = 0.0
        try {
            val (java0, _) = run(false) // warm the JVM first so neither side pays for it
            val (rust, rustMs1) = run(true)
            val (java, javaMs1) = run(false)
            val (_, rustMs2) = run(true)
            val (_, javaMs2) = run(false)
            val rustMs = minOf(rustMs1, rustMs2)
            val javaMs = minOf(javaMs1, javaMs2)
            assertEquals(java0, java)
            println("NativeSwipeDecoderTest: ${swipes.size} swipes, Java %.3f ms, Rust %.3f ms per swipe".format(javaMs, rustMs))
            val differ = rust.indices.filter { rust[it] != java[it] }
            assertEquals("swipes whose candidates differ (first: ${differ.firstOrNull()?.let { "${rust[it]} vs ${java[it]}" }})", 0, differ.size)
        } finally {
            GestureTypingDetector.sMirzaNative = true
            GestureTypingDetector.sMirzaSkipCornerPenalty = skip
            GestureTypingDetector.sMirzaLogPrior = prior
        }
    }

    /**
     * Owner's and a user's report, 21 Dec 2026: «سلام» drawn as one line along the middle row (س to م) wrote «سالم»,
     * «سیم», «ظلم»… A hand's line is never exact; each small wobble became a corner that paid the distance to a far
     * end of the word's path. The bench's exact lines never showed it. Here: the line with a wobble of 1 px per point.
     */
    @Test
    fun aHandDrawnLineAlongTheMiddleRowWritesSalam() {
        val moduleDir = File(System.getProperty("user.dir")!!)
        val lib = PersianTypingBench.nativeLibrary(moduleDir)
        assumeTrue("g++ not found: the bench needs it to build the native dictionary for this machine", lib != null)
        val swipeLib = System.getProperty("mirza.swipe.lib")
        assumeTrue("Rust swipe library not built", swipeLib != null && File(swipeLib).isFile)
        val context = ApplicationProvider.getApplicationContext<com.menny.android.anysoftkeyboard.AnyApplication>()
        SharedPrefsHelper.setPrefsValue("settings_key_use_contacts_dictionary", false)
        val engine = PersianTypingBench.Engine(context, lib!!)
        val detector = PersianTypingBench.gestureDetector(engine)
        val native = GestureTypingDetector::class.java.getDeclaredField("mNative").apply { isAccessible = true }
        assertNotNull("the Rust decoder was not built", native.get(detector))
        fun centre(ch: Char) = engine.keyFor(ch)!!.first.let { Keyboard.Key.getCenterX(it) to Keyboard.Key.getCenterY(it) }
        val (x0, y0) = centre('س')
        val (x1, y1) = centre('م')
        assertEquals("«س» and «م» are in one row", y0, y1)
        val wrong = ArrayList<String>()
        for (seed in 1L..30L) {
            val random = Random(seed)
            detector.clearGesture()
            val steps = Math.abs(x1 - x0) / PersianTypingBench.STEP.toInt()
            for (s in 0..steps) {
                val wobble = if (s == 0 || s == steps) 0.0 else random.nextGaussian()
                detector.addPoint(x0 + (x1 - x0) * s / steps, Math.round(y0 + wobble).toInt())
            }
            val first = detector.candidates.firstOrNull()
            if (first != "سلام") wrong += "$seed:$first"
        }
        assertEquals("swipes (of 30) that did not write «سلام» first (seed:word)", emptyList<String>(), wrong)
    }
}
