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
