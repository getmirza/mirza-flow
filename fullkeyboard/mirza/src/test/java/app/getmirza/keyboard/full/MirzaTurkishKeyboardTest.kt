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
 * Turkish pilot (13 Dec 2026, recipe addons/languages/ADDING_A_LANGUAGE.md): the Turkish keyboard is registered through
 * its pack, is off until switched on, is listed as a switchable language, and its layout has the Turkish letters.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = MirzaBackspaceTest.TestApp::class, qualifiers = "w411dp-h891dp-mdpi")
class MirzaTurkishKeyboardTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun `the Turkish keyboard is registered, off by default, with the Turkish letters on its keys`() {
        val factory = AnyApplication.getKeyboardFactory(context)
        val tr = factory.getAddOnById(MirzaFullKeyboardApp.TURKISH_KEYBOARD_ID)
        assertNotNull("the pack's keyboard is registered", tr)
        assertEquals("tr", tr!!.keyboardLocale)
        assertFalse("off until switched on", factory.isAddOnEnabled(MirzaFullKeyboardApp.TURKISH_KEYBOARD_ID))

        val keyboard = tr.createKeyboard(Keyboard.KEYBOARD_ROW_MODE_NORMAL)!!
        keyboard.loadKeyboard(app.getmirza.keyboard.full.bench.PersianTypingBench.PHONE)
        val keys = keyboard.keys
        val primary = keys.map { it.primaryCode }.toSet()
        for (c in "çğıöşü") assertTrue("key for $c in ${primary.sortedBy { it }.map { it.toChar() }}", c.code in primary)
        for (c in "abcdefghijklmnoprstuvyz") assertTrue("key for $c in ${primary.sortedBy { it }.map { it.toChar() }}", c.code in primary)
        // Turkish dotted and dotless i: shift of i is İ, shift of ı is I.
        val i = keys.first { it.primaryCode == 'i'.code }
        val dotless = keys.first { it.primaryCode == 'ı'.code }
        assertEquals('İ'.code, i.getCodeAtIndex(0, true))
        assertEquals('I'.code, dotless.getCodeAtIndex(0, true))
    }

    @Test
    fun `Turkish is a switchable language and no longer coming soon`() {
        assertTrue(MirzaLanguages.ALL.any { it.id == MirzaFullKeyboardApp.TURKISH_KEYBOARD_ID && it.englishName == "Turkish" })
        assertFalse(MirzaRequestedLanguages.ALL.any { it.first == "tr" })
        // The last-language rule still holds with Turkish in the list.
        val fa = MirzaFullKeyboardApp.PERSIAN_KEYBOARD_ID
        val tr = MirzaFullKeyboardApp.TURKISH_KEYBOARD_ID
        assertFalse(MirzaLanguages.canTurnOff(fa, listOf(fa)))
        assertTrue(MirzaLanguages.canTurnOff(fa, listOf(fa, tr)))
    }

    @Test
    fun `the Turkish dictionary is registered for the tr locale`() {
        val dicts = AnyApplication.getExternalDictionaryFactory(context).allAddOns
        assertTrue(dicts.any { it.id == "1d787aa1-07c2-4727-971b-8fcde8f7fe22" && it.language == "tr" })
    }
}
