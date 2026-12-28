package app.getmirza.keyboard.full

import android.view.KeyEvent
import com.anysoftkeyboard.api.KeyCodes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spec پ۱۶, پ۱۷: the key a character stands for with Ctrl or Alt, the one-shot modifiers, and the per-app choice. */
class MirzaCodeKeysTest {
    private fun stroke(c: Char) = MirzaCodeKeys.stroke(c.code)!!.let { it.keyCode to it.shift }

    @Test
    fun everyPrintableAsciiCharacterHasItsKeyOfAPcKeyboard() {
        for (c in ' '..'~') assertTrue("$c", MirzaCodeKeys.stroke(c.code) != null)
        assertEquals(KeyEvent.KEYCODE_C to false, stroke('c'))
        assertEquals(KeyEvent.KEYCODE_C to true, stroke('C'))
        assertEquals(KeyEvent.KEYCODE_7 to false, stroke('7'))
        assertEquals(KeyEvent.KEYCODE_7 to true, stroke('&'))
        assertEquals(KeyEvent.KEYCODE_LEFT_BRACKET to true, stroke('{'))
        assertEquals(KeyEvent.KEYCODE_BACKSLASH to true, stroke('|'))
        assertEquals(KeyEvent.KEYCODE_GRAVE to true, stroke('~'))
        assertEquals(KeyEvent.KEYCODE_SLASH to true, stroke('?'))
        assertEquals(KeyEvent.KEYCODE_MINUS to false, stroke('-'))
        assertEquals(KeyEvent.KEYCODE_DPAD_LEFT, MirzaCodeKeys.stroke(KeyCodes.ARROW_LEFT)!!.keyCode)
        assertEquals(KeyEvent.KEYCODE_TAB, MirzaCodeKeys.stroke(KeyCodes.TAB)!!.keyCode)
        assertEquals(KeyEvent.KEYCODE_DEL, MirzaCodeKeys.stroke(KeyCodes.DELETE)!!.keyCode)
    }

    @Test
    fun persianLettersAndDigitsStandOnTheKeysOfThePersianPcKeyboard() {
        for ((persian, latin) in listOf('ز' to 'c', 'ر' to 'v', 'ط' to 'x', 'ظ' to 'z', 'ش' to 'a', 'س' to 's', 'ض' to 'q', 'پ' to 'm'))
            assertEquals("$persian", stroke(latin), stroke(persian))
        assertEquals(KeyEvent.KEYCODE_5 to false, stroke('۵'))
    }

    @Test
    fun aCharacterNoPcKeyTypesAndAPageKeyHaveNoStroke() {
        assertNull(MirzaCodeKeys.stroke('€'.code))
        assertNull(MirzaCodeKeys.stroke('²'.code))
        assertNull(MirzaCodeKeys.stroke(KeyCodes.MODE_SYMBOLS))
        assertNull(MirzaCodeKeys.stroke(KeyCodes.SHIFT))
        assertNull(MirzaCodeKeys.stroke(0x1F600))
    }

    @Test
    fun modifiersArmByATapDisarmByASecondAndClearTogether() {
        val m = MirzaModifiers()
        assertFalse(m.armed)
        assertEquals(0, m.meta)
        m.toggle(MirzaCodeKeys.CTRL)
        assertTrue(m.meta and KeyEvent.META_CTRL_ON != 0 && m.meta and KeyEvent.META_ALT_ON == 0)
        m.toggle(MirzaCodeKeys.ALT)
        assertTrue(m.meta and KeyEvent.META_CTRL_ON != 0 && m.meta and KeyEvent.META_ALT_ON != 0)
        m.toggle(MirzaCodeKeys.CTRL)
        assertTrue(m.armed && !m.ctrl && m.alt)
        assertTrue(m.clear())
        assertFalse(m.armed)
        assertFalse(m.clear())
    }

    @Test
    fun theChoicePerAppIsKeptAcrossAnEncodeAndLoadAndTheOldestGoesFirst() {
        val mode = MirzaCodeMode()
        assertNull(mode.choice("com.termux"))
        mode.set("com.termux", true)
        mode.set("org.connectbot", false)
        mode.set("", true)
        val again = MirzaCodeMode().apply { load(mode.encode()) }
        assertEquals(true, again.choice("com.termux"))
        assertEquals(false, again.choice("org.connectbot"))
        assertNull(again.choice(""))
        assertNull(again.choice("com.example"))
        repeat(MirzaCodeMode.MAX_APPS) { again.set("app$it", true) }
        assertNull("the oldest choice went", again.choice("com.termux"))
        assertEquals(true, again.choice("app0"))
    }

    @Test
    fun terminalAppsAreKnownByPackageOnly() {
        for (p in listOf("com.termux", "com.sonelli.juicessh", "org.connectbot")) assertTrue(p, MirzaCodeMode.isTerminal(p))
        assertFalse(MirzaCodeMode.isTerminal("com.example.notes"))
        assertFalse(MirzaCodeMode.isTerminal("com.termux.evil"))
    }

    /** Owner, 14 Dec 2026: Ctrl+A, C, X, V are the app's menu actions in a text field, key events in a terminal. */
    @Test
    fun `Ctrl and a letter is a menu action only in a text field and only with Ctrl alone`() {
        assertEquals(EditAction.SELECT_ALL, MirzaCodeKeys.shortcut(KeyEvent.KEYCODE_A, ctrl = true, alt = false, shift = false, rawField = false))
        assertEquals(EditAction.COPY, MirzaCodeKeys.shortcut(KeyEvent.KEYCODE_C, true, false, false, false))
        assertEquals(EditAction.CUT, MirzaCodeKeys.shortcut(KeyEvent.KEYCODE_X, true, false, false, false))
        assertEquals(EditAction.PASTE, MirzaCodeKeys.shortcut(KeyEvent.KEYCODE_V, true, false, false, false))
        org.junit.Assert.assertNull("terminal", MirzaCodeKeys.shortcut(KeyEvent.KEYCODE_C, true, false, false, true))
        org.junit.Assert.assertNull("Ctrl+Shift+C", MirzaCodeKeys.shortcut(KeyEvent.KEYCODE_C, true, false, true, false))
        org.junit.Assert.assertNull("Ctrl+Alt+C", MirzaCodeKeys.shortcut(KeyEvent.KEYCODE_C, true, true, false, false))
        org.junit.Assert.assertNull("Ctrl+S", MirzaCodeKeys.shortcut(KeyEvent.KEYCODE_S, true, false, false, false))
        org.junit.Assert.assertNull("no Ctrl", MirzaCodeKeys.shortcut(KeyEvent.KEYCODE_C, false, false, false, false))
    }
}
