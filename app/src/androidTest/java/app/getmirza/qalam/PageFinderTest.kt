package app.getmirza.qalam

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Runs the real model on the device. Sample photos: 6 frames of SmartDoc 2015 (CC BY 4.0), with
 * hand-marked corners and what the Python lab found on the same photos (`assets/scanner/truth.csv`).
 * Times go to logcat under the tag "PageFinderTest".
 */
@RunWith(AndroidJUnit4::class)
class PageFinderTest {
    private val target = InstrumentationRegistry.getInstrumentation().targetContext
    private val testAssets = InstrumentationRegistry.getInstrumentation().context.assets

    private class Sample(val name: String, val photo: Bitmap, val truth: List<PagePoint>, val python: List<PagePoint>)

    private val samples: List<Sample> by lazy {
        testAssets.open("scanner/truth.csv").bufferedReader().readLines().drop(1).map { line ->
            val (name, truth, python) = line.split(",")
            val photo = testAssets.open("scanner/$name").use { BitmapFactory.decodeStream(it) }
            Sample(name, photo, points(truth), points(python))
        }
    }

    private fun points(text: String): List<PagePoint> =
        text.trim().split(" ").map { it.toFloat() }.chunked(2).map { (x, y) -> PagePoint(x, y) }

    /** Worst corner distance, as a share of the page's diagonal. */
    private fun worstError(found: List<PagePoint>, truth: List<PagePoint>): Float =
        found.indices.maxOf { PageCorners.distance(found[it], truth[it]) } / PageCorners.distance(truth[0], truth[2])

    @Test
    fun everySamplePageIsFoundWhereTheHandMarksAre() {
        PageFinder(target).use { finder ->
            for (s in samples) {
                val found = finder.find(s.photo)
                assertNotNull("${s.name}: no page found", found)
                val toTruth = worstError(found!!, s.truth)
                val toPython = worstError(found, s.python)
                Log.i(TAG, "${s.name}: off truth ${pct(toTruth)}, off python ${pct(toPython)}")
                assertTrue("${s.name}: ${pct(toTruth)} off the hand marks", toTruth < 0.02f)
                assertTrue("${s.name}: ${pct(toPython)} off the Python lab", toPython < 0.02f)
            }
        }
    }

    @Test
    fun theFlatPageHasTheShapeOfTheMarkedPage() {
        val s = samples.first()
        PageFinder(target).use { finder ->
            val page = PageFlattener.flatten(s.photo, finder.find(s.photo)!!)
            val (w, h) = PageCorners.flatSize(s.truth)
            Log.i(TAG, "flat page ${page.width}x${page.height}, marked page ${w}x$h")
            assertTrue(kotlin.math.abs(page.width - w) < w * 0.03f)
            assertTrue(kotlin.math.abs(page.height - h) < h * 0.03f)
        }
    }

    @Test
    fun speed() {
        val s = samples.first()
        val preview = Bitmap.createScaledBitmap(s.photo, 640, 480, true)
        for (threads in listOf(1, 2, 4)) {
            PageFinder(target, threads).use { finder ->
                repeat(3) { finder.find(preview) } // warm-up
                val times = List(20) { timed { finder.find(preview) } }.sorted()
                Log.i(TAG, "live box, $threads threads: median ${times[10]} ms, slowest ${times.last()} ms")
            }
        }
        val photo = Bitmap.createScaledBitmap(s.photo, 4000, 3000, true) // a 12 MP photo
        PageFinder(target).use { finder ->
            finder.find(photo)
            val times = List(5) { timed { PageFlattener.flatten(photo, finder.find(photo)!!) } }.sorted()
            Log.i(TAG, "find + flatten 12 MP, 4 threads: median ${times[2]} ms, slowest ${times.last()} ms")
        }
    }

    private fun timed(block: () -> Unit): Long {
        val start = System.nanoTime()
        block()
        return (System.nanoTime() - start) / 1_000_000
    }

    private fun pct(share: Float) = "%.1f%%".format(share * 100)

    private companion object {
        const val TAG = "PageFinderTest"
    }
}
