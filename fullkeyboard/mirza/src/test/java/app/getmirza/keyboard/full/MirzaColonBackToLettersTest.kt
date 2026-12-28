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
 * Owner, 10 Dec 2026, from Hamidi's report (typing «۲۲:۵۲» in Persian gave «۲۲:52»): the symbols page keeps its Latin
 * digits (for number fields that refuse Persian digits), and the colon brings the letters back, so the next digits come
 * from the letters' Persian number row.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaColonBackToLettersTest {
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
    fun `a time in Persian keeps Persian digits after the colon`() {
        kb.press('۲'.code)
        kb.press('۲'.code)
        kb.press(KeyCodes.MODE_SYMBOLS)
        assertFalse("on the symbols page", letters())
        assertTrue("the symbols page has a colon key", ':'.code in codes())
        kb.press(':'.code)
        assertTrue("the letters are back after the colon: ${kb.service.keys().keyboardId}", letters())
        kb.press('۵'.code)
        kb.press('۲'.code)
        assertEquals("۲۲:۵۲", kb.field.value.trim())
    }

    @Test
    fun `a colon after a word keeps the symbols page, for a smiley or a list`() {
        kb.type("نکته")
        kb.press(KeyCodes.MODE_SYMBOLS)
        kb.press(':'.code)
        assertFalse("still on the symbols page", letters())
    }

    @Test
    fun `without the number row a colon keeps the symbols page and its digits`() {
        kb.stop()
        Keyboard.sMirzaNumberRowShown = false
        kb.start()
        kb.press(KeyCodes.MODE_SYMBOLS)
        kb.press('2'.code)
        kb.press(':'.code)
        assertFalse("still on the symbols page", letters())
    }

    @Test
    fun `other symbols keep the symbols page`() {
        kb.press(KeyCodes.MODE_SYMBOLS)
        kb.press('+'.code)
        assertFalse("still on the symbols page", letters())
    }

    @Test
    fun `a number pad stays after a colon`() {
        kb.open(EditorInfo().apply { packageName = "com.example.bank"; inputType = EditorInfo.TYPE_CLASS_PHONE })
        val pad = kb.service.keys().keyboardId
        kb.press(':'.code)
        assertEquals("the phone pad stays", pad, kb.service.keys().keyboardId)
    }

    @Test
    fun `a range in Persian keeps Persian digits after the dash`() {
        // Owner, 17 Dec 2026: «۲-3» came out mixed.
        kb.press('۲'.code)
        kb.press(KeyCodes.MODE_SYMBOLS)
        assertTrue("the symbols page has a dash key", '-'.code in codes())
        kb.press('-'.code)
        assertTrue("the letters are back after the dash: ${kb.service.keys().keyboardId}", letters())
        kb.press('۵'.code)
        assertEquals("۲-۵", kb.field.value.trim())
    }

    @Test
    fun `a dash with no digit before it keeps the symbols page, for a minus or a list`() {
        kb.press(KeyCodes.MODE_SYMBOLS)
        kb.press('-'.code)
        assertFalse("still on the symbols page", letters())
    }
}
