package app.getmirza.keyboard.full

import androidx.test.core.app.ApplicationProvider
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.keyboards.Keyboard
import com.anysoftkeyboard.prefs.DirectBootAwareSharedPreferences
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Owner, 9–10 Dec 2026: «پرانتز باز گذاشتم ) ولی پرانتز بسته نوشت», «قبل اسپیس پرانتز باز کردم)», «بعد از کلمه( … پرانتز
 * بسته زدم پرانتز باز شد», «هنوز پرانتز کار نمی‌کنه». On a first install (the setting never touched) the opening key
 * of the Persian symbols page writes the opening bracket U+0028 and the closing key U+0029, after a space or right after
 * a word, and a Persian line reads «سلام (کتاب) دنیا».
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaParenByMeaningTest {
    private val kb = KeyboardHarness()
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Before
    fun setUp() {
        Keyboard.sMirzaNumberRowShown = true
        MirzaSymbolStore.resetForTests()
        DirectBootAwareSharedPreferences.create(context).edit().remove("mirza_paren_by_key_shape_2").commit()
        MirzaParenByKey.load(context)
        kb.start()
    }

    @After
    fun tearDown() {
        MirzaParenByKey.set(context, true) // what the other parenthesis tests expect
        kb.stop()
        MirzaSymbolStore.resetForTests()
    }

    private fun keys() = kb.service.keys().keys
    private fun language() = kb.service.keys().defaultDictionaryLocale.orEmpty().take(2)
    private fun persian(text: String) { repeat(4) { if (language() != "fa") kb.press(KeyCodes.MODE_ALPHABET) }; kb.type(text) }

    private fun symbol(shape: Char) {
        kb.press(KeyCodes.MODE_SYMBOLS)
        val key = keys().firstOrNull { it.label?.toString() == shape.toString() } ?: error("no key shows $shape")
        kb.press(key.primaryCode)
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
    }

    @Test fun `a first install writes each bracket by its meaning`() {
        assertFalse("the setting starts off", MirzaParenByKey.on)
    }

    @Test fun `the opening key after a word and a space opens`() {
        persian("گذاشتم"); kb.space(); symbol('(')
        assertEquals("گذاشتم (", kb.field.value)
    }

    @Test fun `the closing key right after a word closes`() {
        persian("کلمه"); symbol(')')
        assertEquals("کلمه)", kb.field.value)
    }

    @Test fun `the opening key right after a word opens`() {
        persian("کردم"); symbol('(')
        assertEquals("کردم(", kb.field.value)
    }

    @Test fun `a persian line with a word in brackets`() {
        persian("سلام"); kb.space(); symbol('('); persian("کتاب"); symbol(')'); kb.space(); persian("دنیا")
        assertEquals("سلام (کتاب) دنیا", kb.field.value.filterNot { it == '‏' || it == '‎' })
        assertEquals("the brackets themselves", "()", kb.field.value.filter { it == '(' || it == ')' })
    }
}
