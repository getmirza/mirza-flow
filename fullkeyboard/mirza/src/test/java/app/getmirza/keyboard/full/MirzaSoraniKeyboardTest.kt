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
import java.io.File

/**
 * Kurdish (Sorani) pack (14 Dec 2026, recipe addons/languages/ADDING_A_LANGUAGE.md, right-to-left Arabic-script layout):
 * registered through its pack, off until switched on, listed as a switchable language, its layout has the language's
 * letters (on a key or on its long press) and the digit first on the top row's long press, its dictionary is registered
 * as a downloaded one, and its word list is in the download table.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = MirzaBackspaceTest.TestApp::class, qualifiers = "w411dp-h891dp-mdpi")
class MirzaSoraniKeyboardTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun `the Kurdish (Sorani) keyboard is registered, off by default, with the Kurdish (Sorani) letters`() {
        val factory = AnyApplication.getKeyboardFactory(context)
        val kb = factory.getAddOnById(MirzaFullKeyboardApp.SORANI_KEYBOARD_ID)
        assertNotNull("the pack's keyboard is registered", kb)
        assertEquals("ckb", kb!!.keyboardLocale)
        assertFalse("off until switched on", factory.isAddOnEnabled(MirzaFullKeyboardApp.SORANI_KEYBOARD_ID))

        val keyboard = kb.createKeyboard(Keyboard.KEYBOARD_ROW_MODE_NORMAL)!!
        keyboard.loadKeyboard(app.getmirza.keyboard.full.bench.PersianTypingBench.PHONE)
        val keys = keyboard.keys
        val reachable = keys.map { it.primaryCode }.toMutableSet()
        keys.forEach { k -> k.popupCharacters?.forEach { reachable.add(it.code) } }
        for (c in "قوەرڕتیئۆپێاسدفڤگهھژکلڵزشچجحخعغبنم") assertTrue("letter $c is on a key or its long press", c.code in reachable)
        for (c in "؟،؛") assertTrue("punctuation $c is on a long press", c.code in reachable)
        // Right-to-left layout: the first key of the top row is the first letter, three letter rows and a backspace.
        assertEquals("ق".single().code, keys.first { it.primaryCode > 1500 }.primaryCode)
        assertTrue("backspace is on the layout", keys.any { it.primaryCode == -5 })
        // The digit is the first long-press key of each top-row letter key (the language's own digits, then Latin).
        val top = keys.filter { it.y == keys.first { k -> k.primaryCode > 1500 }.y && it.primaryCode > 1500 }
        assertEquals("١", top.first().popupCharacters!!.first().toString())
        assertEquals("1", top.first().popupCharacters!!.toString().drop(1).take(1))
    }

    @Test
    fun `Kurdish (Sorani) is a switchable language and no longer coming soon`() {
        assertTrue(MirzaLanguages.ALL.any { it.id == MirzaFullKeyboardApp.SORANI_KEYBOARD_ID && it.englishName == "Kurdish (Sorani)" })
        assertFalse(MirzaRequestedLanguages.ALL.any { it.first == "ku" })
        val fa = MirzaFullKeyboardApp.PERSIAN_KEYBOARD_ID
        val me = MirzaFullKeyboardApp.SORANI_KEYBOARD_ID
        assertFalse(MirzaLanguages.canTurnOff(fa, listOf(fa)))
        assertTrue(MirzaLanguages.canTurnOff(fa, listOf(fa, me)))
    }

    @Test
    fun `the Kurdish (Sorani) dictionary is registered for the ckb locale as a downloaded one`() {
        val dicts = AnyApplication.getExternalDictionaryFactory(context).allAddOns
        assertTrue(dicts.any { it.id == "e32dd60d-1fa6-46ea-aa49-b81c61a82da5" && it.language == "ckb" })
        val entry = MirzaLanguageDicts.forKeyboard(MirzaFullKeyboardApp.SORANI_KEYBOARD_ID)!!
        assertEquals("ckb", entry.locale)
        assertEquals("https://getmirza.ir/app/keyboard-full/packs/dict-ckb-1.dict", entry.url)
        assertTrue(MirzaPackPolicy.trusted(entry.url, null))
        val manifest = File("../addons/languages/dist/manifest.json").readText()
        assertTrue("the manifest lists it", manifest.contains("\"name\": \"dict-ckb-1.dict\"") && manifest.contains(entry.sha256))
    }
}
