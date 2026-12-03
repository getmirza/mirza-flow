package app.getmirza.keyboard.full

import android.view.inputmethod.EditorInfo
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.keyboards.Keyboard
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Owner, 29 Nov (his picture of the number keyboard): "the digits have too much gap between them; widen the keys so
 * they fill the whole width and touch each other, one whole keypad". On the real service: every pad's keys in a row
 * meet edge to edge, and the row spans the keyboard's whole width.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaPadFillTest {
    private val kb = KeyboardHarness()

    @Before
    fun setUp() {
        Keyboard.sMirzaNumberRowShown = true
        kb.start()
    }

    @After
    fun tearDown() = kb.stop()

    @Test
    fun `the phone, number and date pads are one keypad - keys touch and fill the width`() {
        for (type in listOf(EditorInfo.TYPE_CLASS_PHONE, EditorInfo.TYPE_CLASS_NUMBER, EditorInfo.TYPE_CLASS_DATETIME)) {
            kb.open(EditorInfo().apply { packageName = "ir.bank.mobile"; inputType = type })
            val pad = kb.service.keys()
            assertTrue("type $type is drawn as one keypad: ${pad.keyboardId}", com.anysoftkeyboard.keyboards.KeyboardSwitcher.isMirzaPad(pad))
            // The width the keyboard view gives its keys (inside its padding).
            val width = (kb.service.inputView as com.anysoftkeyboard.keyboards.views.AnyKeyboardViewBase).themedKeyboardDimens.keyboardMaxWidth
            for ((y, row) in pad.keys.groupBy { it.y }.toSortedMap()) {
                val keys = row.sortedBy { it.x }
                val shown = keys.joinToString { "${it.label ?: it.primaryCode}@${it.x}+${it.width}" }
                assertEquals("type $type, row $y starts at the left edge: $shown (width $width)", 0, keys.first().x)
                for ((a, b) in keys.zipWithNext()) assertEquals("type $type, row $y: no gap after «${a.label ?: a.primaryCode}»: $shown", a.x + a.width, b.x)
                assertEquals("type $type, row $y ends at the right edge: $shown", width, keys.last().x + keys.last().width)
            }
        }
    }

    /**
     * Owner, 3 Dec (his phone, a bank page's CVV2 field): big empty bands between the four rows, an empty cell right of
     * «9», and the «+» of «0» drawn small on the border. The letters have five rows (number row on); a pad has four, and
     * the height step kept the letters' key height and spread the spare height between the rows as bands. ن۱۹ only
     * checked the width. Now: the rows meet top to bottom, the pad fills the letters' height, no cell is blank.
     */
    @Test
    fun `the pads fill the keyboard height with rows touching and no blank cell`() {
        kb.open(EditorInfo().apply { packageName = "ir.bank.mobile"; inputType = EditorInfo.TYPE_CLASS_TEXT })
        val lettersHeight = kb.service.keys().height
        val password = EditorInfo.TYPE_CLASS_NUMBER or EditorInfo.TYPE_NUMBER_VARIATION_PASSWORD
        for (type in listOf(password, EditorInfo.TYPE_CLASS_PHONE, EditorInfo.TYPE_CLASS_NUMBER, EditorInfo.TYPE_CLASS_DATETIME)) {
            kb.open(EditorInfo().apply { packageName = "ir.bank.mobile"; inputType = type })
            val pad = kb.service.keys()
            assertTrue("type $type is a pad: ${pad.keyboardId}", com.anysoftkeyboard.keyboards.KeyboardSwitcher.isMirzaPad(pad))
            assertEquals("type $type keeps the letters' height", lettersHeight, pad.height)
            val rows = pad.keys.groupBy { it.y }.toSortedMap()
            val shown = rows.entries.joinToString { (y, r) -> "$y+${r.map { it.height }.distinct()}" }
            for (row in rows.values) assertEquals("type $type: one height per row: $shown", 1, row.map { it.height }.distinct().size)
            for ((a, b) in rows.entries.zipWithNext()) {
                assertEquals("type $type: row ${b.key} starts where row ${a.key} ends (no band): $shown", a.key + a.value.first().height, b.key)
            }
            val last = rows.entries.last()
            assertEquals("type $type: the last row ends at the bottom: $shown", pad.height, last.key + last.value.first().height)
            val view = kb.service.inputView as com.anysoftkeyboard.keyboards.views.AnyKeyboardViewBase
            for (key in pad.keys) {
                val icon = key.icon ?: view.getDrawableForKeyCode(key.primaryCode)
                assertTrue(
                    "type $type: the key ${key.primaryCode} at ${key.x},${key.y} shows something (icon $icon)",
                    // The space bar's icon is a blank shape one pixel wide (Samsung-like bar): the cell looks empty.
                    !key.label.isNullOrBlank() || (icon != null && icon.intrinsicWidth > 1),
                )
            }
        }
    }

    /** The «+» of the phone pad's «0» sits inside the key, clear of its edges, not on the border with «*». */
    @Test
    fun `the hint of 0 sits inside the key`() {
        for ((w, h) in listOf(265 to 125, 230 to 115, 180 to 200)) {
            val box = com.anysoftkeyboard.keyboards.views.AnyKeyboardViewBase.mirzaPadHintBox(w, h, 30f, 22f)
            val margin = 0.05f * minOf(w, h)
            val msg = "key ${w}x$h, hint $box"
            assertTrue(msg, box.left >= margin && box.top >= margin)
            assertTrue(msg, box.right <= w - margin && box.bottom <= h - margin)
        }
    }

    /**
     * Emulator, 29 Nov: a phone field opened as the keyboard started, so the pad was showing when the keyboard view
     * got its size, and the engine stretched it to the view's whole width, padding included: the right column ran
     * past the screen's edge. The keys stay inside the padding.
     */
    @Test
    fun `the pad shown when the keyboard view gets its size stays inside the screen`() {
        kb.open(EditorInfo().apply { packageName = "com.android.contacts"; inputType = EditorInfo.TYPE_CLASS_PHONE })
        val view = kb.service.inputView as com.anysoftkeyboard.keyboards.views.SizeSensitiveAnyKeyboardView
        view.setPadding(8, view.paddingTop, 8, view.paddingBottom)
        view.onSizeChanged(1080, 600, 0, 0)
        val pad = kb.service.keys()
        val right = pad.keys.maxOf { it.x + it.width }
        assertTrue("the pad ends inside the padding: $right of ${1080 - 16}", right <= 1080 - 16)
        assertEquals("and fills it", 1080 - 16, right)
    }
}
