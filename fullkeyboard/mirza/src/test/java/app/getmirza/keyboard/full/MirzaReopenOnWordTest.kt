package app.getmirza.keyboard.full

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.keyboards.Keyboard
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * A user's two needs (owner, 30 Dec 2026): a tap on a word while the keyboard is closed offers the word's suggestions
 * once it opens, and the paste chip a typed letter removed comes back when the field is empty again.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = MirzaBackspaceTest.TestApp::class, qualifiers = "w411dp-h891dp-mdpi", shadows = [ShadowTestWordList::class])
class MirzaReopenOnWordTest {
    private val kb = KeyboardHarness()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Before
    fun setUp() {
        Keyboard.sMirzaNumberRowShown = true
        kb.start(mapOf("teh" to "the"))
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard"))
        kb.putOnScreen()
    }

    @After
    fun tearDown() = kb.stop()

    /** The keyboard closes, the person taps in the text, and it opens there. */
    private fun reopenAt(offset: Int) {
        // The calls the system makes (a test has no window token for showWindow).
        kb.service.onFinishInputView(false)
        kb.idle(500)
        kb.field.setSelection(offset, offset)
        kb.idle(500)
        kb.service.onStartInputView(kb.textField(), false)
        kb.idle(1000)
    }

    private fun write(text: String) {
        kb.type(text)
        kb.space()
    }

    @Test
    fun `opened by a tap inside a word, that word is offered`() {
        write("hello")
        write("world")
        reopenAt(2)
        assertEquals("hello", kb.service.typedNow())
        assertEquals("hello world ", kb.field.value)
        // Not only underlined: the bar shows the suggestions, so its toggle offers the tools.
        assertTrue(kb.buttons(kb.topBar.view).any { kb.name(it) == tr("ابزارها", "Tools") })
    }

    @Test
    fun `opened at the end of a word, nothing is taken up and the bar keeps its own row`() {
        kb.service.ownEdit("teh")
        kb.idle(500)
        reopenAt(3)
        assertEquals("", kb.service.typedNow())
        assertFalse(kb.buttons(kb.topBar.view).any { kb.name(it) == tr("ابزارها", "Tools") })
        kb.space()
        assertEquals("teh ", kb.field.value)
    }

    /** Back in an app with a draft: a new input session, and no report of where the cursor is. */
    @Test
    fun `a draft opened inside a word in a new session is changed only at the cursor`() {
        // The app's own text, not typed here: nothing of the keyboard's is waiting for a report.
        kb.field.commitText("hello world", 1)
        kb.field.setSelection(8, 8)
        kb.idle(500)
        kb.service.onFinishInputView(true)
        kb.service.onFinishInput()
        kb.idle(500)
        kb.service.onStartInput(kb.textField(), false)
        kb.service.onStartInputView(kb.textField(), false)
        kb.idle(1000)
        assertEquals("world", kb.service.typedNow())
        kb.type("x")
        kb.idle(500)
        assertEquals("hello woxrld", kb.field.value)
    }

    private fun copy(text: String) {
        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("", text))
        kb.idle()
    }

    private fun chip() = kb.buttons(kb.topBar.view).any { kb.name(it).startsWith(tr("چسباندن", "Paste")) }

    @Test
    fun `the paste chip typed over comes back when the field is empty again`() {
        copy("نشانی خانه")
        assertTrue(chip())
        kb.type("س")
        kb.idle()
        assertFalse(chip())
        kb.backspace()
        kb.idle(500)
        assertEquals("", kb.field.value)
        assertTrue(chip())
    }

    @Test
    fun `a pasted chip does not come back`() {
        copy("نشانی خانه")
        kb.buttons(kb.topBar.view).first { kb.name(it).startsWith(tr("چسباندن", "Paste")) }.performClick()
        kb.idle(500)
        repeat("نشانی خانه".length) { kb.backspace() }
        kb.idle(500)
        assertFalse(chip())
    }
}
