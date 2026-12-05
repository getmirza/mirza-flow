package app.getmirza.keyboard.full

import android.view.inputmethod.EditorInfo
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.keyboards.AnyKeyboard
import com.anysoftkeyboard.keyboards.Keyboard
import com.anysoftkeyboard.keyboards.KeyboardSwitcher
import com.anysoftkeyboard.keyboards.views.AnyKeyboardViewBase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The phone field that shows the symbols page: a phone field, then a tap on the side key «- . () ,;». */
const val PHONE_SYMBOLS_PAGE = -1

/** Opens a pad: a field of [type], or the phone pad's second page when [type] is [PHONE_SYMBOLS_PAGE]. */
fun KeyboardHarness.openPad(type: Int, action: Int = EditorInfo.IME_ACTION_UNSPECIFIED): AnyKeyboard {
    val real = if (type == PHONE_SYMBOLS_PAGE) EditorInfo.TYPE_CLASS_PHONE else type
    open(EditorInfo().apply { packageName = "ir.bank.mobile"; inputType = real; imeOptions = action })
    if (type == PHONE_SYMBOLS_PAGE) {
        press(KeyCodes.KEYBOARD_CYCLE_INSIDE_MODE)
        assertEquals("the side key opens the page", "phone_more_symbols_keyboard", service.keys().keyboardId)
    }
    return service.keys()
}

