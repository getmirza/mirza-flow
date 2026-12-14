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
 * The languages added from Turkish on that need no special code (recipe addons/languages/ADDING_A_LANGUAGE.md, generated
 * packs): each is registered through its pack, off until switched on, listed as a switchable language, has its letters on a
 * key or a long press (and its shifted codes), has a downloaded dictionary registered for its locale, and its word list is
 * in the download table and the manifest. `new_language.py` adds one [Case] per language.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = MirzaBackspaceTest.TestApp::class, qualifiers = "w411dp-h891dp-mdpi")
class MirzaAddedLanguagesTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    /** [shifts]: pairs (key, its shifted letter); [hasShift] false for scripts without case. */
    private data class Case(val pack: String, val locale: String, val id: String, val english: String, val letters: String, val shifts: String, val hasShift: Boolean)

    private val cases = listOf(
        Case("spanish", "es", MirzaFullKeyboardApp.SPANISH_KEYBOARD_ID, "Spanish", "qweértyuúüiíoópaásdfghjklñzxcvbnm", "qQ", true),
        Case("italian", "it", MirzaFullKeyboardApp.ITALIAN_KEYBOARD_ID, "Italian", "qweèértyuùúiìíoòópaàsdfghjklzxcvbnm", "qQ", true),
        Case("portuguese", "pt", MirzaFullKeyboardApp.PORTUGUESE_KEYBOARD_ID, "Portuguese", "qweéêrtyuúüiíoóôõpaáàâãsdfghjklçzxcvbnm", "qQ", true),
        Case("dutch", "nl", MirzaFullKeyboardApp.DUTCH_KEYBOARD_ID, "Dutch", "qweéëèêrtyuúüûùiíïîìoóöôòpaáäâàsdfghjklzxcçvbnñm", "qQ", true),
        Case("polish", "pl", MirzaFullKeyboardApp.POLISH_KEYBOARD_ID, "Polish", "qweęrtyuioópaąsśdfghjklłzżźxcćvbnńm", "qQ", true),
        Case("ukrainian", "uk", MirzaFullKeyboardApp.UKRAINIAN_KEYBOARD_ID, "Ukrainian", "йцукенгґшщзхїфівапролджєячсмитьбю", "йЙ", true),
        Case("hindi", "hi", MirzaFullKeyboardApp.HINDI_KEYBOARD_ID, "Hindi", "ौैाीूबहगदजडञ़ोॉऑेॅ्िुृऋपरकतचटंःऽॐमनवलसषय", "ौऔैऐाआीईूऊबभहङगघदधजझडढोओेए्अिइुउपफरऱकखतथचछटठंँमणनऩवऴलळसश", true),
        Case("indonesian", "id", MirzaFullKeyboardApp.INDONESIAN_KEYBOARD_ID, "Indonesian", "qwertyuiopasdfghjklzxcvbnm", "qQ", true),
        Case("swedish", "sv", MirzaFullKeyboardApp.SWEDISH_KEYBOARD_ID, "Swedish", "qweértyuüiopåasdfghjklöäzxcvbnm", "qQ", true),
        Case("romanian", "ro", MirzaFullKeyboardApp.ROMANIAN_KEYBOARD_ID, "Romanian", "qwertyuiîopaăâsșdfghjklzxcvbnm", "qQ", true),
        Case("czech", "cs", MirzaFullKeyboardApp.CZECH_KEYBOARD_ID, "Czech", "qweéěrřtťzžuúůiíoópaásšdďfghjklyýxcčvbnňm", "qQ", true),
        Case("greek", "el", MirzaFullKeyboardApp.GREEK_KEYBOARD_ID, "Greek", "ςεέρτυύϋΰθιίϊΐοόπαάσδφγηήξκλζχψωώβνμ", "ςΣ", true),
        Case("hebrew", "he", MirzaFullKeyboardApp.HEBREW_KEYBOARD_ID, "Hebrew", "קראטוןםפשדגכעיחלךףזסבהנמצתץ", "", false),
        // new-language: cases
    )

    @Test
    fun `every added keyboard is registered, off by default, with its letters and shifted codes`() {
        val factory = AnyApplication.getKeyboardFactory(context)
        for (c in cases) {
            val kb = factory.getAddOnById(c.id)
            assertNotNull("${c.english}: the pack's keyboard is registered", kb)
            assertEquals(c.english, c.locale, kb!!.keyboardLocale)
            assertFalse("${c.english}: off until switched on", factory.isAddOnEnabled(c.id))
            val keyboard = kb.createKeyboard(Keyboard.KEYBOARD_ROW_MODE_NORMAL)!!
            keyboard.loadKeyboard(app.getmirza.keyboard.full.bench.PersianTypingBench.PHONE)
            val keys = keyboard.keys
            val reachable = keys.map { it.primaryCode }.toMutableSet()
            keys.forEach { k -> k.popupCharacters?.forEach { reachable.add(it.code) } }
            for (ch in c.letters) assertTrue("${c.english}: letter $ch is on a key or its long press", ch.code in reachable)
            assertTrue("${c.english}: backspace is on the layout", keys.any { it.primaryCode == -5 })
            assertEquals("${c.english}: shift key present iff the script has case", c.hasShift, keys.any { it.primaryCode == -1 })
            for (i in c.shifts.indices step 2) {
                val key = keys.first { it.primaryCode == c.shifts[i].code }
                assertEquals("${c.english}: shift of ${c.shifts[i]}", c.shifts[i + 1].code, key.getCodeAtIndex(0, true))
            }
        }
    }

    @Test
    fun `every added language is a switchable language, not coming soon, and the last one cannot be switched off`() {
        val fa = MirzaFullKeyboardApp.PERSIAN_KEYBOARD_ID
        for (c in cases) {
            assertTrue("${c.english} is listed", MirzaLanguages.ALL.any { it.id == c.id && it.englishName == c.english })
            assertFalse(MirzaRequestedLanguages.ALL.any { it.first == c.locale })
            assertTrue(MirzaLanguages.canTurnOff(fa, listOf(fa, c.id)))
            assertFalse(MirzaLanguages.canTurnOff(c.id, listOf(c.id)))
        }
    }

    @Test
    fun `every added dictionary is registered for its locale as a downloaded one and its word list is in the table and the manifest`() {
        val dicts = AnyApplication.getExternalDictionaryFactory(context).allAddOns
        val manifest = File("../addons/languages/dist/manifest.json").readText()
        for (c in cases) {
            assertTrue("${c.english}: dictionary for ${c.locale}", dicts.any { it.language == c.locale })
            val entry = MirzaLanguageDicts.forKeyboard(c.id)!!
            assertEquals(c.locale, entry.locale)
            assertEquals("https://getmirza.ir/app/keyboard-full/packs/dict-${c.locale}-1.dict", entry.url)
            assertTrue(MirzaPackPolicy.trusted(entry.url, null))
            assertTrue("${c.english}: the manifest lists it", manifest.contains("\"name\": \"dict-${c.locale}-1.dict\"") && manifest.contains(entry.sha256))
            assertTrue("${c.english}: no word list in the APK", File("../addons/languages/${c.pack}/pack/src/main/res/raw").listFiles().orEmpty().none { it.name.endsWith(".dict") })
        }
    }

    @Test
    fun `the settings list keeps Persian, English and Arabic first and sorts the rest by Persian name`() {
        val names = MirzaLanguages.ALL.map { it.name }
        assertEquals(listOf("فارسی", "انگلیسی", "عربی"), names.take(3))
        val rest = names.drop(3)
        for (i in 0 until rest.size - 1) assertTrue("${rest[i]} before ${rest[i + 1]}", PersianOrder.compare(rest[i], rest[i + 1]) <= 0)
        assertTrue("Pashto sorts before Turkish (پ before ت)", rest.indexOf("پشتو") < rest.indexOf("ترکی استانبولی"))
        assertTrue("Alef with madda first", rest.indexOf("آلمانی") < rest.indexOf("اردو"))
        assertEquals("every language appears once", names.size, names.toSet().size)
        assertEquals(MirzaLanguages.ALL.size, MirzaLanguages.ALL.map { it.id }.toSet().size)
    }
}
