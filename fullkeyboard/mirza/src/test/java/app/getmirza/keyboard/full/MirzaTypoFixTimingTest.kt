package app.getmirza.keyboard.full

import androidx.test.core.app.ApplicationProvider
import app.getmirza.keyboard.full.bench.TypingQualityBenchTest
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * D1 second review, D1-R5 (Medium): the typo fixer runs on the UI thread when Space is pressed. This guard times the
 * whole space hook (rewrite) on a 30-letter unknown token, the worst case the fixer accepts, and prints p95 and p99.
 * It is a JVM number, not a low-end phone measurement (that is still open).
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = TypingQualityBenchTest.BenchApp::class)
class MirzaTypoFixTimingTest {
    @Test
    fun spaceOnAThirtyLetterUnknownTokenStaysUnderTheBudget() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        MirzaTypoFix.install(context)
        val deadline = System.currentTimeMillis() + 60_000
        while (MirzaTypoFix.fixer == null && System.currentTimeMillis() < deadline) Thread.sleep(20)
        MirzaTypoFix.persianActive = true
        val token = "ابپتثجچحخدذرزژسشصضطظعغفقکگلمنوهی".take(30)
        val samples = LongArray(300)
        for (i in samples.indices) {
            val list = mutableListOf<CharSequence>(token)
            val start = System.nanoTime()
            MirzaTypoFix.rewrite(token, list, 0, true)
            samples[i] = System.nanoTime() - start
        }
        samples.sort()
        val p95 = samples[(samples.size * 95) / 100] / 1_000_000.0
        val p99 = samples[(samples.size * 99) / 100] / 1_000_000.0
        println("typo fixer space hook, 30 letters, JVM: p95 %.2f ms, p99 %.2f ms".format(p95, p99))
        assertTrue("p95 $p95 ms is over the 50 ms guard", p95 < 50.0)
    }
}
