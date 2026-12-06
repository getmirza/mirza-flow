package app.getmirza.keyboard.full

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.menny.android.anysoftkeyboard.AnyApplication
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Owner, 6 Dec: "in English the language key still does not follow the setting". The setting that hides the language key
 * (the language shows on the space bar and changes by a slide) must hide it on the English letters, in every bottom-row
 * style, and on the symbols pages; with the setting off the key shows while more than one language is on.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaLangKeyHideTest {
    private val kb = KeyboardHarness()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Before
    fun setUp() {
        kb.start()
    }

    @After
    fun tearDown() {
        kb.stop()
        MirzaSpaceLanguage.set(context, true)
    }

    private fun locale() = kb.service.keys().defaultDictionaryLocale.orEmpty()
    private fun hasLanguageKey() = kb.service.keys().keys.any { it.primaryCode == KeyCodes.MODE_ALPHABET }

    private fun english() {
        repeat(4) { if (!locale().startsWith("en")) kb.press(KeyCodes.MODE_ALPHABET) }
        assertTrue("English letters: ${locale()}", locale().startsWith("en"))
    }

    @Test
    fun `with the setting on no bottom-row style shows the language key on the English letters`() {
        MirzaSpaceLanguage.set(context, true)
        val factory = AnyApplication.getBottomRowFactory(context)
        val shown = mutableListOf<String>()
        for (row in factory.allAddOns) {
            factory.setAddOnEnabled(row.id, true)
            kb.closeAndOpen()
            english()
            if (hasLanguageKey()) shown += "${row.id} ${row.name}"
        }
        assertTrue("styles that still show the language key: $shown", shown.isEmpty())
    }

    @Test
    fun `with the setting on the English symbols pages and the Persian letters have no language key`() {
        MirzaSpaceLanguage.set(context, true)
        kb.closeAndOpen()
        assertFalse("Persian letters", hasLanguageKey())
        english()
        assertFalse("English letters", hasLanguageKey())
        kb.press(KeyCodes.MODE_SYMBOLS)
        assertFalse("English symbols", hasLanguageKey())
        kb.press(KeyCodes.MODE_SYMBOLS)
        assertFalse("English symbols, second page: ${locale()}", hasLanguageKey())
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
        kb.press(KeyCodes.MODE_ALPHABET)
        kb.press(KeyCodes.MODE_SYMBOLS)
        assertFalse("Persian symbols", hasLanguageKey())
    }

    @Test
    fun `with the setting off the language key shows on the English letters and symbols while two languages are on`() {
        MirzaSpaceLanguage.set(context, false)
        kb.closeAndOpen()
        english()
        assertTrue("English letters", hasLanguageKey())
        kb.press(KeyCodes.MODE_SYMBOLS)
        assertTrue("English symbols", hasLanguageKey())
    }
}
