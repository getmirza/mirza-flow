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

    /** The ink of what [draw] puts on a w x h bitmap, white on nothing. */
    private fun ink(w: Int, h: Int, draw: (Canvas, Paint) -> Unit): Rect {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        (kb.service.inputView as AnyKeyboardViewBase).setPaintToKeyText(paint)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        draw(Canvas(bitmap), paint)
        val ink = Rect(w, h, 0, 0)
        for (y in 0 until h) for (x in 0 until w) if (Color.alpha(bitmap.getPixel(x, y)) > 60) {
            ink.left = minOf(ink.left, x); ink.right = maxOf(ink.right, x + 1)
            ink.top = minOf(ink.top, y); ink.bottom = maxOf(ink.bottom, y + 1)
        }
        return ink
    }

    @Test
    fun `the mark sits centred just on a short line, or just under it for kasra and kasratan`() {
        for ((w, h) in listOf(105 to 130, 140 to 100)) {
            for (mark in marks) {
                val line = ink(w, h) { c, p -> AnyKeyboardViewBase.mirzaDrawMarkLine(c, p, mark, w.toFloat(), h.toFloat()) }
                val glyph = ink(w, h) { c, p -> AnyKeyboardViewBase.mirzaDrawMarkGlyph(c, p, mark, w.toFloat(), h.toFloat()) }
                val name = "U+%04X in %dx%d: line $line, mark $glyph".format(mark.code, w, h)
                assertTrue("$name: both drawn", !line.isEmpty && !glyph.isEmpty)
                assertTrue("$name: inside the key", glyph.left >= 0 && glyph.right <= w && glyph.top >= 0 && glyph.bottom <= h)
                assertEquals("$name: mark centred", w / 2f, (glyph.left + glyph.right) / 2f, w * 0.05f)
                assertEquals("$name: line centred", w / 2f, (line.left + line.right) / 2f, w * 0.05f)
                assertTrue("$name: line is about 40% of the width", line.width() in (0.35f * w).toInt()..(0.45f * w).toInt())
                assertTrue("$name: no dotted circle (mark narrower than 70% of the key)", glyph.width() <= 0.7f * w)
                assertTrue("$name: mark height ${glyph.height()} is 18 to 30% of the key", glyph.height() in (0.18f * h).toInt()..(0.30f * h).toInt())
                val gap = if (mark == '\u0650' || mark == '\u064D') glyph.top - line.bottom else line.top - glyph.bottom
                assertTrue("$name: mark on the correct side, gap $gap under 10% of the height", gap >= 0 && gap <= 0.1f * h)
            }
        }
    }

    /** Review, 5 Dec: through the real popup keyboard, the key of a mark types the bare mark and nothing else. */
    @Test
    fun `a popup mark key types the bare mark only`() {
        kb.open(kb.textField())
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val addOn = com.menny.android.anysoftkeyboard.AnyApplication.getKeyboardFactory(context).enabledAddOn
        val characters = kb.service.keys().keys.first { it.primaryCode == '.'.code }.popupCharacters.toString()
        val dimens = object : com.anysoftkeyboard.keyboards.KeyboardDimens {
            override fun getKeyboardMaxWidth() = 1080
            override fun getKeyHorizontalGap() = 0f
            override fun getRowVerticalGap() = 0f
            override fun getNormalKeyHeight() = 100
            override fun getSmallKeyHeight() = 80
            override fun getLargeKeyHeight() = 120
            override fun getPaddingBottom() = 0f
        }
        val popup = AnyPopupKeyboard(addOn, context, characters, dimens, "popup")
        var typedMarks = 0
        for (key in popup.keys) {
            if (!AnyPopupKeyboard.mirzaIsMarkLabel(key.label)) continue
            val before = kb.field.value
            kb.service.onPress(key.primaryCode)
            kb.service.onKey(key.primaryCode, key, 0, intArrayOf(key.primaryCode), true)
            kb.service.onRelease(key.primaryCode)
            kb.idle()
            assertEquals("U+%04X types the bare mark".format(key.primaryCode), before + key.primaryCode.toChar(), kb.field.value)
            typedMarks++
        }
        assertTrue("the period's popup has marks: $typedMarks", typedMarks >= 5)
    }

    @Test
    fun `only Arabic marks get the line and mark look`() {
        assertTrue(AnyPopupKeyboard.mirzaIsArabicMark(0x064E) && AnyPopupKeyboard.mirzaIsArabicMark(0x0670) && AnyPopupKeyboard.mirzaIsArabicMark(0x06D6))
        assertEquals("a Latin combining accent stays itself", "\u0301", AnyPopupKeyboard.mirzaPopupLabel(0x0301))
        assertTrue(!AnyPopupKeyboard.mirzaIsMarkLabel("\u0640\u0301\u0640"))
    }
}
