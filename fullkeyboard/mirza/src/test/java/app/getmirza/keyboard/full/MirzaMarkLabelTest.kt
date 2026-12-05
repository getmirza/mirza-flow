package app.getmirza.keyboard.full

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.keyboards.AnyPopupKeyboard
import com.anysoftkeyboard.keyboards.views.AnyKeyboardViewBase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Owner, 5 Dec: a vowel mark in a popup sits on a short kashida line in the middle of its key, the line and the mark
 * together about 65 % of the key's height (not at the bottom, not small). Drawn with the keyboard's own typeface.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-xxhdpi",
    shadows = [ShadowTestWordList::class],
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MirzaMarkLabelTest {
    private val kb = KeyboardHarness()
    private val marks = listOf('َ', 'ُ', 'ِ', 'ّ', 'ْ', 'ً', 'ٌ', 'ٍ')

    @Before
    fun setUp() {
        kb.start()
        kb.attachWindow()
    }

    @After
    fun tearDown() = kb.stop()

    @Test
    fun `each mark on its kashida is centred in the key and takes 50 to 80 percent of its height`() {
        val view = kb.service.inputView as AnyKeyboardViewBase
        for ((w, h) in listOf(105 to 130, 140 to 100)) {
            for (mark in marks) {
                val label = AnyPopupKeyboard.mirzaPopupLabel(mark.code)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; color = Color.WHITE }
                view.setPaintToKeyText(paint)
                val baseline = h / 2f + AnyKeyboardViewBase.mirzaFitMarkLabel(paint, label, w.toFloat(), h.toFloat())
                // Measured on its own: the ink the label really leaves on a bitmap the size of the key.
                val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                Canvas(bitmap).drawText(label, w / 2f, baseline, paint)
                val ink = Rect(w, h, 0, 0)
                for (y in 0 until h) for (x in 0 until w) if (Color.alpha(bitmap.getPixel(x, y)) > 40) {
                    ink.left = minOf(ink.left, x); ink.right = maxOf(ink.right, x + 1)
                    ink.top = minOf(ink.top, y); ink.bottom = maxOf(ink.bottom, y + 1)
                }
                val name = "U+%04X in %dx%d: ink $ink".format(mark.code, w, h)
                assertTrue("$name: something is drawn", !ink.isEmpty)
                assertTrue("$name: inside the key", ink.left >= 0 && ink.right <= w && ink.top >= 0 && ink.bottom <= h)
                val share = ink.height() / h.toFloat()
                assertTrue("$name: height share $share is 0.5 to 0.8", share in 0.5f..0.8f)
                assertEquals("$name: vertically centred", h / 2f, (ink.top + ink.bottom) / 2f, h * 0.06f)
                assertEquals("$name: horizontally centred", w / 2f, (ink.left + ink.right) / 2f, w * 0.06f)
            }
        }
    }
}
