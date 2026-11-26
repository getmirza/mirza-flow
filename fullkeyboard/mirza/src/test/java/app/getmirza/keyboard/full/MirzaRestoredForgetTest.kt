package app.getmirza.keyboard.full

import androidx.test.core.app.ApplicationProvider
import app.getmirza.keyboard.full.bench.TypingQualityBenchTest
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * D1 second review, D1-R3 (Medium), review item 3: a word forgotten in Settings is corrected again at once, in the
 * keyboard that is running, and it is not written back by the next restore; a new store reads the same answer.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = TypingQualityBenchTest.BenchApp::class)
class MirzaRestoredForgetTest {
    private val word = "ژفقشذ"

    @Before
    fun setUp() = MirzaRestoredWordsStore.resetForTests()

    @Test
    fun aForgottenWordIsCorrectedAgainInTheRunningKeyboardAndAfterARestart() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val running = MirzaRestoredWordsStore.shared(context)
        running.restored(word)
        running.restored(word)
        running.flush()
        assertFalse("blocked after two restores", running.words.mayCorrect(word))

        MirzaForget.forgetFromSettings(context, "fa", word)
        running.flush()
        assertTrue("corrected again in the running keyboard", running.words.mayCorrect(word))

        // The next restore of another word saves the whole list: the forgotten word must not come back.
        running.restored("سلام")
        running.flush()
        val afterRestart = MirzaRestoredWordsStore.create(context).also { it.load(); it.flush() }
        assertTrue("corrected again after a restart", afterRestart.words.mayCorrect(word))
    }
}
