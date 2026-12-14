package app.getmirza.keyboard.full

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.keyboards.Keyboard
import com.menny.android.anysoftkeyboard.AnyApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Azerbaijani pack (13 Dec 2026, recipe addons/languages/ADDING_A_LANGUAGE.md): registered through its pack, off until
 * switched on, listed as a switchable language, its layout has the language's letters (on a key or on its long press),
 * and its dictionary is registered.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = MirzaBackspaceTest.TestApp::class, qualifiers = "w411dp-h891dp-mdpi")
class MirzaAzerbaijaniKeyboardTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun `the Azerbaijani keyboard is registered, off by default, with the Azerbaijani letters`() {
        val factory = AnyApplication.getKeyboardFactory(context)
        val kb = factory.getAddOnById(MirzaFullKeyboardApp.AZERBAIJANI_KEYBOARD_ID)
        assertNotNull("the pack's keyboard is registered", kb)
        assertEquals("az", kb!!.keyboardLocale)
        assertFalse("off until switched on", factory.isAddOnEnabled(MirzaFullKeyboardApp.AZERBAIJANI_KEYBOARD_ID))

        val keyboard = kb.createKeyboard(Keyboard.KEYBOARD_ROW_MODE_NORMAL)!!
        keyboard.loadKeyboard(app.getmirza.keyboard.full.bench.PersianTypingBench.PHONE)
        val keys = keyboard.keys
        val reachable = keys.map { it.primaryCode }.toMutableSet()
        keys.forEach { k -> k.popupCharacters?.forEach { reachable.add(it.code) } }
        for (c in "abcdefghijklmnopqrstuvxyzəıöüçşğ") assertTrue("letter $c is on a key or its long press", c.code in reachable)
        // Azerbaijani: shift of i is İ, shift of ı is I (same rule as Turkish).
        assertEquals('İ'.code, keys.first { it.primaryCode == 'i'.code }.getCodeAtIndex(0, true))
        assertEquals('I'.code, keys.first { it.primaryCode == 'ı'.code }.getCodeAtIndex(0, true))
    }

    @Test
    fun `Azerbaijani is a switchable language and no longer coming soon`() {
        assertTrue(MirzaLanguages.ALL.any { it.id == MirzaFullKeyboardApp.AZERBAIJANI_KEYBOARD_ID && it.englishName == "Azerbaijani" })
        assertFalse(MirzaRequestedLanguages.ALL.any { it.first == "az" })
        val fa = MirzaFullKeyboardApp.PERSIAN_KEYBOARD_ID
        val me = MirzaFullKeyboardApp.AZERBAIJANI_KEYBOARD_ID
        assertFalse(MirzaLanguages.canTurnOff(fa, listOf(fa)))
        assertTrue(MirzaLanguages.canTurnOff(fa, listOf(fa, me)))
    }

    @Test
    fun `the Azerbaijani dictionary is registered for the az locale`() {
        val dicts = AnyApplication.getExternalDictionaryFactory(context).allAddOns
        assertTrue(dicts.any { it.id == "2e503258-aa7c-4d20-87e0-1d366d597eb5" && it.language == "az" })
    }
}
