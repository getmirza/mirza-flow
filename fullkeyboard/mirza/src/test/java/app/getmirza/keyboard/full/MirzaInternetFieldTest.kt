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
 * Spec پ۹ on the real keyboard: web-address and e-mail fields open the English letters (Gboard's way) and the next
 * ordinary field gets the person's language back. The real service on a fake field.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaInternetFieldTest {
    private val kb = KeyboardHarness()

    private fun field(type: Int, pkg: String = "org.telegram.messenger", hint: String? = null) = EditorInfo().apply {
        packageName = pkg
        inputType = type
        hintText = hint
    }
    private val chat get() = field(EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_FLAG_CAP_SENTENCES, hint = "پیام")
    private val url get() = field(EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_URI, pkg = "com.android.chrome")
    private val email get() = field(EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, pkg = "com.google.android.gm")
    private val labelledEmail get() = field(EditorInfo.TYPE_CLASS_TEXT, pkg = "ir.shop", hint = "ایمیل")
    private val phone get() = field(EditorInfo.TYPE_CLASS_PHONE)

    private fun locale() = kb.service.keys().defaultDictionaryLocale.orEmpty()
    private fun switchTo(lang: String) {
        repeat(3) { if (!locale().startsWith(lang)) kb.press(KeyCodes.MODE_ALPHABET) }
        assertTrue("$lang keys: ${locale()}", locale().startsWith(lang))
    }

    @Before
    fun setUp() {
        Keyboard.sMirzaNumberRowShown = true
        kb.start()
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard")) // the first open is voice
        kb.focus(chat)
        switchTo("fa")
    }

    @After
    fun tearDown() = kb.stop()

    @Test
    fun `پ۹ url and e-mail fields open english letters and the next field has the person's persian again`() {
        for (info in listOf(url, email, labelledEmail)) {
            kb.focus(info)
            assertTrue("${info.packageName}: English letters, got ${locale()}", locale().startsWith("en"))
            assertTrue(kb.service.keys().keys.any { it.primaryCode == 'q'.code })
            kb.press('q'.code)
            assertEquals("q", kb.field.value.lowercase())
            kb.focus(chat)
            assertTrue("${info.packageName}: persian again, got ${locale()}", locale().startsWith("fa"))
        }
    }

    @Test
    fun `پ۹ a person typing english keeps english after the url field, and persian picked in the url field is not kept`() {
        switchTo("en")
        kb.focus(url)
        assertTrue(locale().startsWith("en"))
        kb.focus(chat)
        assertTrue("english again: ${locale()}", locale().startsWith("en"))
        switchTo("fa")
        kb.focus(url)
        switchTo("fa") // a search in Persian in the address bar
        kb.type("س")
        assertEquals("س", kb.field.value.takeLast(1))
        kb.focus(url) // the address bar again
        assertTrue("english in the address bar again: ${locale()}", locale().startsWith("en"))
        kb.focus(chat)
        assertTrue("persian, the person's language: ${locale()}", locale().startsWith("fa"))
    }

    @Test
    fun `پ۹ restarting the same address editor keeps the language chosen there`() {
        kb.focus(url)
        assertTrue(locale().startsWith("en"))
        switchTo("fa")
        kb.open(url)
        assertTrue("Persian in the same editor: ${locale()}", locale().startsWith("fa"))
    }

    @Test
    fun `پ۹ a number pad between the url field and a text field keeps the person's language for the text field`() {
        kb.focus(url)
        kb.focus(phone)
        kb.focus(chat)
        assertTrue("persian again: ${locale()}", locale().startsWith("fa"))
    }
}
