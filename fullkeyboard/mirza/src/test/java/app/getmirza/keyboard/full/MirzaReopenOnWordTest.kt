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

    /** A word the person selected, keys open (a user, 30 Dec 2026). */
    private fun select(from: Int, to: Int) {
        kb.field.setSelection(from, to)
        kb.idle(1000)
    }

    @Test
    fun `a selected whole word is offered a replacement, which takes only its place`() {
        kb.service.ownEdit("teh cat ")
        kb.idle(500)
        select(0, 3)
        assertTrue("strip ${kb.service.strip()}", "the" in kb.service.strip())
        kb.pick("the")
        assertEquals("the cat ", kb.field.value)
    }

    @Test
    fun `a part of a word, or two words, are offered nothing`() {
        kb.service.ownEdit("teh cat ")
        kb.idle(500)
        select(0, 2)
        assertFalse("the" in kb.service.strip())
        select(0, 7)
        assertFalse("the" in kb.service.strip())
    }

    @Test
    fun `typing over a selected word writes the letter in its place`() {
        kb.service.ownEdit("teh cat ")
        kb.idle(500)
        select(0, 3)
        kb.type("a")
        kb.idle(500)
        assertEquals("a cat ", kb.field.value)
        assertTrue("the new word's strip stays: ${kb.service.strip()}", kb.service.strip().isNotEmpty())
    }

    @Test
    fun `a word already selected when the keyboard opens is offered too`() {
        kb.service.ownEdit("teh cat ")
        kb.idle(500)
        kb.service.onFinishInputView(false)
        kb.idle(500)
        select(0, 3)
        kb.service.onStartInputView(kb.textField(), false)
        kb.idle(1000)
        assertTrue("strip ${kb.service.strip()}", "the" in kb.service.strip())
    }

    @Test
    fun `the misspelled mark is on only for an account that has it, and the remote switch turns it off`() {
        val prefs = app.getmirza.qalam.Prefs(context)
        fun open(): Boolean {
            kb.service.onFinishInputView(false)
            kb.service.onStartInputView(kb.textField(), false)
            kb.idle(500)
            return MirzaSpellCheck.systemMarksEnabled
        }
        try {
            assertFalse(open())
            prefs.spellMarks = true
            assertTrue(open())
            app.getmirza.qalam.RemoteFlags.values = mapOf("spell_marks" to false)
            assertFalse(open())
        } finally {
            app.getmirza.qalam.RemoteFlags.values = emptyMap()
            prefs.spellMarks = false
            MirzaSpellCheck.systemMarksEnabled = false
        }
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
