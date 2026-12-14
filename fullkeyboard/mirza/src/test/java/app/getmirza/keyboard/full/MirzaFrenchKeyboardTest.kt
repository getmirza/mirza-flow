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
 * French pack (13 Dec 2026, recipe addons/languages/ADDING_A_LANGUAGE.md): registered through its pack, off until
 * switched on, listed as a switchable language, its layout has the language's letters (on a key or on its long press),
 * and its dictionary is registered.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = MirzaBackspaceTest.TestApp::class, qualifiers = "w411dp-h891dp-mdpi")
class MirzaFrenchKeyboardTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun `the French keyboard is registered, off by default, with the French letters`() {
        val factory = AnyApplication.getKeyboardFactory(context)
        val kb = factory.getAddOnById(MirzaFullKeyboardApp.FRENCH_KEYBOARD_ID)
        assertNotNull("the pack's keyboard is registered", kb)
        assertEquals("fr", kb!!.keyboardLocale)
        assertFalse("off until switched on", factory.isAddOnEnabled(MirzaFullKeyboardApp.FRENCH_KEYBOARD_ID))

        val keyboard = kb.createKeyboard(Keyboard.KEYBOARD_ROW_MODE_NORMAL)!!
        keyboard.loadKeyboard(app.getmirza.keyboard.full.bench.PersianTypingBench.PHONE)
        val keys = keyboard.keys
        val reachable = keys.map { it.primaryCode }.toMutableSet()
        keys.forEach { k -> k.popupCharacters?.forEach { reachable.add(it.code) } }
        for (c in "abcdefghijklmnopqrstuvwxyzéèêàçùâîôûëïœæ") assertTrue("letter $c is on a key or its long press", c.code in reachable)
        // AZERTY: a is above q, and m sits on the second row, not the third.
        assertTrue(keys.first { it.primaryCode == 'a'.code }.y < keys.first { it.primaryCode == 'q'.code }.y)
        assertEquals(keys.first { it.primaryCode == 'q'.code }.y, keys.first { it.primaryCode == 'm'.code }.y)
    }

    @Test
    fun `French is a switchable language and no longer coming soon`() {
        assertTrue(MirzaLanguages.ALL.any { it.id == MirzaFullKeyboardApp.FRENCH_KEYBOARD_ID && it.englishName == "French" })
        assertFalse(MirzaRequestedLanguages.ALL.any { it.first == "fr" })
        val fa = MirzaFullKeyboardApp.PERSIAN_KEYBOARD_ID
        val me = MirzaFullKeyboardApp.FRENCH_KEYBOARD_ID
        assertFalse(MirzaLanguages.canTurnOff(fa, listOf(fa)))
        assertTrue(MirzaLanguages.canTurnOff(fa, listOf(fa, me)))
    }

    @Test
    fun `the French dictionary is registered for the fr locale`() {
        val dicts = AnyApplication.getExternalDictionaryFactory(context).allAddOns
        assertTrue(dicts.any { it.id == "8fcc6e02-e791-4845-b867-7896852be300" && it.language == "fr" })
    }
}
