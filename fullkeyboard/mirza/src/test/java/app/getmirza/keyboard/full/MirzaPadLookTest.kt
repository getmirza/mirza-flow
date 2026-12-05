package app.getmirza.keyboard.full

import android.graphics.Color
import android.view.inputmethod.EditorInfo
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.keyboards.Keyboard
import com.anysoftkeyboard.keyboards.KeyboardSwitcher
import com.anysoftkeyboard.keyboards.views.AnyKeyboardViewBase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.math.abs

/**
 * Owner, 3 Dec (his Samsung picture, a bank amount field): the number pads look like Samsung's. Each key is its own
 * rounded tile with a small, equal gap on every side and from the edges; digits one colour, the other keys a darker
 * one; enter says what the field does («تمام», «بعدی», «برو») and keeps the arrow when the field says nothing; a phone
 * field shows the letters beside each digit, a number field only digits. The rows still fill the keyboard's height.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaPadLookTest {
    private val kb = KeyboardHarness()

    @Before
    fun setUp() {
        Keyboard.sMirzaNumberRowShown = true
        kb.start()
        kb.open(EditorInfo().apply { packageName = "ir.bank.mobile"; inputType = EditorInfo.TYPE_CLASS_TEXT })
    }

    @After
    fun tearDown() = kb.stop()

    private fun view() = kb.service.inputView as AnyKeyboardViewBase

    private fun pad(type: Int, action: Int = EditorInfo.IME_ACTION_UNSPECIFIED) =
        kb.openPad(type, action)
            .let { kb.service.keys().also { assertTrue("a pad: ${it.keyboardId}", KeyboardSwitcher.isMirzaPad(it)) } }

    private val types = listOf(
        EditorInfo.TYPE_CLASS_NUMBER or EditorInfo.TYPE_NUMBER_VARIATION_PASSWORD,
        EditorInfo.TYPE_CLASS_PHONE,
        EditorInfo.TYPE_CLASS_NUMBER,
        EditorInfo.TYPE_CLASS_DATETIME,
    )

    private val tileTypes = types + PHONE_SYMBOLS_PAGE

    @Test
    fun `each key is its own tile, inside its key, none overlapping, with equal small gaps and margins`() {
        for (type in tileTypes) {
            val keys = pad(type).keys
            val tiles = keys.associateWith { view().mirzaPadTileOf(it) }
            val gap = view().mirzaPadGap()
            assertTrue("type $type: a small gap: $gap", gap >= 2f && gap < kb.service.keys().minWidth * 0.05f)
            for ((key, t) in tiles) {
                assertTrue("type $type: tile $t inside key ${key.x},${key.y} ${key.width}x${key.height}",
                    t.left >= key.x && t.top >= key.y && t.right <= key.x + key.width && t.bottom <= key.y + key.height)
                assertTrue("type $type: a real tile $t", t.width() > key.width / 2f && t.height() > key.height / 2f)
            }
            for ((a, ta) in tiles) for ((b, tb) in tiles) {
                if (a !== b) assertTrue("type $type: tiles of ${a.primaryCode} and ${b.primaryCode} overlap: $ta $tb",
                    !android.graphics.RectF.intersects(ta, tb))
            }
            val rows = keys.groupBy { it.y }.toSortedMap().values.map { r -> r.sortedBy { it.x }.map { tiles.getValue(it) } }
            // Margins as seen on the screen: the view's own padding counts (review, 3 Dec).
            val v = view()
            for (row in rows) {
                assertEquals("type $type: left margin", gap, v.paddingLeft + row.first().left, 1f)
                assertEquals("type $type: right margin", gap, v.paddingRight + kb.service.keys().minWidth - row.last().right, 1f)
                for ((l, r) in row.zipWithNext()) assertEquals("type $type: gap between keys", gap, r.left - l.right, 1f)
            }
            assertEquals("type $type: top margin", gap, v.paddingTop + rows.first().first().top, 1f)
            assertEquals("type \$type: bottom margin, above the system bar's room", gap, v.mirzaPadPaddingBottom() + kb.service.keys().height - rows.last().first().bottom, 1f)
            for ((upper, lower) in rows.zipWithNext()) {
                assertEquals("type $type: gap between rows", gap, lower.first().top - upper.first().bottom, 1f)
            }
        }
    }

    @Test
    fun `the symbols page tiles take the pad colours, so none needs an edge on the usual themes`() {
        val keys = pad(PHONE_SYMBOLS_PAGE).keys
        val usual = listOf(false to 0xFFE8EAED.toInt(), true to 0xFF1A1C1E.toInt())
        for (key in keys) {
            val colour = view().mirzaPadTileColor(key)
            val (dark, background) = usual.first { (dark, _) -> colour in AnyKeyboardViewBase.mirzaPadColors(dark).take(2) }
            assertTrue("key ${key.primaryCode} (dark=$dark)", !AnyKeyboardViewBase.mirzaPadNeedsEdge(colour, background))
        }
    }

    @Test
    fun `digits have one colour and the other keys a darker one, in light and dark`() {
        for (dark in listOf(false, true)) {
            val (digit, function) = AnyKeyboardViewBase.mirzaPadColors(dark).let { it[0] to it[1] }
            assertNotEquals(digit, function)
            assertTrue("dark=$dark: the function keys are darker", luminance(function) < luminance(digit))
        }
        for (type in types) {
            val keys = pad(type).keys
            val digit = keys.first { Character.isDigit(it.primaryCode) }
            val digitColour = view().mirzaPadTileColor(digit)
            for (key in keys) {
                val isDigit = key.primaryCode > 0 && Character.isDigit(key.primaryCode)
                if (isDigit) assertEquals("type $type: digit ${key.primaryCode}", digitColour, view().mirzaPadTileColor(key))
                else assertNotEquals("type $type: function key ${key.primaryCode}", digitColour, view().mirzaPadTileColor(key))
            }
            for (code in listOf(KeyCodes.DELETE, KeyCodes.ENTER)) {
                keys.firstOrNull { it.primaryCode == code }?.let {
                    assertNotEquals("type $type: key $code has the function colour", digitColour, view().mirzaPadTileColor(it))
                }
            }
        }
    }

    @Test
    fun `enter says what the field does, and keeps the arrow when it says nothing`() {
        val phone = EditorInfo.TYPE_CLASS_PHONE
        pad(phone, EditorInfo.IME_ACTION_DONE); assertEquals("تمام", view().mirzaPadEnterWord())
        pad(phone, EditorInfo.IME_ACTION_NEXT); assertEquals("بعدی", view().mirzaPadEnterWord())
        pad(phone, EditorInfo.IME_ACTION_GO); assertEquals("برو", view().mirzaPadEnterWord())
        pad(EditorInfo.TYPE_CLASS_NUMBER, EditorInfo.IME_ACTION_DONE); assertEquals("تمام", view().mirzaPadEnterWord())
        pad(phone, EditorInfo.IME_ACTION_UNSPECIFIED); assertNull("no action: the arrow", view().mirzaPadEnterWord())
        pad(phone, EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_ENTER_ACTION)
        assertNull("no enter action: the arrow", view().mirzaPadEnterWord())
    }

    @Test
    fun `a phone field shows the letters beside its digits, a number field only digits`() {
        val phone = pad(EditorInfo.TYPE_CLASS_PHONE)
        val letters = phone.keys.associate { it.primaryCode to AnyKeyboardViewBase.mirzaPadLetters(phone.keyboardId, it.primaryCode) }
        assertEquals("ABC", letters['2'.code]); assertEquals("DEF", letters['3'.code])
        assertEquals("PQRS", letters['7'.code]); assertEquals("WXYZ", letters['9'.code])
        assertNull(letters['1'.code])
        for (type in listOf(EditorInfo.TYPE_CLASS_NUMBER, EditorInfo.TYPE_CLASS_NUMBER or EditorInfo.TYPE_NUMBER_VARIATION_PASSWORD)) {
            val numbers = pad(type)
            for (key in numbers.keys) assertNull("type $type: no letters on ${key.primaryCode}",
                AnyKeyboardViewBase.mirzaPadLetters(numbers.keyboardId, key.primaryCode))
        }
    }

    @Test
    fun `the hint and the letters sit right of the digit, inside the key`() {
        for ((w, h) in listOf(265 to 125, 230 to 115, 180 to 200)) {
            val box = AnyKeyboardViewBase.mirzaPadHintBox(w, h, 30f, 22f)
            assertTrue("key ${w}x$h: right of the middle: $box", box.left > w / 2f)
        }
    }

    private fun luminance(c: Int) = 0.299 * Color.red(c) + 0.587 * Color.green(c) + 0.114 * Color.blue(c)

    /** Review, 3 Dec: a tile the colour of the keyboard (white on the white high-contrast theme) gets an edge. */
    @Test
    fun `a tile as light or dark as the keyboard behind it gets an edge`() {
        assertTrue(AnyKeyboardViewBase.mirzaPadNeedsEdge(0xFFFFFFFF.toInt(), 0xFFFFFFFF.toInt()))
        assertTrue("high contrast dark", AnyKeyboardViewBase.mirzaPadNeedsEdge(AnyKeyboardViewBase.mirzaPadColors(true)[1], 0xFF000000.toInt()))
        assertTrue("unknown background: no edge", !AnyKeyboardViewBase.mirzaPadNeedsEdge(0xFFFFFFFF.toInt(), null))
        assertTrue("the usual light keyboard", !AnyKeyboardViewBase.mirzaPadNeedsEdge(0xFFFFFFFF.toInt(), 0xFFE8EAED.toInt()))
    }

    /**
     * Ali, 5 Dec («مال تو شبیه این ماشین حساب قدیمی هاست»): on the usual dark keyboard (#1A1C1E, mirza_dark_surface) the
     * other keys' tile was so close to it that every one of them got a white edge. No tile of the usual light or dark
     * keyboard may need an edge: they stand out by their colour, as on Samsung.
     */
    @Test
    fun `no tile of the usual light or dark keyboard gets an edge`() {
        for ((dark, background) in listOf(false to 0xFFE8EAED.toInt(), true to 0xFF1A1C1E.toInt())) {
            for (tile in AnyKeyboardViewBase.mirzaPadColors(dark).take(2)) {
                assertTrue("dark=$dark: tile #${Integer.toHexString(tile)} stands out with no edge",
                    !AnyKeyboardViewBase.mirzaPadNeedsEdge(tile, background))
            }
        }
    }

    /** Review, 3 Dec: «WXYZ» on a narrow tile is made smaller, never wider than its room right of the digit. */
    @Test
    fun `the letters shrink to fit right of the digit`() {
        for (tile in listOf(80f, 120f, 250f)) {
            val size = AnyKeyboardViewBase.mirzaPadSideTextSize(20f, 70f, tile)
            assertTrue("tile $tile: ${70f * size / 20f} fits", 70f * size / 20f <= 0.36f * tile + 0.01f)
            assertTrue("never larger", size <= 20f)
        }
        assertEquals("room enough: unchanged", 20f, AnyKeyboardViewBase.mirzaPadSideTextSize(20f, 30f, 250f), 0.001f)
    }
}
