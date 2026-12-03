package app.getmirza.keyboard.full

import android.view.inputmethod.EditorInfo
import app.getmirza.qalam.tr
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
 * Owner, 28 Nov, second voice message (from Samsung's keyboard, which he is used to): "after a question mark at the end
 * of a word, Enter brings it back to the base letters; that feels good". On the real service and its real top bar.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaOwner28bTest {
    private val kb = KeyboardHarness()

    @Before
    fun setUp() {
        Keyboard.sMirzaNumberRowShown = true
        kb.start()
    }

    @After
    fun tearDown() = kb.stop()

    private fun codes() = kb.service.keys().keys.map { it.primaryCode }
    private fun letters() = 'ص'.code in codes()

    @Test
    fun `Enter on a symbols page writes the line and brings the letters back`() {
        kb.type("خوبی")
        kb.press(KeyCodes.MODE_SYMBOLS)
        assertFalse("on the symbols page", letters())
        kb.press('؟'.code)
        kb.press(KeyCodes.ENTER)
        assertTrue("the letters are back: ${kb.service.keys().keyboardId}", letters())
        assertTrue("the question mark was written: ${kb.field.value}", kb.field.value.startsWith("خوبی؟"))
    }

    @Test
    fun `Enter on the letters stays on the letters`() {
        kb.type("سلام")
        kb.press(KeyCodes.ENTER)
        assertTrue(letters())
    }

    @Test
    fun `a number pad stays after Enter`() {
        kb.open(EditorInfo().apply { packageName = "com.example.bank"; inputType = EditorInfo.TYPE_CLASS_PHONE })
        val pad = kb.service.keys().keyboardId
        kb.press('1'.code)
        kb.press(KeyCodes.ENTER)
        assertEquals("the phone pad stays", pad, kb.service.keys().keyboardId)
    }

    @Test
    fun `the code page stays after Enter, for the next line of code, and it opens from the three dots`() {
        kb.tap(kb.topBar.view, tr("بیشتر", "More"))
        kb.tap(kb.topBar.view, tr("صفحه‌ی کد", "Code page"))
        val page = kb.service.keys().keyboardId
        assertEquals("the code page is open", com.anysoftkeyboard.keyboards.KeyboardSwitcher.MIRZA_CODE_PAGE_ID, page)
        kb.press(KeyCodes.ENTER)
        assertEquals("still the code page", page, kb.service.keys().keyboardId)
    }
}
