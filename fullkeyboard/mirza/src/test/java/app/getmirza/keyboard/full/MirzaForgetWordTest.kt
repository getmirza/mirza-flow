package app.getmirza.keyboard.full

import androidx.test.core.app.ApplicationProvider
import app.getmirza.keyboard.full.bench.TypingQualityBenchTest
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.dictionaries.Suggest
import com.anysoftkeyboard.dictionaries.sqlite.AutoDictionary
import com.anysoftkeyboard.rx.TestRxSchedulers
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * D1 second review, D1-R3 (Medium), and review item 2: deleting a word in Settings → Personal dictionary forgets its
 * pending learning, whichever instance of the auto-dictionary learned it (the settings screen opens its own). The
 * restored-word list is in MirzaRestoredForgetTest.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = TypingQualityBenchTest.BenchApp::class)
class MirzaForgetWordTest {
    private val word = "ژفقشذ"

    @Test
    fun forgettingAWordStartsItsLearningAgain() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val typed = Suggest.AdditionType.Typed.frequencyDelta
        // The keyboard's instance learns the word: three typings (each adds the typed delta).
        val learned = AutoDictionary(context, "fa").also { it.loadDictionary() }
        TestRxSchedulers.drainAllTasks()
        repeat(3) { learned.addWord(word, typed) }
        learned.close()
        // The settings screen forgets it with its own instance.
        MirzaForget.forgetFromSettings(context, "fa", word)
        // Two more typings: without the forget, five typings would have been enough to promote the word.
        val again = AutoDictionary(context, "fa").also { it.loadDictionary() }
        TestRxSchedulers.drainAllTasks()
        repeat(2) { assertFalse("learned after a forget, typing ${it + 1}", again.addWord(word, typed)) }
        again.close()
    }
}
