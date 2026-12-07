package app.getmirza.keyboard.full

import android.view.View
import androidx.test.core.app.ApplicationProvider
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.keyboards.Keyboard
import com.anysoftkeyboard.keyboards.views.AnyKeyboardViewBase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Owner, 7 Dec 2026: the bottom row's touch areas reach the bottom edge of the view (below the last row and the padding
 * under it) and the left and right edges; the drawn keys do not change. The detector of the real view is asked where a
 * touch goes.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaBottomRowHitboxTest {
    private val kb = KeyboardHarness()

    @Before
    fun setUp() {
        kb.start()
        runCatching { kb.tap(kb.voiceView, app.getmirza.qalam.tr("صفحه‌کلید", "Keyboard")) }
        kb.attachWindow()
    }

    @After
    fun tearDown() = kb.stop()

    private val view get() = kb.service.inputView as AnyKeyboardViewBase
    private val keys get() = kb.service.keys().keys

    /** The key a touch at view coordinates (x, y) selects. */
    private fun at(x: Int, y: Int): Keyboard.Key? {
        val i = view.keyDetector.getKeyIndexAndNearbyCodes(x, y, null)
        return keys.getOrNull(i)
    }

    private fun bottomRow(): List<Keyboard.Key> {
        val bottom = keys.maxOf { it.y + it.height }
        return keys.filter { it.y + it.height == bottom }.sortedBy { it.x }
    }

    private val pl get() = (view as View).paddingLeft
    private val pt get() = (view as View).paddingTop

    @Test
    fun `a touch below the last row, in the bottom padding, goes to the bottom-row key above it`() {
        val row = bottomRow()
        val bottom = row.first().y + row.first().height
        val v = view as View
        assertTrue("the view is taller than its keys: ${v.height} vs $bottom", v.height >= bottom + pt)
        for (key in row) {
            val x = Keyboard.Key.getCenterX(key) + pl
            for (y in listOf(bottom + pt + 1, bottom + pt + 8, v.height - 1)) {
                assertEquals("touch at $x,$y below the row", key.primaryCode, at(x, y)?.primaryCode)
            }
        }
    }

    @Test
    fun `the first bottom-row key takes the left edge and the last takes the right edge, from the row down to the bottom`() {
        val row = bottomRow()
        val first = row.first()
        val last = row.last()
        val v = view as View
        val rowTop = first.y + pt
        for (y in listOf(rowTop + 2, rowTop + first.height / 2, v.height - 1)) {
            assertEquals("left edge at y=$y", first.primaryCode, at(0, y)?.primaryCode)
            assertEquals("right edge at y=$y", last.primaryCode, at(v.width - 1, y)?.primaryCode)
        }
        assertTrue("the first bottom key is at the left: ${first.primaryCode}", first.x <= keys.minOf { it.x } + 1)
    }

    @Test
    fun `touches above the bottom row and between its keys keep their keys`() {
        val row = bottomRow()
        val upper = keys.filter { it.y + it.height < row.first().y + 1 }.maxByOrNull { it.y }!!
        assertEquals(upper.primaryCode, at(Keyboard.Key.getCenterX(upper) + pl, Keyboard.Key.getCenterY(upper) + pt)?.primaryCode)
        // Outside the keys of an upper row, at the left edge: not the bottom key.
        val top = keys.minByOrNull { it.y }!!
        val got = at(0, Keyboard.Key.getCenterY(top) + pt)
        assertTrue("left edge of the top row is not a bottom-row key", got == null || got.y == top.y)
    }

    @Test
    fun `the drawn keys do not change`() {
        val before = keys.map { listOf(it.x, it.y, it.width, it.height) }
        at(0, (view as View).height - 1)
        assertEquals(before, keys.map { listOf(it.x, it.y, it.width, it.height) })
    }
}
