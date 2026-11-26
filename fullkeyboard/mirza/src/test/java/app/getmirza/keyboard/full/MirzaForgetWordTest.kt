package app.getmirza.keyboard.full

import androidx.test.core.app.ApplicationProvider
import app.getmirza.keyboard.full.bench.TypingQualityBenchTest
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.dictionaries.Suggest
import com.anysoftkeyboard.dictionaries.sqlite.AutoDictionary
import com.anysoftkeyboard.rx.TestRxSchedulers
import com.anysoftkeyboard.nextword.NextWordDictionary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * D1 second review, D1-R3 (Medium), and review item 2: deleting a word in Settings → Personal dictionary forgets its
 * pending learning, whichever instance of the auto-dictionary learned it (the settings screen opens its own), and its
 * next-word pairs (D1b), also when the keyboard is running and writes its copy later. The restored-word list is in
 * MirzaRestoredForgetTest.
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

    @Test
    fun forgettingAWordRemovesItsNextWordPairsAcrossARestart() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        fun next(d: NextWordDictionary, w: String) = d.getNextWords(w, 8, 0).toSet()
        // The keyboard learned «سلام ژفقشذ» and «ژفقشذ خوبی» and is still running when the settings screen forgets.
        val running = NextWordDictionary(context, "fa").also { it.load() }
        listOf("سلام", word, "خوبی", "سلام", "خوبی").forEach(running::notifyNextTypedWord)
        assertEquals(setOf(word, "خوبی"), next(running, "سلام"))
        MirzaForget.forgetFromSettings(context, "fa", word)
        assertEquals("running keyboard", setOf("خوبی"), next(running, "سلام"))
        assertEquals("running keyboard", emptySet<String>(), next(running, word))
        // The keyboard closes (it writes its pairs), then starts again.
        running.close()
        val restarted = NextWordDictionary(context, "fa").also { it.load() }
        assertEquals("after a restart", setOf("خوبی"), next(restarted, "سلام"))
        assertEquals("after a restart", emptySet<String>(), next(restarted, word))
        assertEquals("other pairs kept", setOf("سلام"), next(restarted, "خوبی"))
        restarted.close()
    }
}
