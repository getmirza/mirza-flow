package app.getmirza.keyboard.full

import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.keyboards.Keyboard
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Owner, 17 Dec 2026: «word» + space + «.» becomes «word. »; the dots typed right after it gave «word. ..». A dot
 * right after the joined dot joins it, so space and three dots give «word...».
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaThreeDotsTest {
    private val kb = KeyboardHarness()

    @Before
    fun setUp() {
        Keyboard.sMirzaNumberRowShown = true
        kb.start()
        kb.open(kb.textField())
        kb.field.appReplace("")
        kb.idle()
    }

    @After
    fun tearDown() = kb.stop()

    @Test
    fun `space then three dots writes the three dots after the word`() {
        kb.type("سلام")
        kb.space()
        kb.press('.'.code)
        assertEquals("the first dot joins the word", "سلام. ", kb.field.value)
        kb.press('.'.code)
        kb.press('.'.code)
        assertEquals("سلام...", kb.field.value)
        kb.space()
        kb.type("خوب")
        assertEquals("سلام... خوب", kb.field.value)
    }

    @Test
    fun `one dot after a space still joins the word and keeps its space`() {
        kb.type("سلام")
        kb.space()
        kb.press('.'.code)
        kb.type("خوب")
        assertEquals("سلام. خوب", kb.field.value)
    }

    @Test
    fun `a dot after a dot and a space typed by hand stays where it is typed`() {
        kb.type("سلام")
        kb.press('.'.code)
        kb.space()
        kb.press('.'.code)
        assertEquals("a space the person typed is kept", "سلام. .", kb.field.value)
    }

    @Test
    fun `three dots typed with no space stay three dots`() {
        kb.type("سلام")
        repeat(3) { kb.press('.'.code) }
        assertEquals("سلام...", kb.field.value)
    }
}
