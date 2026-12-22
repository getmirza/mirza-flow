package app.getmirza.keyboard.full

import android.text.InputType
import android.view.inputmethod.EditorInfo
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Owner, 22 Dec 2026 (a tester typed a site's address into Google's search box): the dot took the first part of the
 * address for a misspelled word and wrote another word («digikala.com» became «digital.com»).
 * 1. A text field whose app asks for no suggestions is not auto-corrected (the strip, a tap on it and swipe stay).
 * 2. Elsewhere, a letter typed right after the dot that corrected a word puts the typed word back.
 * 3. An address, e-mail or address-bar field keeps two spaces as two spaces.
 * The table stands for what the phone's dictionary offers (the test word list is small).
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = MirzaBackspaceTest.TestApp::class, shadows = [ShadowTestWordList::class])
class MirzaDotCorrectionTest {
    private val kb = KeyboardHarness()

    private val corrections = mapOf(
        "digikala" to "digital", "exampl" to "example", "snapp" to "snap", "teh" to "the", "com" to "come", "ir" to "it",
        "سلم" to "سلام", "دیجیکالا" to "دیجیتال", "کام" to "کار",
    )

    @Before fun setUp() = kb.start(corrections)
    @After fun tearDown() = kb.stop()

    private val text = InputType.TYPE_CLASS_TEXT
    private val chat = "org.telegram.messenger" to (text or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE)
    /** google.com's box in Chrome: a text area with autocomplete and autocorrect off (Chromium's ImeUtils.computeEditorInfo). */
    private val googleBox = "com.android.chrome" to
        (text or InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
    private val appSearchBox = "com.example.shop" to (text or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
    /** Chrome's address bar (UrlBar.onCreateInputConnection). */
    private val addressBar = "com.android.chrome" to (text or InputType.TYPE_TEXT_VARIATION_URI or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
    private val urlField = "com.example.browser" to (text or InputType.TYPE_TEXT_VARIATION_URI)
    private val emailField = "com.example.mail" to (text or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
    private val webEmailField = "com.android.chrome" to (text or InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS)

    private var english = false
    private fun open(field: Pair<String, Int>, wantEnglish: Boolean) {
        kb.field.appReplace("")
        kb.open(EditorInfo().apply { packageName = field.first; inputType = field.second })
        if (wantEnglish != english) { repeat(if (wantEnglish) 1 else 2) { kb.press(KeyCodes.MODE_ALPHABET) }; english = wantEnglish }
        val locale = kb.service.keys().defaultDictionaryLocale.orEmpty()
        assertTrue(locale, locale.startsWith(if (wantEnglish) "en" else "fa"))
    }

    private fun keys(keys: String) {
        for (c in keys) when (c) { ' ' -> kb.space(); '<' -> kb.backspace(); else -> kb.press(c.code) }
    }

    private fun typed(field: Pair<String, Int>, wantEnglish: Boolean, keys: String): String {
        open(field, wantEnglish)
        keys(keys)
        return kb.field.value
    }

    private fun count(name: String): Int = runCatching {
        MirzaFullKeyboardService::class.java.getDeclaredField(name).apply { isAccessible = true }.getInt(kb.service)
    }.getOrDefault(0)

    // ---- 1. The app asked for no suggestions: nothing is auto-corrected

    @Test fun `a site address in google's search box stays as typed`() = assertEquals("digikala.com ", typed(googleBox, true, "digikala.com "))
    @Test fun `space corrects nothing in google's search box`() = assertEquals("teh digikala ", typed(googleBox, true, "teh digikala "))
    @Test fun `space corrects nothing in an app's search box`() = assertEquals("digikala ", typed(appSearchBox, true, "digikala "))
    @Test fun `persian is not corrected in google's search box either`() = assertEquals("سلم. دیجیکالا ", typed(googleBox, false, "سلم. دیجیکالا "))

    @Test
    fun `the strip still offers the word in google's search box and a tap writes it`() {
        open(googleBox, true)
        kb.type("teh")
        assertTrue("strip ${kb.service.strip()}", "the" in kb.service.strip())
        kb.pick("the")
        assertEquals("the ", kb.field.value)
    }

    @Test
    fun `swipe still writes in google's search box`() {
        open(googleBox, false)
        kb.swipeReady()
        kb.swipe("سلام")
        assertEquals("سلام", kb.field.value)
    }

    @Test
    fun `a note field that asks for auto-correct keeps it despite the no-suggestions flag`() {
        val keepNote = "com.google.android.keep" to
            (text or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT)
        assertEquals("the ", typed(keepNote, true, "teh "))
    }

    // ---- 2. A letter right after the dot puts the typed word back

    @Test fun `a site address in a chat stays as typed`() = assertEquals("digikala.com ", typed(chat, true, "digikala.com "))
    @Test fun `an unknown label before the dot stays as typed`() = assertEquals("exampl.com snapp.ir ", typed(chat, true, "exampl.com snapp.ir "))
    @Test fun `an address of several dots stays as typed`() = assertEquals("digikala.snapp.ir ", typed(chat, true, "digikala.snapp.ir "))
    // The last label is a word of its own here: a space after it corrects as a space always did (unchanged, rule 2).
    @Test fun `a persian address stays as typed`() = assertEquals("دیجیکالا.من ", typed(chat, false, "دیجیکالا.من "))
    @Test fun `a persian address of several dots stays as typed`() = assertEquals("دیجیکالا.کام.من ", typed(chat, false, "دیجیکالا.کام.من "))

    @Test
    fun `the restore is counted and teaches nothing - the same word is still corrected at a space`() {
        assertEquals("digikala.com digital ", typed(chat, true, "digikala.com digikala "))
        assertEquals(1, count("dotRestoreSeen"))
    }

    @Test fun `backspace after the restore deletes one letter`() = assertEquals("digikala.", typed(chat, true, "digikala.c<"))

    // Sentences are typed as before.
    @Test fun `a sentence end is corrected when a space follows the dot`() = assertEquals("the. hello ", typed(chat, true, "teh. hello "))
    @Test fun `a persian sentence end is corrected when a space follows the dot`() = assertEquals("سلام. سلام ", typed(chat, false, "سلم. سلم "))
    @Test fun `space corrects as before`() = assertEquals("the digital ", typed(chat, true, "teh digikala "))
    @Test fun `two spaces are a full stop in a chat as before`() = assertEquals("the. ", typed(chat, true, "teh  "))

    @Test
    fun `no restore is counted for sentences`() {
        typed(chat, true, "teh. hello teh ")
        assertEquals(0, count("dotRestoreSeen"))
    }

    @Test
    fun `backspace after the dot's correction works as before`() {
        // The engine's undo of a correction: the dot goes and the typed word is back.
        assertEquals("digikala", typed(chat, true, "digikala.<"))
        assertEquals(0, count("dotRestoreSeen"))
    }

    @Test
    fun `a cursor move between the dot and the letter leaves the correction`() {
        open(chat, true)
        keys("digikala.")
        assertEquals("digital.", kb.field.value)
        kb.field.setSelection(0, 0) // a tap at the start of the field
        kb.idle()
        keys("c")
        assertEquals("cdigital.", kb.field.value)
        assertEquals(0, count("dotRestoreSeen"))
    }

    @Test
    fun `a swipe after the dot leaves the correction`() {
        open(chat, false)
        kb.swipeReady()
        keys("سلم.")
        kb.swipe("سلام")
        assertTrue(kb.field.value, kb.field.value.startsWith("سلام."))
        assertEquals(0, count("dotRestoreSeen"))
    }

    // ---- 3. Address, e-mail and address-bar fields: two spaces stay two spaces

    @Test fun `two spaces stay in an address field`() = assertEquals("digikala  ", typed(urlField, true, "digikala  "))
    @Test fun `two spaces stay in an e-mail field`() = assertEquals("digikala  ", typed(emailField, true, "digikala  "))
    @Test fun `two spaces stay in a web e-mail field`() = assertEquals("digikala  ", typed(webEmailField, true, "digikala  "))
    @Test fun `two spaces stay in the address bar`() = assertEquals("digikala  ", typed(addressBar, true, "digikala  "))

    @Test
    fun `the address bar corrects nothing`() {
        assertEquals("digikala.com teh ", typed(addressBar, true, "digikala.com teh "))
        assertEquals("سلم.", typed(addressBar, false, "سلم."))
    }
}
