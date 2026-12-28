package app.getmirza.keyboard.full.bench

import androidx.test.core.app.ApplicationProvider
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.dictionaries.Dictionary
import com.anysoftkeyboard.gesturetyping.GestureTypingDetector
import com.anysoftkeyboard.keyboards.Keyboard
import com.anysoftkeyboard.test.SharedPrefsHelper
import java.io.File
import java.util.Random
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Writes what the Rust swipe decoder (swipe-core) needs to be checked against the Java one: the keys, the letter map,
 * the dictionary words, the tuning, and for noisy swipes of the frequent and rarer words the points fed in and the
 * candidates (with weights) the Java decoder returned. Output: the tsv files in mirza/build/swipe-parity.
 * Run: fullkeyboard/scripts/swipe_parity.sh
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = TypingQualityBenchTest.BenchApp::class)
class SwipeParityExportTest {
    @Test
    fun export() {
        val moduleDir = File(System.getProperty("user.dir")!!)
        val lib = PersianTypingBench.nativeLibrary(moduleDir)
        assumeTrue("g++ not found: the bench needs it to build the native dictionary for this machine", lib != null)
        val context = ApplicationProvider.getApplicationContext<com.menny.android.anysoftkeyboard.AnyApplication>()
        SharedPrefsHelper.setPrefsValue("settings_key_use_contacts_dictionary", false)
        val engine = PersianTypingBench.Engine(context, lib!!)
        // The Java decoder answers here: this file is what the Rust one is checked against.
        GestureTypingDetector.sMirzaNative = false
        val detector = try { PersianTypingBench.gestureDetector(engine) } finally { GestureTypingDetector.sMirzaNative = true }
        val out = File(moduleDir, "build/swipe-parity").apply { mkdirs() }

        val keys = engine.keyboard.keys
        val index = keys.withIndex().associate { it.value to it.index }
        out.resolve("keys.tsv").writeText(
            keys.joinToString("\n") { k ->
                listOf(k.x, k.y, k.width, k.height, k.edgeFlags and Keyboard.EDGE_LEFT != 0, k.edgeFlags and Keyboard.EDGE_RIGHT != 0, k.edgeFlags and Keyboard.EDGE_TOP != 0, k.edgeFlags and Keyboard.EDGE_BOTTOM != 0)
                    .joinToString("\t") { if (it is Boolean) (if (it) "1" else "0") else it.toString() }
            },
        )
        val byCharField = GestureTypingDetector::class.java.getDeclaredField("mKeysByCharacter").apply { isAccessible = true }
        val byChar = byCharField.get(detector) as android.util.SparseArray<*>
        out.resolve("chars.tsv").writeText((0 until byChar.size()).joinToString("\n") { "${byChar.keyAt(it)}\t${index[byChar.valueAt(it)]}" })

        val words = StringBuilder()
        val fold = linkedSetOf<Int>()
        for (dictionary in engine.loadedDictionaries) runCatching {
            dictionary.getLoadedWords { ws, fs ->
                for (i in ws.indices) {
                    words.append(String(ws[i])).append('\t').append(fs[i]).append('\n')
                    ws[i].forEach { fold += it.code }
                }
            }
        }
        out.resolve("words.tsv").writeText(words.toString())
        out.resolve("fold.tsv").writeText(fold.joinToString("\n") { "$it\t${Dictionary.toLowerCase(it.toChar()).code}" })

        val res = engine.context.resources
        fun dimen(name: String) = res.getIdentifier(name, "dimen", engine.context.packageName)
        out.resolve("config.tsv").writeText(
            listOf(
                res.getDimension(dimen("gesture_typing_frequency_factor")).toDouble(), 15,
                res.getDimensionPixelSize(dimen("gesture_typing_min_point_distance")),
                res.getDimensionPixelSize(dimen("gesture_typing_proximity_threshold")),
                GestureTypingDetector.sMirzaCoverageFactor, GestureTypingDetector.sMirzaCoverageTolerance,
                GestureTypingDetector.sMirzaShapeFactor, GestureTypingDetector.sMirzaShapeFree, GestureTypingDetector.sMirzaShapePool,
            ).joinToString("\n"),
        )

        val fixed = javaClass.classLoader!!.getResourceAsStream("typing_bench/swipe_words.txt")?.readBytes()
            ?.let { String(it, Charsets.UTF_8) }?.lineSequence()?.filter { it.isNotBlank() && !it.startsWith("#") }?.toList()
        val frequent = fixed ?: PersianTypingBench.commonWords(engine, 200)
        val rarer = PersianTypingBench.commonWords(engine, 1500).filter { w -> w !in frequent.toSet() && w.all { it == '‌' || engine.keyFor(it) != null } }.take(500)
        val modes = listOf(
            Triple("exact", 0.0 to PersianTypingBench.SwipeErrors.NONE, 1L),
            Triple("noise25", 0.25 to PersianTypingBench.SwipeErrors.NONE, 2L),
            Triple("skip10", 0.25 to PersianTypingBench.SwipeErrors(0.10, 0.0), 4L),
            Triple("neigh10", 0.25 to PersianTypingBench.SwipeErrors(0.0, 0.10), 5L),
            Triple("both10", 0.25 to PersianTypingBench.SwipeErrors(0.10, 0.10), 3L),
        )
        val truth = StringBuilder()
        val swipes = StringBuilder()
        val allPoints = mutableListOf<List<Pair<Int, Int>>>()
        val expected = StringBuilder()
        var n = 0
        for ((label, setting, seed) in modes) {
            val (jitter, errors) = setting
            for ((i, word) in (frequent + rarer).withIndex()) {
                detector.clearGesture()
                val points = PersianTypingBench.path(engine, word, jitter, Random(seed * 1_000_003L + i), jitter > 0, errors)
                for ((x, y) in points) detector.addPoint(x, y)
                val candidates = detector.candidates
                val weights = detector.candidateWeights
                allPoints += points
                truth.append(label).append('\t').append(word).append('\n')
                swipes.append(points.joinToString(" ") { "${it.first},${it.second}" }).append('\n')
                expected.append(candidates.indices.joinToString("\t") { "${candidates[it]}|${weights[it]}" }).append('\n')
                n++
            }
        }
        // Speed of the Java decoder alone (same points, warm after one pass): ms per swipe, getCandidates plus its points.
        var ms = 0.0
        repeat(3) {
            val start = System.nanoTime()
            for (points in allPoints) {
                detector.clearGesture()
                for ((x, y) in points) detector.addPoint(x, y)
                detector.candidates
            }
            ms = (System.nanoTime() - start) / 1e6 / allPoints.size
        }
        out.resolve("java_ms_per_swipe.txt").writeText("%.3f\n".format(ms))
        out.resolve("truth.tsv").writeText(truth.toString())
        out.resolve("swipes.tsv").writeText(swipes.toString())
        out.resolve("expected.tsv").writeText(expected.toString())
        assertTrue("nothing exported", n > 0)
    }
}
