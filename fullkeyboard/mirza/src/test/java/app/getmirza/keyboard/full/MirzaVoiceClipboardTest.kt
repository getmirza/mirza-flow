package app.getmirza.keyboard.full

import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Owner, 31 Dec 2026: one clipboard. The voice screen's button opens the keys' page, and closing it returns to voice. */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaVoiceClipboardTest {
    private val kb = KeyboardHarness()
    private val clipboardName get() = tr("کلیپ‌بورد", "Clipboard")
    private val more get() = tr("ابزارهای بیشتر", "More tools")
    private val voiceMode get() = tr("حالت صوتی", "Voice mode")
    private val back get() = tr("صفحه‌کلید", "Keyboard")

    @After
    fun tearDown() = kb.stop()

    private fun page(): View = kb.views(kb.keysView.parent as ViewGroup).single { it.tag == "header" }.parent as View

    private fun openFromVoice() {
        kb.tap(kb.voiceView, more)
        kb.tap(kb.voiceView, clipboardName)
        kb.settle()
    }

    @Test
    fun `the voice clipboard button opens the keys' page`() {
        kb.start()
        assertEquals("starts on voice", View.VISIBLE, kb.voiceView.visibility)
        openFromVoice()
        assertNotEquals("the voice screen gives way", View.VISIBLE, kb.voiceView.visibility)
        assertEquals("the keys' page is open", View.VISIBLE, page().visibility)
    }

    @Test
    fun `its keyboard button returns to voice`() {
        kb.start()
        openFromVoice()
        kb.tap(page(), back)
        assertEquals(View.VISIBLE, kb.voiceView.visibility)
        assertNotEquals(View.VISIBLE, page().visibility)
    }

    @Test
    fun `the bar's clipboard button closes it back to voice`() {
        kb.start()
        openFromVoice()
        kb.tap(kb.topBar.view, clipboardName)
        assertEquals(View.VISIBLE, kb.voiceView.visibility)
    }

    @Test
    fun `hiding the keyboard with the page open leaves voice the saved mode`() {
        kb.start()
        openFromVoice()
        kb.closeAndOpen()
        assertEquals(View.VISIBLE, kb.voiceView.visibility)
    }

    @Test
    fun `from the keys, closing the page stays on the keys`() {
        kb.start()
        openFromVoice()
        kb.tap(page(), back)
        kb.tap(kb.voiceView, back)
        kb.tap(kb.topBar.view, clipboardName)
        kb.tap(page(), back)
        assertTrue(kb.voiceView.visibility != View.VISIBLE)
    }
}
