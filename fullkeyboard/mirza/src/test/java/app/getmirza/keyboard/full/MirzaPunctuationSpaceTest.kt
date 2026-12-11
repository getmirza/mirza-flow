package app.getmirza.keyboard.full

import android.view.View
import app.getmirza.qalam.AppLanguage
import app.getmirza.qalam.Lang
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.keyboards.Keyboard
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Bug #4 (owner, 7 Dec 2026): punctuation typed after a space (such as «سلام » + «.» or «،» or «؟» or «؛») attaches
 * to the preceding word cleanly («سلام. »), and an extra trailing space right after («اسپیس نقطه اسپیس») does not
 * leave two spaces; repeated end punctuation («سلام. » + «.») and code mode are not rewritten.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaPunctuationSpaceTest {
    private val kb = KeyboardHarness()

    @Before
    fun setUp() {
        Keyboard.sMirzaNumberRowShown = false
        AppLanguage.current = Lang.FA
        MirzaSymbolStore.resetForTests()
        MirzaCodeModeStore.resetForTests()
        kb.start(mapOf("سل" to "سلام"))
        if (kb.voiceView.visibility == View.VISIBLE) kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard"))
    }

    @After
    fun tearDown() = kb.stop()

    private fun language() = kb.service.keys().defaultDictionaryLocale.orEmpty().take(2)

    private fun switchTo(target: String) {
        repeat(4) { if (language() != target) kb.press(KeyCodes.MODE_ALPHABET) }
        assertEquals(target, language())
    }

    private fun clearField() {
        kb.field.appReplace("", 0)
        kb.idle()
    }

    @Test
    fun `persian and english punctuation after space attaches to the word and adds one space`() {
        switchTo("fa")
        for (p in listOf('،', '؟', '؛', '.')) {
            clearField()
            kb.type("سلام")
            kb.space()
            kb.press(p.code)
            assertEquals("Persian punctuation $p", "سلام$p ", kb.field.value)
        }

        switchTo("en")
        for (p in listOf('.', ',', '!', '?', ';')) {
            clearField()
            kb.type("hello")
            kb.space()
            kb.press(p.code)
            assertEquals("English punctuation $p", "hello$p ", kb.field.value)
        }

        // Colon stays separated after a space so emoticons («:)») and emoji tag search work.
        clearField()
        kb.type("hello")
        kb.space()
        kb.press(':'.code)
        assertEquals("hello :", kb.field.value)

        // An opening bracket stays after a typed space; a closing one joins the word (owner, 11 Dec 2026).
        clearField()
        kb.type("سلام")
        kb.space()
        kb.press('('.code)
        assertEquals("English keys: the key «(» writes U+0028", "سلام (", kb.field.value)
        switchTo("fa")
        clearField()
        kb.type("سلام")
        kb.space()
        kb.press(')'.code)
        assertEquals("a closing bracket after a typed space joins the word", "سلام) ", kb.field.value)
    }

    @Test
    fun `a closing parenthesis joins the word whenever a space is before the cursor, as a comma does`() {
        // Owner, 11 Dec 2026: the text decides, not whether the last key was the space key.
        switchTo("fa")
        kb.field.appReplace("سلام ")
        kb.idle()
        kb.press(')'.code)
        assertEquals("سلام) ", kb.field.value)
        kb.space()
        assertEquals("no second space right after the swap", "سلام) ", kb.field.value)
        kb.press('،'.code)
        assertEquals("a comma still joins after it", "سلام)، ", kb.field.value)

        kb.field.appReplace("(واقعا؟ ")
        kb.idle()
        kb.press(')'.code)
        assertEquals("(واقعا؟) ", kb.field.value)

        kb.field.appReplace("سلام :")
        kb.idle()
        kb.press(')'.code)
        assertEquals("a smiley is not touched", "سلام :)", kb.field.value)
    }

    @Test
    fun `a closing bracket typed after a typed space stays after it`() {
        // Report A (owner, 9 Dec 2026), for every closing bracket: «]» is a sentence separator too (review of b4cc47af).
        switchTo("fa")
        for (p in listOf(']', '}', '»')) {
            clearField()
            kb.type("سلام")
            kb.space()
            kb.press(p.code)
            assertEquals("Persian keys $p", "سلام $p", kb.field.value)
        }
        switchTo("en")
        for (p in listOf(']', '}', '»')) {
            clearField()
            kb.type("hello")
            kb.space()
            kb.press(p.code)
            assertEquals("English keys $p", "hello $p", kb.field.value)
        }
    }

    @Test
    fun `space then period then space keeps only one trailing space`() {
        switchTo("fa")
        kb.type("سلام")
        kb.space()
        kb.press('.'.code)
        kb.space()
        assertEquals("سلام. ", kb.field.value)
        kb.type("خوبی")
        assertEquals("سلام. خوبی", kb.field.value)

        // After the 1.5s absorb window, a deliberate space is preserved.
        clearField()
        kb.type("سلام")
        kb.space()
        kb.press('.'.code)
        kb.idle(1600)
        kb.space()
        assertEquals("سلام.  ", kb.field.value)

        // Picking a strip word or onText clears the duplicate-space window so a following Space stays.
        clearField()
        kb.type("سلام")
        kb.space()
        kb.press('.'.code)
        kb.service.onText(null, "خوب")
        kb.space()
        assertEquals("سلام. خوب ", kb.field.value)
    }

    @Test
    fun `picking a suggestion then typing punctuation attaches to the word`() {
        switchTo("fa")
        kb.type("سل")
        kb.pick("سلام")
        assertEquals("سلام ", kb.field.value)
        kb.press('،'.code)
        assertEquals("سلام، ", kb.field.value)

        // Also when reopening onto text ending in a space (no recent space-key timestamp).
        clearField()
        kb.field.appReplace("سلام ", 5)
        kb.closeAndOpen()
        kb.press('.'.code)
        assertEquals("سلام. ", kb.field.value)
    }

    @Test
    fun `period after an already punctuated space does not merge into two periods`() {
        switchTo("fa")
        kb.type("سلام. ")
        kb.press('.'.code)
        assertEquals("سلام. .", kb.field.value)

        clearField()
        kb.type("سلام")
        kb.space()
        kb.press('.'.code)
        kb.space()
        kb.press('.'.code)
        assertEquals("سلام. .", kb.field.value)
    }

    @Test
    fun `code mode leaves space before punctuation as typed`() {
        switchTo("en")
        kb.press(KeyCodes.MODE_SYMBOLS)
        kb.tap(kb.topBar.view, tr("بیشتر", "More"))
        kb.tap(kb.topBar.view, tr("صفحه‌ی کد", "Code page"))

        // Directly on the code page (codePageOpen = true).
        kb.type("a")
        kb.space()
        kb.press('.'.code)
        assertEquals("a .", kb.field.value)

        // Turn on code mode (codeChoice = true) so plain separators stay active back on letters.
        clearField()
        kb.tap(kb.topBar.view, MirzaCodeChipView.name(false))
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)

        kb.type("hello")
        kb.space()
        kb.press('.'.code)
        assertEquals("hello .", kb.field.value)
        kb.space()
        assertEquals("hello . ", kb.field.value)
    }
}
