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
 * German pack (13 Dec 2026, recipe addons/languages/ADDING_A_LANGUAGE.md): registered through its pack, off until
 * switched on, listed as a switchable language, its layout has the language's letters (on a key or on its long press),
 * and its dictionary is registered.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = MirzaBackspaceTest.TestApp::class, qualifiers = "w411dp-h891dp-mdpi")
class MirzaGermanKeyboardTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun `the German keyboard is registered, off by default, with the German letters`() {
        val factory = AnyApplication.getKeyboardFactory(context)
        val kb = factory.getAddOnById(MirzaFullKeyboardApp.GERMAN_KEYBOARD_ID)
        assertNotNull("the pack's keyboard is registered", kb)
        assertEquals("de", kb!!.keyboardLocale)
        assertFalse("off until switched on", factory.isAddOnEnabled(MirzaFullKeyboardApp.GERMAN_KEYBOARD_ID))

        val keyboard = kb.createKeyboard(Keyboard.KEYBOARD_ROW_MODE_NORMAL)!!
        keyboard.loadKeyboard(app.getmirza.keyboard.full.bench.PersianTypingBench.PHONE)
        val keys = keyboard.keys
        val reachable = keys.map { it.primaryCode }.toMutableSet()
        keys.forEach { k -> k.popupCharacters?.forEach { reachable.add(it.code) } }
        for (c in "abcdefghijklmnopqrstuvwxyzäöüß") assertTrue("letter $c is on a key or its long press", c.code in reachable)
        // QWERTZ: z is on the top row, y on the bottom row.
        assertTrue(keys.first { it.primaryCode == 'z'.code }.y < keys.first { it.primaryCode == 'y'.code }.y)
    }

    @Test
    fun `German is a switchable language and no longer coming soon`() {
        assertTrue(MirzaLanguages.ALL.any { it.id == MirzaFullKeyboardApp.GERMAN_KEYBOARD_ID && it.englishName == "German" })
        assertFalse(MirzaRequestedLanguages.ALL.any { it.first == "de" })
        val fa = MirzaFullKeyboardApp.PERSIAN_KEYBOARD_ID
        val me = MirzaFullKeyboardApp.GERMAN_KEYBOARD_ID
        assertFalse(MirzaLanguages.canTurnOff(fa, listOf(fa)))
        assertTrue(MirzaLanguages.canTurnOff(fa, listOf(fa, me)))
    }

    @Test
    fun `the German dictionary is registered for the de locale`() {
        val dicts = AnyApplication.getExternalDictionaryFactory(context).allAddOns
        assertTrue(dicts.any { it.id == "2b0e4778-f743-4da8-b669-144b3cfe4999" && it.language == "de" })
    }
}
