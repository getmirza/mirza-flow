package app.getmirza.keyboard.full

import androidx.test.core.app.ApplicationProvider
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.dictionaries.Suggest
import com.anysoftkeyboard.dictionaries.sqlite.AutoDictionary
import com.anysoftkeyboard.rx.TestRxSchedulers
import java.io.File
import app.getmirza.keyboard.full.bench.TypingQualityBenchTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * D1 second review, D1-R3 (Medium): deleting a word in Settings → Personal dictionary forgets it everywhere the
 * keyboard kept it: its pending learning (the count of typings still short of promotion) and the restored-word list.
 * Next-word pairs are not covered yet (the next-word store has no per-word delete; see TYPING_BENCH.md).
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = TypingQualityBenchTest.BenchApp::class)
class MirzaForgetWordTest {
    private val word = "ژفقشذ"

    @Test
    fun forgettingAWordStartsItsLearningAgain() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val typed = Suggest.AdditionType.Typed.frequencyDelta
        val auto = AutoDictionary(context, "fa").also { it.loadDictionary() }
        TestRxSchedulers.drainAllTasks()
        repeat(3) { auto.addWord(word, typed) }
        MirzaForget.forget(context, "fa", word, auto)
        repeat(3) { assertFalse("learned after a forget, typing ${it + 1}", auto.addWord(word, typed)) }
        auto.close()
    }

    @Test
    fun forgettingAWordRemovesItFromTheRestoredList() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val file = File(context.noBackupFilesDir, "mirza_restored_words.txt") // as MirzaFullKeyboardService
        file.writeText("$word\t2\nسلام\t1\n")
        val auto = AutoDictionary(context, "fa").also { it.loadDictionary() }
        TestRxSchedulers.drainAllTasks()
        MirzaForget.forget(context, "fa", word, auto)
        auto.close()
        val left = file.readText()
        assertFalse(left, left.contains(word))
        assertTrue(left, left.contains("سلام"))
    }
}