/**
 * Owner, 5 Dec (a Samsung screenshot): the phone pad's side key «- . () ,;» opens a second pad page with the signs a
 * phone number needs, 4 rows of 4 tiles; its «123» key goes back to the digits. Same tiles, gaps and colours as the pad.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaPhoneSymbolsTest {
    private val kb = KeyboardHarness()

    @Before
    fun setUp() {
        Keyboard.sMirzaNumberRowShown = true
        kb.start()
    }

    @After
    fun tearDown() = kb.stop()

    private fun phone(action: Int = EditorInfo.IME_ACTION_UNSPECIFIED) = kb.openPad(EditorInfo.TYPE_CLASS_PHONE, action)

    private fun grid(pad: AnyKeyboard): List<List<String>> =
        pad.keys.groupBy { it.y }.toSortedMap().values.map { row -> row.sortedBy { it.x }.map { (it.label ?: it.primaryCode.toString()).toString() } }

    @Test
    fun `the side key of the phone pad opens the symbols page`() {
        assertEquals("phone_symbols_keyboard", phone().keyboardId)
        val side = kb.service.keys().keys.first { it.label?.toString() == "- . () ,;" }
        kb.press(side.primaryCode)
        val page = kb.service.keys()
        assertEquals("phone_more_symbols_keyboard", page.keyboardId)
        assertTrue("it is a pad", KeyboardSwitcher.isMirzaPad(page))
    }

    @Test
    fun `the page has Samsung's four rows of four tiles`() {
        val page = kb.openPad(PHONE_SYMBOLS_PAGE)
        val rows = page.keys.groupBy { it.y }.toSortedMap().values.map { row -> row.sortedBy { it.x } }
        assertEquals(4, rows.size)
        for (row in rows) assertEquals(4, row.size)
        val codes = rows.map { row -> row.map { it.primaryCode } }
        assertEquals(listOf('('.code, '/'.code, ')'.code, KeyCodes.DELETE), codes[0])
        assertEquals(listOf('N'.code, ','.code, '.'.code, KeyCodes.ENTER), codes[1])
        assertEquals(listOf('*'.code, ';'.code, '#'.code, KeyCodes.KEYBOARD_CYCLE_INSIDE_MODE), codes[2])
        assertEquals(listOf('-'.code, '+'.code, KeyCodes.SPACE, ','.code), codes[3])
        assertEquals("مکث(,)", rows[1][1].label.toString())
        assertEquals("انتظار(;)", rows[2][1].label.toString())
        assertEquals("123", rows[2][3].label.toString())
    }

    @Test
    fun `each key types what it shows`() {
        val page = kb.openPad(PHONE_SYMBOLS_PAGE)
        for (label in listOf("(", "/", ")", "N", "مکث(,)", ".", "*", "انتظار(;)", "#", "-", "+", ",")) {
            val key = page.keys.first { it.label?.toString() == label }
            val typed = when (label) { "مکث(,)" -> ","; "انتظار(;)" -> ";"; else -> label }
            val before = kb.field.value
            kb.press(key.primaryCode)
            assertEquals("«$label» types $typed", before + typed, kb.field.value)
            assertEquals("still on the symbols page after «$label»", "phone_more_symbols_keyboard", kb.service.keys().keyboardId)
        }
        kb.press(KeyCodes.SPACE)
        assertTrue("space types a space", kb.field.value.endsWith(" "))
        val length = kb.field.value.length
        kb.press(KeyCodes.DELETE)
        assertEquals("backspace deletes", length - 1, kb.field.value.length)
    }

    @Test
    fun `enter shows the field's action word`() {
        kb.openPad(PHONE_SYMBOLS_PAGE, EditorInfo.IME_ACTION_DONE)
        assertEquals("تمام", (kb.service.inputView as AnyKeyboardViewBase).mirzaPadEnterWord())
    }

    @Test
    fun `123 goes back to the digits, and the digits' side key opens the page again`() {
        kb.openPad(PHONE_SYMBOLS_PAGE)
        kb.press(KeyCodes.KEYBOARD_CYCLE_INSIDE_MODE)
        assertEquals("phone_symbols_keyboard", kb.service.keys().keyboardId)
        assertTrue("the digits are back", kb.service.keys().keys.any { it.primaryCode == '5'.code })
        kb.press(KeyCodes.KEYBOARD_CYCLE_INSIDE_MODE)
        assertEquals("phone_more_symbols_keyboard", kb.service.keys().keyboardId)
    }

    @Test
    fun `a new phone field starts on the digits`() {
        kb.openPad(PHONE_SYMBOLS_PAGE)
        kb.open(kb.textField())
        assertEquals("phone_symbols_keyboard", phone().keyboardId)
    }

    /** Review, 5 Dec: many apps restart input after each change; the page must stay. */
    @Test
    fun `a restart of the same phone field keeps the symbols page`() {
        val info = EditorInfo().apply { packageName = "ir.bank.mobile"; inputType = EditorInfo.TYPE_CLASS_PHONE }
        kb.open(info)
        kb.press(KeyCodes.KEYBOARD_CYCLE_INSIDE_MODE)
        kb.service.onStartInputView(info, true)
        kb.idle()
        assertEquals("phone_more_symbols_keyboard", kb.service.keys().keyboardId)
        kb.press('+'.code)
        assertEquals("+", kb.field.value)
    }

    /** Review, 5 Dec: the last symbols page was stale, so a number pad's flip could land on the phone page. */
    @Test
    fun `after the symbols page a number field shows its own pad, not a phone page`() {
        // the pads are built once; the order below makes the number and date pads come from the cache
        for (type in listOf(EditorInfo.TYPE_CLASS_NUMBER, EditorInfo.TYPE_CLASS_DATETIME)) {
            kb.open(EditorInfo().apply { packageName = "ir.bank.mobile"; inputType = type })
        }
        kb.openPad(PHONE_SYMBOLS_PAGE)
        kb.open(EditorInfo().apply { packageName = "ir.bank.mobile"; inputType = EditorInfo.TYPE_CLASS_NUMBER })
        assertEquals("numbers_symbols_keyboard", kb.service.keys().keyboardId)
        kb.press(KeyCodes.KEYBOARD_CYCLE_INSIDE_MODE)
        assertEquals("numbers_symbols_keyboard", kb.service.keys().keyboardId)
        kb.open(EditorInfo().apply { packageName = "ir.bank.mobile"; inputType = EditorInfo.TYPE_CLASS_DATETIME })
        kb.press(KeyCodes.KEYBOARD_CYCLE_INSIDE_MODE)
        assertEquals("datetime_symbols_keyboard", kb.service.keys().keyboardId)
    }

    @Test
    fun `the brackets type what they show while the Persian letters are the active language`() {
        kb.open(kb.textField())
        assertTrue("Persian letters: ${kb.service.keys().defaultDictionaryLocale}", kb.service.keys().defaultDictionaryLocale.orEmpty().startsWith("fa"))
        kb.openPad(PHONE_SYMBOLS_PAGE)
        kb.press('('.code)
        kb.press(')'.code)
        assertEquals("()", kb.field.value)
    }

    @Test
    fun `the page is one keypad filling the width, in the pad colours`() {
        val page = kb.openPad(PHONE_SYMBOLS_PAGE)
        val width = (kb.service.inputView as AnyKeyboardViewBase).themedKeyboardDimens.keyboardMaxWidth
        for (row in page.keys.groupBy { it.y }.values) {
            val keys = row.sortedBy { it.x }
            assertEquals(0, keys.first().x)
            for ((a, b) in keys.zipWithNext()) assertEquals(a.x + a.width, b.x)
            assertEquals(width, keys.last().x + keys.last().width)
        }
        val view = kb.service.inputView as AnyKeyboardViewBase
        val colours = page.keys.map { view.mirzaPadTileColor(it) }.toSet()
        assertEquals("no digits here: one colour, the function one", 1, colours.size)
        assertTrue(colours.single() in listOf(false, true).map { AnyKeyboardViewBase.mirzaPadColors(it)[1] })
    }
}
