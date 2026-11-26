package app.getmirza.keyboard.full

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * D1b review 1, F4 (D1-R3): the real keyboard learns a word pair, the word is deleted in Settings → personal
 * dictionary while the keyboard runs, the keyboard stops (it writes its next words) and starts again: the bar no
 * longer offers the word after the first one.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaForgetNextWordServiceTest {
    private val kb = KeyboardHarness()

    @After
    fun tearDown() = kb.stop()

    private fun startKeyboard() {
        kb.start()
        runCatching { kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard")) } // the first open is voice
        kb.reopen()
    }

    private fun barAfter(word: String): List<String> {
        kb.type(word)
        kb.space()
        return kb.service.strip()
    }

    @Test
    fun `a word deleted in Settings is not offered as the next word after the keyboard restarts`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        startKeyboard()
        repeat(4) { barAfter("سلام"); barAfter("مسلم") }
        assertTrue("learned «سلام مسلم»: ${kb.service.strip()}", "مسلم" in barAfter("سلام"))

        MirzaForget.forgetFromSettings(context, "fa", "مسلم")
        kb.service.onDestroy() // the keyboard stops and writes its next-word pairs
        startKeyboard()

        assertFalse("after a restart: ${kb.service.strip()}", "مسلم" in barAfter("سلام"))
    }
}
