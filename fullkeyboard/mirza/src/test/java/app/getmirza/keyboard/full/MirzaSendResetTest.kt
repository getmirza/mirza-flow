package app.getmirza.keyboard.full

import android.view.inputmethod.EditorInfo
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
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
 * Owner, 19 Dec 2026 (as Samsung's keyboard): on a symbols or numbers page, the app's own Send button empties the field;
 * the letters come back. The keyboard's own Enter already does this (MirzaOwner28bTest).
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaSendResetTest {
    private val kb = KeyboardHarness()

    @Before
    fun setUp() {
        Keyboard.sMirzaNumberRowShown = true
        kb.start()
    }

    @After
    fun tearDown() = kb.stop()

    private fun letters() = 'ص'.code in kb.service.keys().keys.map { it.primaryCode }

    private fun onSymbolsWith(text: String) {
        kb.type(text)
        kb.press(KeyCodes.MODE_SYMBOLS)
        assertFalse("on the symbols page", letters())
    }

    @Test
    fun `the app's Send button that empties the field brings the letters back from a symbols page`() {
        onSymbolsWith("سلام خوبی")
        kb.field.appReplace("")
        kb.settle()
        assertTrue("the letters are back", letters())
    }

    @Test
    fun `Send that clears the field and restarts the input (Bale, Telegram) brings the letters back`() {
        onSymbolsWith("سلام خوبی")
        kb.field.appReplace("")
        kb.reopen()
        kb.settle()
        kb.idle()
        assertTrue("the letters are back", letters())
    }

    @Test
    fun `an empty field opened afresh on a symbols page starts on the letters (ChatGPT hides the keyboard on Send)`() {
        onSymbolsWith("سلام")
        kb.closeAndOpen()
        kb.field.appReplace("")
        kb.reopen()
        kb.settle()
        kb.idle()
        assertTrue("the letters", letters())
    }

    @Test
    fun `deleting the text with backspace keeps the symbols page`() {
        onSymbolsWith("سل")
        kb.press(KeyCodes.DELETE)
        kb.press(KeyCodes.DELETE)
        kb.settle()
        assertFalse("still the symbols page", letters())
    }

    @Test
    fun `an app that changes the text without emptying it keeps the symbols page`() {
        onSymbolsWith("سلام خوبی")
        kb.field.appReplace("سلام")
        kb.settle()
        assertFalse(letters())
    }

    @Test
    fun `a number pad stays when the field is emptied`() {
        kb.open(EditorInfo().apply { packageName = "com.example.bank"; inputType = EditorInfo.TYPE_CLASS_PHONE })
        val pad = kb.service.keys().keyboardId
        kb.press('1'.code)
        kb.press('2'.code)
        kb.field.appReplace("")
        kb.settle()
        assertEquals("the phone pad stays", pad, kb.service.keys().keyboardId)
    }
}
