package app.getmirza.keyboard.full

import android.content.Context
import app.getmirza.qalam.tr
import androidx.test.core.app.ApplicationProvider
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.menny.android.anysoftkeyboard.AnyApplication
import org.junit.After
import org.junit.Assert.assertEquals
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
    private fun keys() = kb.service.keys().keys
    private fun hasLanguageKey() = keys().any { it.primaryCode == KeyCodes.MODE_ALPHABET }

    private fun letters(language: String) {
        repeat(4) { if (!locale().startsWith(language)) kb.press(KeyCodes.MODE_ALPHABET) }
        assertTrue("$language letters: ${locale()}", locale().startsWith(language))
    }

    /** The keys of the bottom row (the lowest line), left to right, as codes. */
    private fun bottomRow(): List<Int> {
        val low = keys().maxOf { it.y }
        return keys().filter { it.y == low }.sortedBy { it.x }.map { it.primaryCode }
    }

    @Test
    fun `with the setting on no bottom-row style shows the language key on the English letters`() {
        MirzaSpaceLanguage.set(context, true)
        val factory = AnyApplication.getBottomRowFactory(context)
        val shown = mutableListOf<String>()
        val rows = mutableMapOf<String, List<Int>>()
        for (row in factory.allAddOns) {
            factory.setAddOnEnabled(row.id, true)
            kb.closeAndOpen()
            assertEquals("the row style is now ${row.name}", row.id, factory.enabledAddOn.id)
            letters("en")
            rows[row.id] = bottomRow()
            if (hasLanguageKey()) shown += "${row.id} ${row.name}"
        }
        // The keyboard really was rebuilt with each style: the bottom rows are not all the same.
        assertTrue("the bottom rows differ between styles: ${rows.values.toSet().size} of ${rows.size}", rows.values.toSet().size >= 3)
        assertTrue("styles that still show the language key: $shown", shown.isEmpty())
    }

    @Test
    fun `with the setting on no letters page, symbols page or the code page has a language key, in Persian and English`() {
        MirzaSpaceLanguage.set(context, true)
        kb.closeAndOpen()
        val ids = mutableListOf<String>()
        fun page(name: String) {
            assertFalse("no language key on $name", hasLanguageKey())
            ids += kb.service.keys().keyboardId
        }
        for (language in listOf("fa", "en")) {
            letters(language)
            page("$language letters")
            kb.press(KeyCodes.MODE_SYMBOLS)
            page("$language symbols")
            kb.press(KeyCodes.MODE_SYMBOLS)
            page("$language symbols, second page")
            kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
            assertTrue("back on the $language letters: ${locale()}", locale().startsWith(language))
            kb.press(KeyCodes.MODE_SYMBOLS)
            kb.tap(kb.topBar.view, tr("بیشتر", "More"))
            kb.tap(kb.topBar.view, tr("صفحه‌ی کد", "Code page"))
            assertEquals("the code page is open", com.anysoftkeyboard.keyboards.KeyboardSwitcher.MIRZA_CODE_PAGE_ID, kb.service.keys().keyboardId)
            page("$language code page")
            kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
        }
        assertTrue("the Persian and English symbols pages are different keyboards: $ids", ids.toSet().size >= 6)
    }

    @Test
    fun `with the setting off the language key shows on the English letters and symbols while two languages are on`() {
        MirzaSpaceLanguage.set(context, false)
        kb.closeAndOpen()
        letters("en")
        assertTrue("English letters", hasLanguageKey())
        kb.press(KeyCodes.MODE_SYMBOLS)
        assertTrue("English symbols", hasLanguageKey())
    }

    @Test
    fun `with the setting off and one language on the engine hides the language key on English letters and symbols`() {
        val factory = AnyApplication.getKeyboardFactory(context)
        val all = factory.enabledIds.toList()
        try {
            MirzaSpaceLanguage.set(context, false)
            for (id in all) if (!(factory.getAddOnById(id)?.keyboardLocale.orEmpty().startsWith("en"))) factory.setAddOnEnabled(id, false)
            kb.closeAndOpen()
            letters("en")
            assertEquals("only English is on: ${factory.enabledIds}", 1, factory.enabledIds.size)
            assertFalse("English letters, one language", hasLanguageKey())
            kb.press(KeyCodes.MODE_SYMBOLS)
            assertFalse("English symbols, one language", hasLanguageKey())
        } finally {
            for (id in all) factory.setAddOnEnabled(id, true)
        }
    }
}
