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
 * Russian pack (13 Dec 2026, recipe addons/languages/ADDING_A_LANGUAGE.md): registered through its pack, off until
 * switched on, listed as a switchable language, its layout has the language's letters (on a key or on its long press),
 * and its dictionary is registered.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = MirzaBackspaceTest.TestApp::class, qualifiers = "w411dp-h891dp-mdpi")
class MirzaRussianKeyboardTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun `the Russian keyboard is registered, off by default, with the Russian letters`() {
        val factory = AnyApplication.getKeyboardFactory(context)
        val kb = factory.getAddOnById(MirzaFullKeyboardApp.RUSSIAN_KEYBOARD_ID)
        assertNotNull("the pack's keyboard is registered", kb)
        assertEquals("ru", kb!!.keyboardLocale)
        assertFalse("off until switched on", factory.isAddOnEnabled(MirzaFullKeyboardApp.RUSSIAN_KEYBOARD_ID))

        val keyboard = kb.createKeyboard(Keyboard.KEYBOARD_ROW_MODE_NORMAL)!!
        keyboard.loadKeyboard(app.getmirza.keyboard.full.bench.PersianTypingBench.PHONE)
        val keys = keyboard.keys
        val reachable = keys.map { it.primaryCode }.toMutableSet()
        keys.forEach { k -> k.popupCharacters?.forEach { reachable.add(it.code) } }
        for (c in "абвгдежзийклмнопрстуфхцчшщъыьэюяё") assertTrue("letter $c is on a key or its long press", c.code in reachable)
        // ЙЦУКЕН: й is the first letter of the top row.
        assertTrue(keys.first { it.primaryCode == 'й'.code }.y < keys.first { it.primaryCode == 'ф'.code }.y)
    }

    @Test
    fun `Russian is a switchable language and no longer coming soon`() {
        assertTrue(MirzaLanguages.ALL.any { it.id == MirzaFullKeyboardApp.RUSSIAN_KEYBOARD_ID && it.englishName == "Russian" })
        assertFalse(MirzaRequestedLanguages.ALL.any { it.first == "ru" })
        val fa = MirzaFullKeyboardApp.PERSIAN_KEYBOARD_ID
        val me = MirzaFullKeyboardApp.RUSSIAN_KEYBOARD_ID
        assertFalse(MirzaLanguages.canTurnOff(fa, listOf(fa)))
        assertTrue(MirzaLanguages.canTurnOff(fa, listOf(fa, me)))
    }

    @Test
    fun `the Russian dictionary is registered for the ru locale`() {
        val dicts = AnyApplication.getExternalDictionaryFactory(context).allAddOns
        assertTrue(dicts.any { it.id == "89d42082-fed0-44cc-8532-924cc5434b79" && it.language == "ru" })
    }
}
