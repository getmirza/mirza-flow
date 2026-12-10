package app.getmirza.keyboard.full

import android.view.inputmethod.EditorInfo
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.keyboards.Keyboard
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * A held backspace on text the person typed with the keys (O27D review 1): the word in progress and the strip after
 * the word steps, and a parenthesis whose direction mark the keyboard itself wrote (keyboard/PARENTHESES.md rule 4).
 * [MirzaHeldBackspaceTest] has the rhythm and the word rule on text the app put in the field.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaHeldBackspaceTypedTest {
    private val kb = KeyboardHarness()
    private val rlm = '‏'

    @Before
    fun setUp() {
        Keyboard.sMirzaNumberRowShown = true
        MirzaParenByKey.set(androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>(), true) // these cases are the shape rule (case 14); the default is by meaning since 10 Dec
        MirzaSymbolStore.resetForTests()
        kb.start()
    }

    @After
    fun tearDown() {
        kb.stop()
        MirzaSymbolStore.resetForTests()
    }

    private fun key() = kb.service.onKey(
        KeyCodes.DELETE, kb.service.keys().keys.firstOrNull { it.primaryCode == KeyCodes.DELETE }, 0, intArrayOf(KeyCodes.DELETE), true,
    )

    /** The finger goes down on the delete key and stays: the keys view's own rhythm, until the field holds [text]. */
    private fun holdDownTo(text: String): List<String> {
        val seen = mutableListOf<String>()
        kb.service.onPress(KeyCodes.DELETE)
        key(); seen += kb.field.value
        kb.idle(350)
        return seen + keepHoldingTo(text)
    }

    /** The hold goes on until the field holds [text]. Returns the field after every repeat. */
    private fun keepHoldingTo(text: String): List<String> {
        val seen = mutableListOf<String>()
        while (kb.field.value != text) {
            assertTrue("the hold never left «$text» in the field: ${seen.distinct()}", seen.size < 300)
            key(); seen += kb.field.value
            kb.idle(50)
        }
        return seen
    }

    private fun lift() {
        kb.service.onRelease(KeyCodes.DELETE)
        kb.idle()
    }

    private fun language() = kb.service.keys().defaultDictionaryLocale.orEmpty().take(2)

    private fun letters(code: String) {
        repeat(4) { if (language() != code) kb.press(KeyCodes.MODE_ALPHABET) }
        assertEquals(code, language())
    }

    /**
     * The opening parenthesis from the Persian symbols page: the key labelled «(» (owner, 4 Dec: each key writes what
     * its label means; before, the key that showed «)» opened). As MirzaParenthesesTest.
     */
    private fun open() {
        kb.press(KeyCodes.MODE_SYMBOLS)
        val key = kb.service.keys().keys.first { it.label?.toString() == "(" }
        kb.press(key.primaryCode)
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
    }

    private fun message() = EditorInfo().apply {
        packageName = "com.example.notes"
        inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_FLAG_MULTI_LINE
        imeOptions = EditorInfo.IME_FLAG_NO_ENTER_ACTION
    }

    /** What the person sees of the engine's state: the strip, the underlined word, and the word the engine composes. */
    private fun shown() = Triple(kb.service.strip(), kb.field.composingText, kb.service.typedNow())

    @Test
    fun `typed letters, then a hold - no word in progress is left, and the strip refills for the word the hold ends on`() {
        // The first open is voice; the engine takes up the word at the cursor only while its keys are shown.
        if (kb.voiceView.visibility == android.view.View.VISIBLE) kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard"))
        kb.putOnScreen()
        val tail = "! abcdefghij"
        kb.type("سلام دنیا$tail")
        // What single backspaces leave: the engine takes up the word the cursor lands on.
        repeat(tail.length) { kb.backspace() }
        assertEquals("سلام دنیا", kb.field.value)
        val afterTaps = shown()
        assertEquals("single backspaces take up the word at the cursor", "دنیا", afterTaps.second)
        assertTrue("and the strip has words for it: ${afterTaps.first}", afterTaps.first.isNotEmpty())

        kb.type(tail)
        assertEquals("abcdefghij", kb.service.typedNow())
        // The hold: eight letters, then the rest of the word in one step.
        holdDownTo("سلام دنیا! ")
        assertEquals("no word in progress after a word step", "", kb.service.typedNow())
        assertEquals("no underlined text is left", "", kb.field.composingText)
        assertTrue("nothing is offered for the letters that are gone: ${kb.service.strip()}", kb.service.strip().none { it.startsWith("ab") })
        keepHoldingTo("سلام دنیا")
        lift()
        assertEquals("the same strip and word as after single backspaces", afterTaps, shown())
    }

    @Test
    fun `a hold takes the keyboard's own mark with its parenthesis when a space follows it`() {
        kb.open(message())
        letters("fa"); kb.type("سلام"); kb.press(KeyCodes.ENTER)
        open(); letters("en"); kb.type("h"); kb.backspace()
        assertEquals("سلام\n$rlm)", kb.field.value)
        kb.type(" abcdefghij")
        val seen = holdDownTo("سلام\n")
        lift()
        assertTrue("the mark never stood alone before the cursor: ${seen.distinct()}", seen.none { it.endsWith(rlm) })
    }

    @Test
    fun `a hold takes the keyboard's own mark with its parenthesis after the word in it`() {
        kb.open(message())
        letters("fa"); kb.type("سلام"); kb.press(KeyCodes.ENTER)
        open(); letters("en"); kb.type("hello abcdefghij")
        assertEquals("سلام\n$rlm)hello abcdefghij", kb.field.value)
        val seen = holdDownTo("سلام\n")
        lift()
        assertTrue("the word went, then the parenthesis with its mark: ${seen.distinct()}", "سلام\n$rlm)" in seen)
        assertTrue("the mark never stood alone before the cursor: ${seen.distinct()}", seen.none { it.endsWith(rlm) })
    }
}
