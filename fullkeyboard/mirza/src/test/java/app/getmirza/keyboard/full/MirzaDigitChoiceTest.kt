package app.getmirza.keyboard.full

import android.app.Activity
import android.view.inputmethod.EditorInfo
import android.widget.TextView
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.keyboards.Keyboard
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config

/**
 * Owner, 29 Nov: "the letters show English digits and the symbols page Persian ones; it should be the other way round,
 * and a setting". By default the Persian letters show Persian digits and the symbols page English ones; «عدد روی حروف»
 * in the settings picks Persian, English or the old automatic choice (spec ع۶). On the real service and settings page.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaDigitChoiceTest {
    private val kb = KeyboardHarness()

    /** A form-like field (one line, «done»): the automatic choice gives it Latin digits. */
    private val form get() = EditorInfo().apply {
        packageName = "ir.example.shop"
        inputType = EditorInfo.TYPE_CLASS_TEXT
        imeOptions = EditorInfo.IME_ACTION_DONE
        hintText = "عنوان"
    }
    private val chat get() = EditorInfo().apply {
        packageName = "org.telegram.messenger"
        inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_FLAG_MULTI_LINE
        hintText = "پیام"
    }

    private fun persianKeys() {
        repeat(3) { if (!kb.service.keys().defaultDictionaryLocale.orEmpty().startsWith("fa")) kb.press(KeyCodes.MODE_ALPHABET) }
    }

    /** The first row of the symbols page now shown, as the characters its keys type. */
    private fun symbolsDigits(): String {
        val keys = kb.service.keys().keys
        val top = keys.minOf { it.y }
        return keys.filter { it.y == top }.sortedBy { it.x }.joinToString("") { it.primaryCode.toChar().toString() }
    }

    private fun choose(choice: MirzaLetterDigits.Choice) {
        MirzaLetterDigits.set(kb.service, choice)
        kb.open(chat)
        persianKeys()
        kb.idle()
    }

    @Before
    fun setUp() {
        Keyboard.sMirzaNumberRowShown = true
        kb.start()
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard")) // the first open is voice
    }

    @After
    fun tearDown() {
        MirzaLetterDigits.set(kb.service, MirzaLetterDigits.Choice.PERSIAN)
        kb.stop()
    }

    @Test
    fun `by default the letters show persian digits, also in a form field and after english text`() {
        kb.open(form)
        persianKeys()
        kb.idle()
        assertEquals("a form field", "۱۲۳۴۵۶۷۸۹۰", kb.numberRow())
        kb.open(chat)
        persianKeys()
        kb.field.appReplace("see you at ")
        kb.idle()
        assertEquals("after English text", "۱۲۳۴۵۶۷۸۹۰", kb.numberRow())
        kb.press('۸'.code)
        assertEquals("see you at ۸", kb.field.value)
        kb.longPress('۹'.code, '9')
        assertEquals("the long press still gives the other shape", "see you at ۸9", kb.field.value)
    }

    @Test
    fun `by default the symbols page shows english digits, and its second page persian ones`() {
        kb.open(chat)
        persianKeys()
        kb.press(KeyCodes.MODE_SYMBOLS)
        assertEquals("1234567890", symbolsDigits())
        kb.press('1'.code)
        assertEquals("1", kb.field.value)
        kb.press(KeyCodes.MODE_SYMBOLS) // the page key: page 2
        assertEquals("۱۲۳۴۵۶۷۸۹۰", symbolsDigits())
    }

    @Test
    fun `english on the letters gives latin letters digits and persian on the symbols page`() {
        choose(MirzaLetterDigits.Choice.LATIN)
        assertEquals("1234567890", kb.numberRow())
        kb.press('۱'.code)
        assertEquals("1", kb.field.value)
        kb.press(KeyCodes.MODE_SYMBOLS)
        assertEquals("۱۲۳۴۵۶۷۸۹۰", symbolsDigits())
    }

    @Test
    fun `the automatic choice keeps following the field`() {
        MirzaLetterDigits.set(kb.service, MirzaLetterDigits.Choice.AUTO)
        kb.open(form)
        persianKeys()
        kb.idle()
        assertEquals("a form field: Latin", "1234567890", kb.numberRow())
        kb.open(chat)
        persianKeys()
        kb.idle()
        assertEquals("a chat: Persian", "۱۲۳۴۵۶۷۸۹۰", kb.numberRow())
    }

    @Test
    fun `a phone or code field stays latin whatever the choice`() {
        kb.open(EditorInfo().apply { packageName = "ir.bank.mobile"; inputType = EditorInfo.TYPE_CLASS_TEXT; hintText = "شماره موبایل" })
        persianKeys()
        kb.idle()
        assertEquals("1234567890", kb.numberRow())
    }

    @Test
    fun `the settings page sets the choice and it is kept`() {
        val page = MirzaKeysSettings.sections(Robolectric.buildActivity(Activity::class.java).setup().get())[2].view!!
        val english = kb.views(page).filterIsInstance<TextView>().first {
            it.text == tr(MirzaLetterDigits.Choice.LATIN.fa, MirzaLetterDigits.Choice.LATIN.en) && it.isClickable
        }
        english.performClick()
        assertEquals(MirzaLetterDigits.Choice.LATIN, MirzaLetterDigits.choice)
        MirzaLetterDigits.choice = MirzaLetterDigits.Choice.PERSIAN
        MirzaLetterDigits.load(kb.service)
        assertEquals("read back from the saved setting", MirzaLetterDigits.Choice.LATIN, MirzaLetterDigits.choice)
        kb.open(chat)
        persianKeys()
        kb.idle()
        assertEquals("1234567890", kb.numberRow())
    }
}
